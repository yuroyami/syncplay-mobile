package app.voice.lab

import app.voice.MovieSilence
import app.voice.SpeakStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.DatagramSocket
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** The real Opus codec and the real UDP pipe, on the loopback address: the lab hears itself. No microphone or speaker. */
class LabLoopbackTest {

    private class ToneCapture : LabCapture {
        @Volatile
        var onFrame: ((FloatArray) -> Unit)? = null

        override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
            this.onFrame = onFrame
        }

        override fun stop() {
            onFrame = null
        }
    }

    private class PullPlayout : LabPlayout {
        var pull: ((FloatArray) -> Unit)? = null

        override fun start(pull: (FloatArray) -> Unit) {
            this.pull = pull
        }

        override fun stop() {
            pull = null
        }
    }

    @Test
    fun aNewPipeTakesOverThePort() = runBlocking {
        val port = DatagramSocket(0).use { it.localPort }
        val problems = mutableListOf<String>()
        var received = 0
        val switch = SwitchPipe()
        switch.onPacket = { _, _ -> received++ }
        try {
            // The second connect comes while the first pipe may still be binding.
            switch.use { UdpLabPipe(port, "127.0.0.1", port) }
            switch.use { UdpLabPipe(port, "127.0.0.1", port) { if ("did not open" in it) problems += it } }
            withTimeout(5_000) {
                while (received == 0) {
                    switch.send(byteArrayOf(2), 1)
                    delay(20)
                }
            }
            assertTrue(problems.isEmpty(), problems.joinToString())
        } finally {
            switch.close()
        }
    }

    private fun rms(frame: FloatArray) = sqrt(frame.sumOf { (it * it).toDouble() } / frame.size)

    @Test
    fun aToneCrossesRealOpusAndUdp() = runBlocking {
        val port = DatagramSocket(0).use { it.localPort }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val capture = ToneCapture()
        val playout = PullPlayout()
        val core = VoiceLabCore(
            scope = scope,
            codec = KiteLabCodec(),
            capture = capture,
            playout = playout,
            pipe = UdpLabPipe(port, "127.0.0.1", port),
            silence = MovieSilence { null },
            microphoneOpen = {},
            nowMicros = { System.nanoTime() / 1000 },
        )
        try {
            core.setForcedStyle(SpeakStyle.OpenMicrophone)
            core.setSpeaking(true)
            val tone = FloatArray(960) { i -> 0.3f * sin(2 * PI * 440.0 * i / 48_000).toFloat() }
            withTimeout(5_000) {
                while (!core.state.value.remoteTalking) {
                    capture.onFrame?.invoke(tone)
                    delay(20)
                }
            }
            repeat(5) {
                capture.onFrame?.invoke(tone)
                delay(20)
            }
            val heard = List(8) { FloatArray(960).also { frame -> playout.pull?.invoke(frame) } }
            val loudest = heard.maxOf(::rms)
            assertTrue(loudest > 0.1, "loudest frame rms $loudest")
        } finally {
            core.close()
            scope.cancel()
        }
    }
}
