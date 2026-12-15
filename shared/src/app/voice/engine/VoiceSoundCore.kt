package app.voice.engine

import app.voice.MovieSilence
import app.voice.OutputRoute
import app.voice.SpeakStyle
import app.voice.audio.JitterBuffer
import app.voice.audio.Playout
import app.voice.audio.TimingStats
import app.voice.audio.VoiceGate
import app.voice.audio.VoiceMixer
import app.voice.audio.VoiceCapture
import app.voice.audio.VoicePlayout
import app.voice.audio.MicSource
import app.voice.net.SendLevel
import app.voice.protocol.StateEvent
import app.voice.protocol.VoiceMode
import app.voice.speakStyleFor
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/** The Opus encoder of the own voice. [bitrate] can change between two frames. */
interface VoiceEncoder {
    var bitrate: Int

    /** Returns the packet length. [out] holds the largest packet. */
    fun encode(frame: FloatArray, out: ByteArray): Int
}

/** One Opus decoder per member, because an Opus decoder keeps state between packets. */
interface VoiceDecoder {
    fun decode(packet: ByteArray, length: Int, out: FloatArray)
    fun conceal(out: FloatArray)
}

/** A part of the device that did not start. */
enum class AudioFailure {
    /** The microphone did not start, so speak dropped to hear. */
    Microphone,

    /** The sound output did not start, so the voices cannot play. It is tried again at the next mode change. */
    Speaker,
}

/** Where the own sound goes: to every linked member. */
interface SoundOut {
    fun sendSound(timestamp: Long, opus: ByteArray, length: Int)
    fun sendState(event: StateEvent, timestamp: Long)
}

/**
 * The sound of voice in one room: the own microphone with the speak rules, and the voices of the
 * members, each with its own jitter buffer, decoder, volume and mute.
 *
 * Call the setters on one thread (the main thread in the app). The capture thread and the audio
 * thread only touch the state behind [sendLock] and [receiveLock].
 */
class VoiceSoundCore(
    private val scope: CoroutineScope,
    private val encoder: VoiceEncoder,
    private val newDecoder: () -> VoiceDecoder,
    private val capture: VoiceCapture,
    private val playout: VoicePlayout,
    private val silence: MovieSilence,
    private val microphoneOpen: (Boolean) -> Unit,
    private val nowMicros: () -> Long,
    private val out: SoundOut,
    /** The core dropped from speak to hear by itself, because the microphone did not start. */
    private val onModeDropped: (VoiceMode) -> Unit,
    /**
     * Where the microphone starts and stops, one call after the other. Opening the microphone can
     * take seconds on iOS with Bluetooth, so the app passes a background thread. Null runs the
     * calls on the caller's thread.
     */
    private val micDispatcher: CoroutineDispatcher? = null,
) {
    /** Called on the caller's thread of the setters when the microphone or the sound output does not start. */
    var onAudioFailure: (AudioFailure) -> Unit = {}

    /** The platform's echo canceller and noise suppressor, or the raw microphone. An open microphone opens again with the new source. */
    var micSource = MicSource.Voice
        set(value) {
            if (field == value) return
            field = value
            if (synchronized(sendLock) { micOpen }) {
                closeMic()
                reconcile()
            }
        }

    @Volatile var mode = VoiceMode.Off
        private set
    @Volatile private var route = OutputRoute.Unknown
    @Volatile private var forced: SpeakStyle? = null

    /** Lower the movie to [DUCK_PERCENT] percent while a member talks. */
    var lowerMovieWhileOthersTalk = false
        set(value) {
            field = value
            applyMovieLevel()
        }

    /** The volume of all voices, in percent. Each member's own volume applies on top. */
    @Volatile var voiceVolume = 100

    /** The level of the own microphone, in percent, applied after the voice gate. */
    @Volatile var micGain = 100

    /** True while the user hears nobody in speak mode: the voices play silent and never lower the movie. */
    var hearNobody = false
        set(value) {
            field = value
            applyMovieLevel()
        }

    val style get() = speakStyleFor(route, forced)

    private var held = false
    private var speakerOn = false
    private var speakerGeneration = 0
    private var speakerRetry: Job? = null

    // Its own scope, so a stop or close of the microphone still runs while the room scope ends.
    private val micScope = micDispatcher?.let { CoroutineScope(SupervisorJob() + it) }
    private var guardPassed = false
    private var guardJob: Job? = null
    private var movieLevel: Int? = null

    // The send side, shared with the capture thread.
    private val sendLock = SynchronizedObject()
    private var micOpen = false
    private var generation = 0
    private var holdToTalk = true
    private var sending = false
    private var nextTimestamp = 0L
    @Volatile private var level = SendLevel.Full

    /** The current sending level, for the voice details. */
    val sendLevel get() = level
    private var gate = VoiceGate()

    // The open microphone keeps the last frames under the gate, so a word start is sent with the word.
    private val preRollFrames = Array(PRE_ROLL) { FloatArray(FRAME) }
    private val preRollTimes = LongArray(PRE_ROLL)
    private var preRollStart = 0
    private var preRollCount = 0
    private val encoded = ByteArray(MAX_OPUS)
    val encodeTimes = TimingStats()
    var missedDeadlines = 0
        private set

    // The receive side, shared by the receive thread and the audio thread.
    private val receiveLock = SynchronizedObject()
    private val peers = mutableMapOf<String, PeerSound>()

    // The member settings stay apart from the sound, because the sound of a member starts with its first packet.
    private val peerVolumes = mutableMapOf<String, Int>()
    private val peerMutes = mutableSetOf<String>()

    // The audio thread only. It is reused for each 20 ms frame.
    private val heard = ArrayList<FloatArray>()
    @Volatile private var mutedForTalk = false

    private val talkersNow = MutableStateFlow<Set<String>>(emptySet())

    /** The members who talk now, for the talking mark and the note on the talk button. */
    val talkers: StateFlow<Set<String>> = talkersNow

    private class PeerSound(val decoder: VoiceDecoder) {
        val jitter = JitterBuffer(frameSamples = FRAME)
        val frame = FloatArray(FRAME)
        var volume = 100
        var muted = false
        var talking = false
        var lastSoundAt = 0L
        var receivedSeen = 0
        var lostSeen = 0
    }

    // ---- Settings and controls (main thread) ----

    /**
     * The speaker opens only while voice is on, so a room without voice holds no audio stream. A
     * sound output that did not start is tried again at each mode change.
     */
    fun setMode(next: VoiceMode) {
        mode = next
        if (next != VoiceMode.Speak) {
            held = false
            hearNobody = false
        }
        reconcile()
        if (next == VoiceMode.Off) {
            speakerRetry?.cancel()
            speakerRetry = null
            speakerGeneration++
            if (speakerOn) playout.stop()
            speakerOn = false
        } else if (!speakerOn) {
            speakerRetry?.cancel()
            speakerRetry = null
            speakerOn = startSpeaker()
            if (!speakerOn) onAudioFailure(AudioFailure.Speaker)
        }
    }

    private fun startSpeaker(): Boolean {
        val started = ++speakerGeneration
        return try {
            playout.start(::pull) { scope.launch { speakerLost(started) } }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The system ended the voice output, for example when iOS changed the audio session for the
     * microphone. The output starts again, so the voices do not go silent for good.
     */
    private fun speakerLost(generation: Int) {
        if (generation != speakerGeneration || mode == VoiceMode.Off || speakerRetry != null) return
        playout.stop()
        speakerOn = false
        speakerRetry = scope.launch {
            for (wait in SPEAKER_RETRY_MS) {
                delay(wait)
                if (mode == VoiceMode.Off || speakerOn) break
                if (startSpeaker()) {
                    speakerOn = true
                    break
                }
            }
            speakerRetry = null
            if (!speakerOn && mode != VoiceMode.Off) onAudioFailure(AudioFailure.Speaker)
        }
    }

    /** The voice detection level of the open microphone, in dB. Lower is more sensitive. */
    var gateOpenDb = VoiceGate.DEFAULT_OPEN_DB
        set(value) {
            field = value
            synchronized(sendLock) { gate = VoiceGate(openDb = value) }
        }

    fun setRoute(next: OutputRoute) {
        route = next
        reconcile()
    }

    fun setForcedStyle(style: SpeakStyle?) {
        forced = style
        reconcile()
    }

    fun setTalkHeld(down: Boolean) {
        if (down && (mode != VoiceMode.Speak || style != SpeakStyle.HoldToTalk)) return
        held = down
        reconcile()
    }

    /** Any thread. No lock, because the network thread calls it while it holds the link lock. */
    fun setSendLevel(next: SendLevel) {
        level = next
        if (next.bitsPerSecond > 0) encoder.bitrate = next.bitsPerSecond
    }

    fun setPeerVolume(peer: String, percent: Int) = synchronized(receiveLock) {
        val volume = percent.coerceIn(0, 200)
        peerVolumes[peer] = volume
        peers[peer]?.volume = volume
    }

    /** A muted member is not heard and does not lower the movie. */
    fun setPeerMuted(peer: String, muted: Boolean) {
        synchronized(receiveLock) {
            if (muted) peerMutes += peer else peerMutes -= peer
            peers[peer]?.muted = muted
        }
        applyMovieLevel()
    }

    fun peerGone(peer: String) {
        synchronized(receiveLock) { peers.remove(peer) }
        setTalking(peer, false)
    }

    fun close() {
        setMode(VoiceMode.Off)
        onMicThread { capture.close() }
        synchronized(receiveLock) {
            peers.clear()
            peerVolumes.clear()
            peerMutes.clear()
        }
        talkersNow.value = emptySet()
    }

    // ---- Receive (network thread) ----

    fun receiveSound(peer: String, timestamp: Long, opus: ByteArray) {
        if (mode == VoiceMode.Off) return
        synchronized(receiveLock) {
            val sound = peers.getOrPut(peer) {
                PeerSound(newDecoder()).also {
                    it.volume = peerVolumes[peer] ?: 100
                    it.muted = peer in peerMutes
                }
            }
            sound.jitter.push(timestamp, opus)
            sound.lastSoundAt = nowMicros()
        }
        setTalking(peer, true)
    }

    fun receiveState(peer: String, event: StateEvent) {
        when (event) {
            StateEvent.TalkEnd, StateEvent.Goodbye -> {
                synchronized(receiveLock) { peers[peer]?.jitter?.talkEnded() }
                setTalking(peer, false)
            }
            StateEvent.TalkStart, StateEvent.None -> Unit
        }
    }

    /** The received and lost sound packets of [peer] since the last call, for its loss report. A doubled or late packet is not counted. */
    fun takeLossReport(peer: String): Pair<Int, Int> = synchronized(receiveLock) {
        val sound = peers[peer] ?: return@synchronized 0 to 0
        val lost = sound.jitter.lostCount - sound.lostSeen
        sound.lostSeen = sound.jitter.lostCount
        val received = sound.jitter.receivedCount - sound.receivedSeen
        sound.receivedSeen = sound.jitter.receivedCount
        received.coerceAtLeast(0) to lost.coerceAtLeast(0)
    }

    /** Marks members silent whose last sound is older than [TALK_TIMEOUT_MICROS]. Called about once a second. */
    fun expireTalkers() {
        val now = nowMicros()
        val quiet = synchronized(receiveLock) {
            peers.filter { (_, s) -> s.talking && now - s.lastSoundAt > TALK_TIMEOUT_MICROS }.keys
        }
        quiet.forEach { setTalking(it, false) }
    }

    private fun setTalking(peer: String, talking: Boolean) {
        val changed = synchronized(receiveLock) {
            val sound = peers[peer]
            if (sound != null && sound.talking != talking) {
                sound.talking = talking
            }
            val set = peers.filter { it.value.talking }.keys
            if (set != talkersNow.value) set else null
        }
        if (changed != null) {
            talkersNow.value = changed
            // The movie level changes on the caller's thread of the setters, never on the network thread.
            scope.launch { applyMovieLevel() }
        }
    }

    // ---- The speak rules ----

    /** Brings the microphone, the movie level and the mute in line with the mode, the route and the button. */
    private fun reconcile() {
        val style = style
        if (style == SpeakStyle.OpenMicrophone) held = false
        val speak = mode == VoiceMode.Speak
        val holding = speak && style == SpeakStyle.HoldToTalk && held
        if (!holding) {
            guardJob?.cancel()
            guardJob = null
            guardPassed = false
        } else if (guardJob == null && !guardPassed) {
            guardJob = scope.launch {
                delay(MIC_GUARD_MS)
                guardJob = null
                guardPassed = true
                reconcile()
            }
        }
        val wantMic = speak && (style == SpeakStyle.OpenMicrophone || (holding && guardPassed))
        val open = synchronized(sendLock) {
            val nextHold = style == SpeakStyle.HoldToTalk
            // Frames kept under the open microphone belong to that opening only.
            if (nextHold != holdToTalk) preRollCount = 0
            holdToTalk = nextHold
            micOpen
        }
        // The microphone closes before the movie comes back, so the movie never reaches it.
        if (open && !wantMic) closeMic()
        mutedForTalk = holding
        applyMovieLevel()
        if (wantMic && !open && !openMic()) micFailed()
    }

    /** The key never shows a microphone that does not work: speak drops to hear. */
    private fun micFailed() {
        mode = VoiceMode.Hear
        held = false
        hearNobody = false
        reconcile()
        onModeDropped(VoiceMode.Hear)
        onAudioFailure(AudioFailure.Microphone)
    }

    private fun applyMovieLevel() {
        val othersTalk = synchronized(receiveLock) { talkersNow.value.any { it !in peerMutes } }
        val wanted = when {
            mutedForTalk -> 0
            lowerMovieWhileOthersTalk && mode != VoiceMode.Off && !hearNobody && othersTalk -> DUCK_PERCENT
            else -> null
        }
        if (wanted == movieLevel) return
        if (movieLevel != null) silence.end()
        movieLevel = wanted
        if (wanted != null) silence.begin(wanted)
    }

    /**
     * False when the microphone did not start. The state is then closed again, so a later try opens
     * it. With a [micDispatcher], the start runs there and this returns true: a failed start drops
     * speak to hear later, on the caller's thread.
     */
    private fun openMic(): Boolean {
        val opened = synchronized(sendLock) {
            generation++
            micOpen = true
            sending = false
            gate.reset()
            preRollCount = 0
            nextTimestamp = maxOf(nextTimestamp, nowMicros() * SAMPLE_RATE / 1_000_000)
            generation
        }
        val source = micSource
        fun start(): Boolean {
            microphoneOpen(true)
            return try {
                capture.start(source) { frame -> captured(opened, frame) }
                true
            } catch (_: Exception) {
                microphoneOpen(false)
                false
            }
        }
        if (micScope == null) {
            if (start()) return true
            synchronized(sendLock) { micOpen = false }
            return false
        }
        micScope.launch {
            if (start()) return@launch
            scope.launch {
                val current = synchronized(sendLock) {
                    (opened == generation && micOpen).also { if (it) micOpen = false }
                }
                if (current && mode == VoiceMode.Speak) micFailed()
            }
        }
        return true
    }

    private fun closeMic() {
        synchronized(sendLock) {
            micOpen = false
            if (sending) {
                sending = false
                out.sendState(StateEvent.TalkEnd, nextTimestamp and 0xFFFF_FFFFL)
            }
        }
        onMicThread {
            capture.stop()
            microphoneOpen(false)
        }
    }

    private fun onMicThread(block: () -> Unit) {
        if (micScope == null) block() else micScope.launch { block() }
    }

    // The capture thread. A frame of an older opening, or after the close, is dropped.
    private fun captured(opened: Int, frame: FloatArray) {
        val started = nowMicros()
        synchronized(sendLock) {
            if (!micOpen || opened != generation) return
            val timestamp = nextTimestamp and 0xFFFF_FFFFL
            nextTimestamp += FRAME
            val wasSending = sending
            // The level applies before the gate, so a higher Speak level also opens the gate sooner.
            applyGain(frame, micGain)
            sending = level != SendLevel.Paused && (holdToTalk || gate.shouldSend(frame))
            if (sending) {
                if (!wasSending) {
                    out.sendState(StateEvent.TalkStart, if (preRollCount > 0) preRollTimes[preRollStart] else timestamp)
                    sendPreRoll()
                }
                send(timestamp, frame)
            } else {
                if (wasSending) out.sendState(StateEvent.TalkEnd, timestamp)
                // A paused sender keeps nothing, so no frame from the pause goes out later.
                if (level == SendLevel.Paused) preRollCount = 0 else if (!holdToTalk) keepPreRoll(timestamp, frame)
            }
            if (nowMicros() - started > FRAME_MICROS) missedDeadlines++
        }
    }

    // The capture thread, under sendLock.
    private fun send(timestamp: Long, frame: FloatArray) {
        val encodeStart = nowMicros()
        val length = encoder.encode(frame, encoded)
        encodeTimes.record(nowMicros() - encodeStart)
        out.sendSound(timestamp, encoded, length)
    }

    // The capture thread, under sendLock. The oldest frame goes when the store is full.
    private fun keepPreRoll(timestamp: Long, frame: FloatArray) {
        val slot = (preRollStart + preRollCount) % PRE_ROLL
        frame.copyInto(preRollFrames[slot], 0, 0, FRAME)
        preRollTimes[slot] = timestamp
        if (preRollCount < PRE_ROLL) preRollCount++ else preRollStart = (preRollStart + 1) % PRE_ROLL
    }

    // The capture thread, under sendLock. The kept frames go out oldest first, with their own timestamps.
    private fun sendPreRoll() {
        repeat(preRollCount) { i ->
            val slot = (preRollStart + i) % PRE_ROLL
            send(preRollTimes[slot], preRollFrames[slot])
        }
        preRollStart = 0
        preRollCount = 0
    }

    // The audio thread. The buffers keep playing while muted, so no old sound waits for the release.
    private fun pull(frame: FloatArray) {
        heard.clear()
        synchronized(receiveLock) {
            for (sound in peers.values) {
                val played = when (val next = sound.jitter.pop()) {
                    is Playout.Packet -> {
                        try {
                            sound.decoder.decode(next.bytes, next.bytes.size, sound.frame)
                        } catch (_: Exception) {
                            sound.decoder.conceal(sound.frame)
                        }
                        true
                    }
                    Playout.Lost -> {
                        sound.decoder.conceal(sound.frame)
                        true
                    }
                    Playout.Silent -> false
                }
                if (!played || sound.muted) continue
                val percent = sound.volume * voiceVolume / 100
                if (percent != 100) {
                    val scale = percent / 100f
                    for (i in 0 until FRAME) sound.frame[i] *= scale
                }
                heard += sound.frame
            }
        }
        if (heard.isEmpty() || mutedForTalk || mode == VoiceMode.Off || hearNobody) frame.fill(0f, 0, FRAME) else VoiceMixer.mix(heard, FRAME, frame)
    }

    companion object {
        /** Scales [frame] by [percent] and keeps each sample in the -1 to 1 range. */
        internal fun applyGain(frame: FloatArray, percent: Int) {
            if (percent == 100) return
            val scale = percent / 100f
            for (i in frame.indices) frame[i] = (frame[i] * scale).coerceIn(-1f, 1f)
        }

        const val FRAME = 960
        const val SAMPLE_RATE = 48_000L
        const val MAX_OPUS = 1275
        const val DUCK_PERCENT = 40

        /** The frames from before the gate opens that go out with a word: 80 ms, about one syllable start. */
        const val PRE_ROLL = 4

        /** The waits before each new start of a lost voice output. */
        private val SPEAKER_RETRY_MS = longArrayOf(200, 1_000, 3_000)
        private const val MIC_GUARD_MS = 100L
        private const val FRAME_MICROS = 20_000L
        private const val TALK_TIMEOUT_MICROS = 600_000L
    }
}
