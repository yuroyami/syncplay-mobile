package app.voice.lab

import app.voice.MovieSilence
import app.voice.OutputRoute
import app.voice.SpeakStyle
import app.voice.audio.JitterBuffer
import app.voice.audio.Playout
import app.voice.audio.TimingStats
import app.voice.audio.VoiceGate
import app.voice.audio.VoiceMixer
import app.voice.speakStyleFor
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/** What the lab screen shows. Times are in microseconds unless the name says otherwise. */
data class LabState(
    val style: SpeakStyle,
    val speaking: Boolean,
    val micOpen: Boolean,
    val sending: Boolean,
    val remoteTalking: Boolean,
    val rttMs: Int,
    val delayFrames: Int,
    val lostPercent: Int,
    val encodeP50: Long,
    val encodeP95: Long,
    val encodeP99: Long,
    val missedDeadlines: Int,
    val pressToReadyMs: Int,
)

/**
 * The voice lab: one microphone, one remote voice, plain packets over a pipe. It follows the speak
 * rules of the real feature, so a listening test on phones can judge them.
 *
 * Call the setters on one thread (the main thread in the app). The capture, audio and receive
 * threads only touch the state behind [sendLock] and [receiveLock].
 */
class VoiceLabCore(
    private val scope: CoroutineScope,
    private val codec: LabCodec,
    private val capture: LabCapture,
    private val playout: LabPlayout,
    private val pipe: LabPipe,
    private val silence: MovieSilence,
    private val microphoneOpen: (Boolean) -> Unit,
    private val nowMicros: () -> Long,
) {
    // Settings and the talk button, written by the caller's thread.
    @Volatile private var route = OutputRoute.Unknown
    @Volatile private var forced: SpeakStyle? = null
    @Volatile private var speaking = false
    private var micSource = MicSource.Voice
    private var keepPercent = 0
    private var held = false
    private var silenced = false
    private var guardPassed = false
    private var guardJob: Job? = null

    // The send side, shared with the capture thread.
    private val sendLock = SynchronizedObject()
    private var micOpen = false
    private var generation = 0
    private var holdToTalk = true
    private var sending = false
    private var firstFrame = false
    private var readyFrom = 0L
    private var nextTimestamp = 0L
    private var missedDeadlines = 0
    private var pressToReadyMs = 0
    private val gate = VoiceGate()
    private val encodeTimes = TimingStats()
    private val encoded = ByteArray(LabPacket.MAX_BYTES)
    private val outgoing = ByteArray(LabPacket.MAX_BYTES)

    // The receive side, shared by the receive thread and the audio thread.
    private val receiveLock = SynchronizedObject()
    private val jitter = JitterBuffer(frameSamples = FRAME)
    private var played = 0
    private var badPackets = 0
    private val voice = FloatArray(FRAME)
    private val voices = listOf(voice)

    @Volatile private var muted = false
    @Volatile private var remoteTalking = false
    @Volatile private var lastSoundAt = 0L
    @Volatile private var rttMs = 0

    private val stateNow = MutableStateFlow(snapshot())
    val state: StateFlow<LabState> = stateNow

    private val ticker: Job

    init {
        pipe.onPacket = ::receive
        playout.start(::pull)
        ticker = scope.launch {
            while (isActive) {
                send(LabPacket.Ping(nowMicros()))
                if (remoteTalking && nowMicros() - lastSoundAt > TALK_TIMEOUT_MICROS) remoteTalking = false
                publish()
                delay(PING_EVERY_MS)
            }
        }
    }

    fun setRoute(route: OutputRoute) {
        this.route = route
        reconcile()
    }

    fun setForcedStyle(style: SpeakStyle?) {
        forced = style
        reconcile()
    }

    /** A new source restarts an open microphone. */
    fun setMicSource(source: MicSource) {
        if (source == micSource) return
        micSource = source
        if (synchronized(sendLock) { micOpen }) {
            closeMic()
            reconcile()
        }
    }

    /** 0 is full silence, 20 lowers the movie to 20 percent. It applies at the next press. */
    fun setKeepPercent(percent: Int) {
        keepPercent = percent.coerceIn(0, 100)
    }

    fun setTalkHeld(held: Boolean) {
        if (held && (!speaking || style() != SpeakStyle.HoldToTalk)) return
        this.held = held
        reconcile()
    }

    fun setSpeaking(on: Boolean) {
        speaking = on
        if (!on) held = false
        reconcile()
    }

    /** Screen lock, the app leaving the screen, picture-in-picture: the microphone closes and speaking ends. */
    fun leaveScreen() = setSpeaking(false)

    fun close() {
        leaveScreen()
        ticker.cancel()
        capture.close()
        playout.stop()
        pipe.onPacket = null
        pipe.close()
    }

    private fun style() = speakStyleFor(route, forced)

    /** Brings the microphone, the movie silence and the mute in line with the settings and the button. */
    private fun reconcile() {
        val style = style()
        if (style == SpeakStyle.OpenMicrophone) held = false
        val holding = speaking && style == SpeakStyle.HoldToTalk && held
        if (!holding) {
            guardJob?.cancel()
            guardJob = null
            guardPassed = false
        }
        val wantMic = speaking && (style == SpeakStyle.OpenMicrophone || (holding && guardPassed))
        val open = synchronized(sendLock) {
            holdToTalk = style == SpeakStyle.HoldToTalk
            micOpen
        }
        // The microphone closes before the movie comes back, so the movie never reaches it.
        if (open && !wantMic) closeMic()
        if (holding && !silenced) startHold() else if (!holding && silenced) endHold()
        if (wantMic && !open) openMic()
        publish()
    }

    // The room's sound fades during the guard before the microphone opens.
    private fun startHold() {
        silenced = true
        silence.begin(keepPercent)
        muted = true
        synchronized(sendLock) { readyFrom = nowMicros() }
        guardJob = scope.launch {
            delay(MIC_GUARD_MS)
            guardJob = null
            guardPassed = true
            reconcile()
        }
    }

    private fun endHold() {
        silenced = false
        silence.end()
        muted = false
    }

    private fun openMic() {
        val opened = synchronized(sendLock) {
            generation++
            micOpen = true
            firstFrame = true
            sending = false
            gate.reset()
            if (!holdToTalk) readyFrom = nowMicros()
            // Timestamps follow the clock across pauses, so a restarted lab never goes back in time.
            nextTimestamp = maxOf(nextTimestamp, nowMicros() * SAMPLE_RATE / 1_000_000)
            generation
        }
        microphoneOpen(true)
        capture.start(micSource) { frame -> captured(opened, frame) }
    }

    private fun closeMic() {
        synchronized(sendLock) {
            micOpen = false
            if (sending) {
                sending = false
                send(LabPacket.TalkEnd)
            }
        }
        capture.stop()
        microphoneOpen(false)
    }

    // The capture thread. A frame of an older opening, or after the close, is dropped.
    private fun captured(opened: Int, frame: FloatArray) {
        val started = nowMicros()
        val changed = synchronized(sendLock) {
            if (!micOpen || opened != generation) return@synchronized false
            if (firstFrame) {
                firstFrame = false
                pressToReadyMs = ((started - readyFrom) / 1000).toInt()
            }
            val timestamp = nextTimestamp
            nextTimestamp += FRAME
            val wasSending = sending
            sending = holdToTalk || gate.shouldSend(frame)
            if (sending) {
                val encodeStart = nowMicros()
                val length = codec.encode(frame, encoded)
                encodeTimes.record(nowMicros() - encodeStart)
                pipe.send(outgoing, LabPacket.writeSound(outgoing, timestamp and 0xFFFF_FFFFL, encoded, length))
            } else if (wasSending) {
                send(LabPacket.TalkEnd)
            }
            if (nowMicros() - started > FRAME_MICROS) missedDeadlines++
            sending != wasSending
        }
        if (changed) publish()
    }

    // The receive thread.
    private fun receive(bytes: ByteArray, length: Int) {
        when (val packet = LabPacket.read(bytes, length)) {
            is LabPacket.Sound -> {
                synchronized(receiveLock) { jitter.push(packet.timestamp, packet.payload) }
                lastSoundAt = nowMicros()
                if (!remoteTalking) {
                    remoteTalking = true
                    publish()
                }
            }
            LabPacket.TalkEnd -> {
                synchronized(receiveLock) { jitter.talkEnded() }
                if (remoteTalking) {
                    remoteTalking = false
                    publish()
                }
            }
            is LabPacket.Ping -> send(LabPacket.Pong(packet.micros))
            is LabPacket.Pong -> rttMs = ((nowMicros() - packet.micros) / 1000).toInt()
            null -> Unit
        }
    }

    // The audio thread. The buffer keeps playing while muted, so no old sound waits for the release.
    private fun pull(out: FloatArray) {
        val next = synchronized(receiveLock) { jitter.pop() }
        val heard = when (next) {
            is Playout.Packet -> {
                decode(next.bytes)
                true
            }
            Playout.Lost -> {
                codec.conceal(voice)
                true
            }
            Playout.Silent -> false
        }
        if (heard && !muted) VoiceMixer.mix(voices, FRAME, out) else out.fill(0f, 0, FRAME)
    }

    // A broken packet counts as lost, and the decoder hides it.
    private fun decode(packet: ByteArray) {
        synchronized(receiveLock) { played++ }
        try {
            codec.decode(packet, packet.size, voice)
        } catch (e: Exception) {
            synchronized(receiveLock) { badPackets++ }
            codec.conceal(voice)
        }
    }

    private fun send(packet: LabPacket) {
        val buffer = ByteArray(LabPacket.CONTROL_BYTES)
        pipe.send(buffer, packet.write(buffer))
    }

    private fun publish() {
        stateNow.value = snapshot()
    }

    private fun snapshot(): LabState {
        val sent = synchronized(sendLock) {
            LabState(
                style = style(),
                speaking = speaking,
                micOpen = micOpen,
                sending = sending,
                remoteTalking = remoteTalking,
                rttMs = rttMs,
                delayFrames = 0,
                lostPercent = 0,
                encodeP50 = encodeTimes.percentile(0.5),
                encodeP95 = encodeTimes.percentile(0.95),
                encodeP99 = encodeTimes.percentile(0.99),
                missedDeadlines = missedDeadlines,
                pressToReadyMs = pressToReadyMs,
            )
        }
        return synchronized(receiveLock) {
            val lost = jitter.lostCount + badPackets
            val total = played + jitter.lostCount
            sent.copy(delayFrames = jitter.delayFrames, lostPercent = if (total == 0) 0 else lost * 100 / total)
        }
    }

    companion object {
        /** The movie's sound fades from the room for this long before the microphone opens. */
        const val MIC_GUARD_MS = 100L

        private const val FRAME = 960
        private const val SAMPLE_RATE = 48_000L
        private const val FRAME_MICROS = 20_000L
        private const val PING_EVERY_MS = 1_000L
        private const val TALK_TIMEOUT_MICROS = 500_000L
    }
}
