package app.voice.lab

/** The microphone path: the platform's voice processing, or the raw microphone. */
enum class MicSource { Voice, Raw }

/** One 20 ms frame of 960 samples in, one packet out, and back. */
interface LabCodec {
    /** Returns the packet length. [out] holds the largest packet. */
    fun encode(frame: FloatArray, out: ByteArray): Int

    /** Fills [out] with one frame. Throws for a broken packet. */
    fun decode(packet: ByteArray, length: Int, out: FloatArray)

    /** Fills [out] with one frame that hides a lost packet. */
    fun conceal(out: FloatArray)
}

/** The microphone. [start] delivers 960-sample frames on the capture thread. The array is reused. */
interface LabCapture {
    fun start(source: MicSource, onFrame: (FloatArray) -> Unit)
    fun stop()

    /** Frees the microphone for good. */
    fun close() {}
}

/** The speaker side. [start] asks for one 960-sample frame each 20 ms on the audio thread. */
interface LabPlayout {
    fun start(pull: (FloatArray) -> Unit)
    fun stop()
}

/** The way to the other device. [send] never blocks. [onPacket] runs on the receive thread. */
interface LabPipe {
    var onPacket: ((ByteArray, Int) -> Unit)?
    fun send(packet: ByteArray, length: Int)
    fun close()
}
