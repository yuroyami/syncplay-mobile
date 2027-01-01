package app.bridge

import io.netty.bootstrap.ServerBootstrap
import io.netty.buffer.Unpooled
import io.netty.channel.Channel
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolConfig
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler
import io.netty.handler.ssl.SslContext
import io.netty.handler.ssl.SslContextBuilder
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

/** The longest protocol line, the same 64 KiB as in the app and in its built-in server. */
internal const val MAX_LINE = 65_536

/** What the connections of one bridge share. */
internal class BridgeState(val config: BridgeConfig, val serverTls: SslContext) {
    val limits = ConnectionLimits(config.maxConnections, config.maxPerAddress)
    val gate = DialGate(config.maxDialWaitMillis, ::millis)
}

internal fun millis(): Long = System.nanoTime() / 1_000_000

/** The running bridge. [serverTls] checks the certificates of the Syncplay servers; a test brings its own. */
class BridgeServer(config: BridgeConfig, serverTls: SslContext = SslContextBuilder.forClient().build()) : AutoCloseable {
    private val state = BridgeState(config, serverTls)
    private val group = NioEventLoopGroup(minOf(4, Runtime.getRuntime().availableProcessors()))
    private lateinit var listener: Channel

    /** The port that the bridge listens on. It differs from the configured one when that is 0. */
    val port: Int get() = (listener.localAddress() as InetSocketAddress).port

    val openConnections: Int get() = state.limits.open()

    /** Whether its threads have ended. Until then, they keep the process alive. */
    internal val isStopped: Boolean get() = group.isTerminated

    /** Throws when it cannot listen, for example because the port is taken. Its threads then end too. */
    fun start() {
        val binding = ServerBootstrap()
            .group(group)
            .channel(NioServerSocketChannel::class.java)
            .childOption(ChannelOption.TCP_NODELAY, true)
            .childOption(ChannelOption.SO_KEEPALIVE, true)
            .childHandler(object : ChannelInitializer<SocketChannel>() {
                override fun initChannel(ch: SocketChannel) = pipeline(ch)
            })
            .bind(state.config.bind, state.config.port).awaitUninterruptibly()
        binding.cause()?.let { failure ->
            val _ = stopThreads()
            throw failure
        }
        listener = binding.channel()
    }

    private fun stopThreads() = group.shutdownGracefully(0, 2, TimeUnit.SECONDS)

    private fun pipeline(ch: SocketChannel) {
        val webSocket = WebSocketServerProtocolConfig.newBuilder()
            .websocketPath("/")
            .checkStartsWith(true)
            .maxFramePayloadLength(MAX_LINE)
            .handshakeTimeoutMillis(10_000)
            .build()
        ch.pipeline().addLast(
            HttpServerCodec(),
            HttpObjectAggregator(8_192),
            PageGate(state.config.origins),
            WebSocketServerProtocolHandler(webSocket),
            WebSocketFrameAggregator(MAX_LINE),
            BrowserLink(state),
        )
    }

    fun awaitClose() {
        listener.closeFuture().sync()
    }

    override fun close() {
        listener.close().sync()
        stopThreads().sync()
    }
}

/** Refuses the pages of other sites, and answers `/health` for a monitor. */
private class PageGate(private val origins: Set<String>) : SimpleChannelInboundHandler<FullHttpRequest>() {

    override fun channelRead0(ctx: ChannelHandlerContext, request: FullHttpRequest) {
        val origin = request.headers()[HttpHeaderNames.ORIGIN]?.lowercase()
        when {
            request.uri() == "/health" -> answer(ctx, HttpResponseStatus.OK)
            !request.headers().contains(HttpHeaderNames.UPGRADE) -> answer(ctx, HttpResponseStatus.NOT_FOUND)
            origin !in origins -> answer(ctx, HttpResponseStatus.FORBIDDEN)
            else -> ctx.fireChannelRead(request.retain())
        }
    }

    private fun answer(ctx: ChannelHandlerContext, status: HttpResponseStatus) {
        val body = Unpooled.copiedBuffer(status.reasonPhrase() + "\n", Charsets.US_ASCII)
        val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, body)
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/plain").set(HttpHeaderNames.CONTENT_LENGTH, body.readableBytes())
        val _ = ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE)
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
        val _ = ctx.close()
    }
}
