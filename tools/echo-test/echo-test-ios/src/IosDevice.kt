package app.echotest

import io.github.yuroyami.kiteaudio.input.AudioInputSource
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeVoiceChat
import platform.AVFAudio.AVAudioSessionPortBuiltInReceiver
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.availableInputs
import platform.AVFAudio.currentRoute
import platform.AVFAudio.inputAvailable
import platform.AVFAudio.inputNumberOfChannels
import platform.AVFAudio.otherAudioPlaying
import platform.AVFAudio.outputVolume
import platform.AVFAudio.sampleRate
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIDevice
import platform.posix.uname
import platform.posix.utsname
import kotlin.coroutines.resume

/** An iPhone. Apple's voice processing runs in the microphone, and the movie plays outside it, as a video player does. */
class IosDevice : TestDevice {

    private val session get() = AVAudioSession.sharedInstance()

    override val label = "${machine()}, iOS ${UIDevice.currentDevice.systemVersion}"

    override val methods = listOf(
        Method("raw", "Raw microphone", AudioInputSource.Raw) { record(AVAudioSessionModeDefault) },
        Method("apple", "Apple's voice processing, default mode", AudioInputSource.Voice) { record(AVAudioSessionModeDefault) },
        Method("call", "Apple's voice processing, voice chat mode", AudioInputSource.Voice) { record(AVAudioSessionModeVoiceChat) },
    )

    override suspend fun requestMicrophone(): Boolean = suspendCancellableCoroutine { waiting ->
        session.requestRecordPermission { granted -> if (waiting.isActive) waiting.resume(granted) }
    }

    override fun outputProblem(): String? {
        val ports = session.currentRoute.outputs.filterIsInstance<AVAudioSessionPortDescription>()
        val other = ports.firstOrNull { it.portType != AVAudioSessionPortBuiltInSpeaker && it.portType != AVAudioSessionPortBuiltInReceiver }
        return other?.let { "Disconnect \"${it.portName}\" first. The test needs the loudspeaker of the phone." }
    }

    override fun volumePercent(): Int = (session.outputVolume * 100).toInt()

    override fun audioState(): String {
        val inputs = session.currentRoute.inputs.filterIsInstance<AVAudioSessionPortDescription>().map { it.portType }
        val available = session.availableInputs.orEmpty().filterIsInstance<AVAudioSessionPortDescription>().map { it.portType }
        return "category ${session.category}, mode ${session.mode}, input route $inputs, available inputs $available, " +
            "input available ${session.inputAvailable}, input channels ${session.inputNumberOfChannels}, " +
            "rate ${session.sampleRate}, other audio ${session.otherAudioPlaying}"
    }

    // Positional arguments, because named ones do not resolve between the overloads of setCategory.
    private fun record(mode: String?) {
        val taken = session.setCategory(AVAudioSessionCategoryPlayAndRecord, mode, AVAudioSessionCategoryOptionDefaultToSpeaker, null)
        if (!taken || !session.setActive(true, null)) throw TakeFailed("iOS refused the audio session.")
    }

    // Playback brings the sound of "Hear what your friends would hear" to the loudspeaker at full level.
    override fun restore() {
        session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, 0uL, null)
    }

    override fun save(run: String, name: String, bytes: ByteArray): String {
        val documents = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
        val folder = "$documents/$run"
        NSFileManager.defaultManager.createDirectoryAtPath(folder, true, null, null)
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        check(data.writeToFile("$folder/$name", true)) { "iOS did not save $name." }
        return "the Files app, On My iPhone, Echo Test, $run"
    }

    private fun machine(): String = memScoped {
        val system = alloc<utsname>()
        uname(system.ptr)
        system.machine.toKString()
    }
}
