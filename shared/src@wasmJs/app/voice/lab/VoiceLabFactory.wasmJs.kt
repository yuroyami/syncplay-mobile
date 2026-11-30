package app.voice.lab

import app.voice.MovieSilence
import kotlinx.coroutines.CoroutineScope

/** The browser has no raw UDP socket, so the web app has no lab. */
actual fun createVoiceLab(scope: CoroutineScope, silence: MovieSilence): VoiceLab? = null
