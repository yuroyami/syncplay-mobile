package app.voice

import kotlinx.coroutines.CoroutineScope

/** The web app has no voice. */
actual fun createRoomVoice(scope: CoroutineScope, room: VoiceRoom, silence: MovieSilence): RoomVoice? = null
