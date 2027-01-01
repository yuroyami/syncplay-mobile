package app.bridge

import io.netty.bootstrap.Bootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.codec.DelimiterBasedFrameDecoder
import io.netty.handler.codec.Delimiters
import io.netty.handler.codec.http.HttpHeaders
import io.netty.handler.codec.http.QueryStringDecoder
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame
import io.netty.handler.codec.http.websocketx.WebSocketFrame
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler
import io.netty.handler.codec.string.StringDecoder
import io.netty.handler.codec.string.StringEncoder
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Why the bridge ends a connection. The web app reads [code], see WebSocketBridge.kt in the shared module. */
internal enum class End(val code: Int) {
    ServerClosed(4000),
    ServerNotAllowed(4403),
    TooMany(4429),
    BadMessage(4400),
    ServerNotFound(4501),
    ServerRefused(4502),
    ServerTimedOut(4504),
    EncryptionFailed(4525),
}

private const val OPEN_DEADLINE_MS = 10_000L

/**
 * One browser and its own TCP connection to a Syncplay server. Both channels run on one event loop,
 * so nothing here needs a lock. It never logs a line of the room: the lines hold chat and names.
 */
internal class BrowserLink(private val state: BridgeState) : SimpleChannelInboundHandler<WebSocketFrame>() {
    private lateinit var browser: Channel
    private var server: Channel? = null
    private var ready = false
    private var ended = false
    private var heldPlace: String? = null
    private var saidHello = false
    private val budget = LineBudget(now = ::millis)

    override fun userEventTriggered(ctx: ChannelHandlerContext, event: Any) {
        if (event is WebSocketServerProtocolHandler.HandshakeComplete) {
            open(ctx, event.requestUri(), event.requestHeaders())
        } else {
            super.userEventTriggered(ctx, event)
        }
    }

    private fun open(ctx: ChannelHandlerContext, uri: String, headers: HttpHeaders) {
        browser = ctx.channel()
        val target = state.config.target(QueryStringDecoder(uri).parameters()["server"]?.singleOrNull())
            ?: return end(End.ServerNotAllowed)
        val address = addressKey(visitorAddress(headers))
        if (!state.limits.enter(address)) return end(End.TooMany)
        heldPlace = address
        val wait = state.gate.reserve(target.host, state.config.dialGap(target)) ?: return end(End.TooMany)
        val _ = ctx.executor().schedule({ if (!ended && browser.isActive) dial(target) }, wait, TimeUnit.MILLISECONDS)
    }

    /** The proxy appends the address that it saw, so only the last entry is true. */
    private fun visitorAddress(headers: HttpHeaders): String {
        val forwarded = if (state.config.trustProxy) headers.getAll("X-Forwarded-For").lastOrNull()?.substringAfterLast(',')?.trim() else null
        return forwarded?.takeIf { it.isNotEmpty() } ?: (browser.remoteAddress() as InetSocketAddress).address.hostAddress
    }

    private fun dial(target: Target) {
        val dial = Bootstrap()
            .group(browser.eventLoop())
            .channel(NioSocketChannel::class.java)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, OPEN_DEADLINE_MS.toInt())
            .option(ChannelOption.TCP_NODELAY, true)
            .handler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) {
                    val _ = ch.pipeline().addLast(
                        DelimiterBasedFrameDecoder(MAX_LINE, *Delimiters.lineDelimiter()),
                        StringDecoder(Charsets.UTF_8),
                        StringEncoder(Charsets.UTF_8),
                        ServerSide(target),
                    )
                }
            })
            .connect(target.host, target.port)
        server = dial.channel()
        val _ = dial.addListener { if (!it.isSuccess) serverFailed(target, reasonOf(it.cause()), it.cause()) }
        val _ = browser.eventLoop().schedule({ if (!ready) serverFailed(target, End.ServerTimedOut) }, OPEN_DEADLINE_MS, TimeUnit.MILLISECONDS)
    }

    private fun reasonOf(failure: Throwable): End = when (failure) {
        is UnknownHostException -> End.ServerNotFound
        is io.netty.channel.ConnectTimeoutException -> End.ServerTimedOut
        is ConnectException -> End.ServerRefused
        else -> End.ServerClosed
    }

    /** The server takes the browser's lines from here on. The web app sends Hello only after this message. */
    private fun ready(encrypted: Boolean) {
        if (ended) return
        ready = true
        val _ = browser.writeAndFlush(TextWebSocketFrame("""{"Bridge": {"encrypted": $encrypted}}"""))
    }

    override fun channelRead0(ctx: ChannelHandlerContext, frame: WebSocketFrame) {
        if (ended) return
        if (!ready || frame !is TextWebSocketFrame) return end(End.BadMessage)
        for (line in frame.text().split('\n')) {
            val message = line.trim()
            if (message.isEmpty()) continue
            if (!isSyncplayLine(message, first = !saidHello)) return end(End.BadMessage)
            if (!budget.take()) return end(End.TooMany)
            saidHello = true
            val _ = server?.write(message + "\r\n")
        }
        server?.flush()
    }

    /** A browser that reads slowly must not fill the bridge's memory, and the other way around. */
    override fun channelWritabilityChanged(ctx: ChannelHandlerContext) {
        server?.config()?.isAutoRead = ctx.channel().isWritable
        super.channelWritabilityChanged(ctx)
    }

    override fun channelInactive(ctx: ChannelHandlerContext) {
        ended = true
        heldPlace?.let(state.limits::leave)
        heldPlace = null
        server?.close()
        super.channelInactive(ctx)
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
        val _ = ctx.close()
    }

    /** Tells the operator too, because a server that fails is often a mistake in the options. */
    private fun serverFailed(target: Target, why: End, cause: Throwable? = null) {
        if (ended) return
        System.err.println("${target.host}:${target.port}: ${why.name}${cause?.message?.let { " ($it)" }.orEmpty()}")
        end(why)
    }

    private fun end(why: End) {
        if (ended) return
        ended = true
        server?.close()
        val _ = browser.writeAndFlush(CloseWebSocketFrame(why.code, why.name)).addListener(ChannelFutureListener.CLOSE)
    }

    private inner class ServerSide(private val target: Target) : SimpleChannelInboundHandler<String>() {

        override fun channelActive(ctx: ChannelHandlerContext) {
            // The exact bytes of Syncplay PC. A server behind a proxy can compare the raw line.
            if (target.tls) ctx.writeAndFlush("""{"TLS": {"startTLS": "send"}}""" + "\r\n") else ready(encrypted = false)
            super.channelActive(ctx)
        }

        override fun channelRead0(ctx: ChannelHandlerContext, line: String) {
            if (ready) {
                val _ = browser.writeAndFlush(TextWebSocketFrame(line))
            } else if (TLS_GRANTED.containsMatchIn(line)) {
                encrypt(ctx)
            } else {
                serverFailed(target, End.EncryptionFailed)
            }
        }

        private fun encrypt(ctx: ChannelHandlerContext) {
            val tls = state.serverTls.newHandler(ctx.alloc(), target.host, target.port)
            tls.engine().apply { sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" } }
            ctx.pipeline().addFirst(tls)
            val _ = tls.handshakeFuture().addListener { if (it.isSuccess) ready(encrypted = true) else serverFailed(target, End.EncryptionFailed, it.cause()) }
        }

        override fun channelWritabilityChanged(ctx: ChannelHandlerContext) {
            browser.config().isAutoRead = ctx.channel().isWritable
            super.channelWritabilityChanged(ctx)
        }

        override fun channelInactive(ctx: ChannelHandlerContext) {
            end(End.ServerClosed)
            super.channelInactive(ctx)
        }

        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
            val _ = ctx.close()
        }
    }

    private companion object {
        val TLS_GRANTED = Regex(""""startTLS"\s*:\s*"true"""")
    }
}
