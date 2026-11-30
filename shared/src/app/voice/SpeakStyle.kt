package app.voice

/** Where the movie and the voices play now. */
enum class OutputRoute { Loudspeaker, WiredHeadphones, BluetoothHeadphones, Unknown }

/** How the user speaks: the open microphone with a voice gate, or a talk button that silences the movie. */
enum class SpeakStyle { OpenMicrophone, HoldToTalk }

/** A forced style wins. Headphones keep the room's sound away from the microphone, so they allow the open microphone. */
fun speakStyleFor(route: OutputRoute, forced: SpeakStyle?): SpeakStyle = forced ?: when (route) {
    OutputRoute.WiredHeadphones, OutputRoute.BluetoothHeadphones -> SpeakStyle.OpenMicrophone
    OutputRoute.Loudspeaker, OutputRoute.Unknown -> SpeakStyle.HoldToTalk
}
