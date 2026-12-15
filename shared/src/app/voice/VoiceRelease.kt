package app.voice

/**
 * False while voice chat is not part of a release. Rooms then build no voice and the settings
 * have no voice page, as in the web app. Only a new build can change this value.
 */
const val VOICE_IN_RELEASE = false

/** Whether a room builds voice. Only tests change it, to check voice while a release ships without it. */
internal var roomVoiceEnabled: Boolean = VOICE_IN_RELEASE
