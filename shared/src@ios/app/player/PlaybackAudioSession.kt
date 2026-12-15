package app.player

import app.utils.loggy
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionAllowBluetoothA2DP
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.setActive

/**
 * The one owner of the shared audio session category. The engines ask for movie playback, and
 * voice asks for play-and-record while the microphone is open. The microphone wins, so an engine
 * that starts during a talk does not end the recording.
 */
internal object AudioSessionManager {

    // An engine that starts and the microphone can ask at the same moment. Without the lock the
    // engine could set the playback category after the microphone opened, and end the recording.
    private val lock = SynchronizedObject()
    private var microphoneOpen = false

    /** Video playback. Picture-in-picture needs this category, and without it the small window does not open. */
    fun playbackWanted() = synchronized(lock) { apply() }

    /** Play-and-record while [open] is true. The microphone records only in that category. */
    fun setMicrophoneOpen(open: Boolean) = synchronized(lock) {
        microphoneOpen = open
        apply()
    }

    private fun apply() {
        try {
            val session = AVAudioSession.sharedInstance()
            // Positional arguments on purpose. Kotlin/Native's Objective-C interop exposes several
            // `setCategory:*:` and `setActive:*:` overloads with the same base name, so named
            // arguments can fail to resolve. Positional ones pick the shortest matching overload.
            val taken = if (microphoneOpen) {
                val options = AVAudioSessionCategoryOptionAllowBluetoothA2DP or AVAudioSessionCategoryOptionDefaultToSpeaker
                session.setCategory(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeDefault, options, null)
            } else {
                session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, 0uL, null)
            }
            // A refused category leaves the old one, and the microphone does not record in the playback category.
            if (!taken) loggy("AVAudioSession refused the category for ${if (microphoneOpen) "recording" else "playback"}")
            if (!session.setActive(true, null)) loggy("AVAudioSession did not become active")
        } catch (e: Exception) {
            loggy("AVAudioSession configure failed: ${e.message}")
        }
    }
}

/** Every iOS engine calls this before it plays. While the microphone is open, the session stays play-and-record. */
internal fun configurePlaybackAudioSession() = AudioSessionManager.playbackWanted()
