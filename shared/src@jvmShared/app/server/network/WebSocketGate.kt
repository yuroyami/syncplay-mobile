package app.server.network

import app.utils.loggy
import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.ByteToMessageCodec

/**
 * The first handler of each client of the Netty servers. It looks at the first bytes: a Syncplay
 * client goes on over plain TCP and this handler leaves the pipeline, and a browser gets its
 * WebSocket opened. After that, this handler turns frames into lines and lines into frames, so
 * the rest of the pipeline is the same for both.
 */
internal class WebSocketGate : ByteToMessageCodec<ByteBuf>() {

    /** Null until the browser's request was answered. */
    private var reader: WebSocketReader? = null

    override fun decode(ctx: ChannelHandlerContext, input: ByteBuf, out: MutableList<Any>) {
        val open = reader
        if (open != null) return readFrames(ctx, open, input, out)

        val start = WebSocketWire.HTTP_START
        val seen = input.toString(input.readerIndex(), minOf(input.readableBytes(), start.length), Charsets.ISO_8859_1)
        if (!start.startsWith(seen)) {
            // The bytes held so far go on to the next handler.
            ctx.pipeline().remove(this)
            return
        }
        val request = input.toString(Charsets.ISO_8859_1)
        val end = request.indexOf(REQUEST_END)
        if (end < 0) {
            if (request.length > WebSocketWire.MAX_REQUEST) refuse(ctx, input)
            return
        }
        val answer = WebSocketWire.answer(request.take(end)) ?: return refuse(ctx, input)
        input.skipBytes(end + REQUEST_END.length)
        ctx.writeAndFlush(Unpooled.copiedBuffer(answer, Charsets.ISO_8859_1))
        reader = WebSocketReader()
    }

    private fun readFrames(ctx: ChannelHandlerContext, open: WebSocketReader, input: ByteBuf, out: MutableList<Any>) {
        val bytes = ByteArray(input.readableBytes()).also { input.readBytes(it) }
        val events = try {
            open.read(bytes)
        } catch (fault: WebSocketFault) {
            loggy("Server: dropping a browser that sent ${fault.message}")
            ctx.close()
            return
        }
        for (event in events) when (event) {
            is WebSocketEvent.Text -> out.add(Unpooled.copiedBuffer(event.text.trimEnd('\r', '\n') + "\r\n", Charsets.UTF_8))
            is WebSocketEvent.Ping -> ctx.writeAndFlush(Unpooled.wrappedBuffer(WebSocketWire.pong(event.payload)))
            WebSocketEvent.Close -> ctx.writeAndFlush(Unpooled.wrappedBuffer(WebSocketWire.close())).addListener(ChannelFutureListener.CLOSE)
        }
    }

    private fun refuse(ctx: ChannelHandlerContext, input: ByteBuf) {
        input.skipBytes(input.readableBytes())
        ctx.writeAndFlush(Unpooled.copiedBuffer(WebSocketWire.REFUSAL, Charsets.ISO_8859_1)).addListener(ChannelFutureListener.CLOSE)
    }

    /** One write of the server is one line, so it becomes one message. */
    override fun encode(ctx: ChannelHandlerContext, msg: ByteBuf, out: ByteBuf) {
        if (reader == null) out.writeBytes(msg) else out.writeBytes(WebSocketWire.text(msg.toString(Charsets.UTF_8)))
    }

    private companion object {
        const val REQUEST_END = "\r\n\r\n"
    }
}
