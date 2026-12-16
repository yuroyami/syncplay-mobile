package app.voice

/**
 * False while voice chat is not part of a release. Rooms then build no voice and send no voice
 * entry, the settings have no voice page, and a hosted server neither claims nor relays voice.
 * Newer clients then see this release as one without voice. Only a new build can change this value.
 *
 * A release with voice also needs the microphone entries back: RECORD_AUDIO, FOREGROUND_SERVICE_MICROPHONE
 * and the microphone service type in the Android manifest, and the microphone text and audio-input
 * entitlement in packageDesktop.kt. The iOS Info.plist keeps NSMicrophoneUsageDescription, because
 * App Store Connect refuses a build whose code references the microphone API without it.
 */
const val VOICE_IN_RELEASE = false

/** Whether rooms and the hosted server use voice. Only tests change it, to check voice while a release ships without it. */
internal var voiceEnabled: Boolean = VOICE_IN_RELEASE
