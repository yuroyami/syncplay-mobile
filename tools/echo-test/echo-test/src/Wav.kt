package app.echotest

/** Writes [samples] as a 16-bit WAV file at 48 kHz. */
fun wavOf(samples: FloatArray, channels: Int): ByteArray {
    val dataBytes = samples.size * 2
    val out = ByteArray(HEADER + dataBytes)
    fun text(at: Int, value: String) = value.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
    fun number(at: Int, value: Int, bytes: Int) = repeat(bytes) { out[at + it] = (value shr (8 * it)).toByte() }
    text(0, "RIFF")
    number(4, HEADER - 8 + dataBytes, 4)
    text(8, "WAVEfmt ")
    number(16, 16, 4)
    number(20, 1, 2)
    number(22, channels, 2)
    number(24, SAMPLE_RATE, 4)
    number(28, SAMPLE_RATE * channels * 2, 4)
    number(32, channels * 2, 2)
    number(34, 16, 2)
    text(36, "data")
    number(40, dataBytes, 4)
    samples.forEachIndexed { i, sample -> number(HEADER + 2 * i, (sample.coerceIn(-1f, 1f) * 32_767).toInt(), 2) }
    return out
}

/** Reads a file that [wavOf] wrote. */
fun samplesOf(wav: ByteArray): FloatArray {
    require(wav.size >= HEADER && wav.decodeToString(0, 4) == "RIFF") { "This is not a WAV file of the echo test." }
    return FloatArray((wav.size - HEADER) / 2) { i ->
        val low = wav[HEADER + 2 * i].toInt() and 0xff
        val high = wav[HEADER + 2 * i + 1].toInt()
        ((high shl 8) or low) / 32_767f
    }
}

private const val HEADER = 44
