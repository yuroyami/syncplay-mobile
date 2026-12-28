package app.preferences.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Campaign
import app.voice.ui.VoiceChatGlyph
import app.preferences.Preferences.VOICE_CONSENT
import app.preferences.Preferences.VOICE_DEFAULT_MODE
import app.preferences.Preferences.VOICE_SPEAK_STYLE
import app.preferences.Preferences.VOICE_MIC_SENSITIVITY
import app.preferences.Preferences.VOICE_VOLUME
import app.preferences.Preferences.VOICE_LOWER_MOVIE
import app.preferences.Preferences.VOICE_NOISE_SUPPRESSION
import app.preferences.Preferences.VOICE_STUN_SERVERS
import app.utils.Platform
import app.utils.platform
import androidx.compose.material.icons.filled.ConnectWithoutContact
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.SettingsSuggest
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VideoLabel
import app.player.resolver.hasMediaResolver
import app.preferences.Preferences.AUDIO_VISUALIZATION
import app.preferences.Preferences.AUDIO_LANG
import app.preferences.Preferences.CHAT_COLORS_ENTRY
import app.preferences.Preferences.CLEAR_LOGS
import app.preferences.Preferences.GIF_REMEMBER_RECENTS
import app.preferences.Preferences.CC_LANG
import app.preferences.Preferences.CUSTOM_SEEK_AMOUNT
import app.preferences.Preferences.CUSTOM_SEEK_FRONT
import app.preferences.Preferences.DISPLAY_LANG
import app.preferences.Preferences.ERASE_SHORTCUTS
import app.preferences.Preferences.DISABLE_FROSTED_GLASS
import app.preferences.Preferences.EXPORT_SETTINGS
import app.preferences.Preferences.IMPORT_SETTINGS
import app.preferences.Preferences.EXPORT_LOGS
import app.preferences.Preferences.FILE_MISMATCH_WARNING
import app.preferences.Preferences.GLOBAL_RESET_DEFAULTS
import app.preferences.Preferences.HAPTICS_ON_CONTROLS
import app.preferences.Preferences.REDUCE_MOTION
import app.preferences.Preferences.HAPTIC_ON_CHAT
import app.preferences.Preferences.HUD_AUTO_HIDE_SECONDS
import app.preferences.Preferences.HAPTIC_ON_CONNECTION
import app.preferences.Preferences.HAPTIC_ON_JOINED
import app.preferences.Preferences.HAPTIC_ON_LEFT
import app.preferences.Preferences.HAPTIC_ON_PAUSED
import app.preferences.Preferences.HAPTIC_ON_PLAYED
import app.preferences.Preferences.HAPTIC_ON_PLAYLIST
import app.preferences.Preferences.HAPTIC_ON_SEEKED
import app.preferences.Preferences.OSD_DURATION
import app.preferences.Preferences.OSD_NON_OPERATOR
import app.preferences.Preferences.OSD_OTHER_ROOM
import app.preferences.Preferences.OSD_SAME_ROOM
import app.preferences.Preferences.OSD_SLOWDOWN
import app.preferences.Preferences.OSD_WARNINGS
import app.preferences.Preferences.CHAPTER_DOTS_CLICKABLE
import app.preferences.Preferences.SHOW_CHAPTER_DOTS
import app.preferences.Preferences.HASH_FILENAME
import app.preferences.Preferences.HASH_FILESIZE
import app.preferences.Preferences.INROOM_RESET_DEFAULTS
import app.preferences.Preferences.MEDIA_DIRECTORIES
import app.preferences.Preferences.RESUME_PLAYBACK
import app.preferences.Preferences.MEDIA_RESOLVER_ENABLED
import app.preferences.Preferences.MSG_BG_OPACITY
import app.preferences.Preferences.MSG_BOX_ACTION
import app.preferences.Preferences.MSG_FADING_DURATION
import app.preferences.Preferences.MSG_FONTSIZE
import app.preferences.Preferences.MSG_MAXCOUNT
import app.preferences.Preferences.MSG_OUTLINE_THICKNESS
import app.preferences.Preferences.MSG_SHADOW_ACTIVATE
import app.preferences.Preferences.NETWORK_ENGINE
import app.preferences.Preferences.PAUSE_ON_SOMEONE_LEAVE
import app.preferences.Preferences.READY_FIRST_HAND
import app.preferences.Preferences.RECONNECTION_INTERVAL
import app.preferences.Preferences.REMEMBER_INFO
import app.preferences.Preferences.SEEK_BACKWARD_JUMP
import app.preferences.Preferences.SEEK_FORWARD_JUMP
import app.preferences.Preferences.SHOW_SETTING_DESCRIPTIONS
import app.preferences.Preferences.SUBTITLE_SIZE
import app.preferences.Preferences.VIDEO_BACKGROUND_COLOR
import app.preferences.Preferences.SYNC_DONT_SLOW_WITH_ME
import app.preferences.Preferences.SYNC_FASTFORWARD
import app.preferences.Preferences.SYNC_REWIND
import app.preferences.Preferences.AUTOPLAY
import app.preferences.Preferences.SYNC_FASTFORWARD_THRESHOLD
import app.preferences.Preferences.SYNC_REWIND_THRESHOLD
import app.preferences.Preferences.USER_TIME_OFFSET
import app.preferences.Preferences.SYNC_SLOWDOWN_THRESHOLD
import app.preferences.Preferences.SYNC_SLOWDOWN
import app.preferences.Preferences.TLS_ENABLE
import app.preferences.Preferences.TLS_REQUIRED
import app.preferences.Preferences.TRUSTED_DOMAINS
import app.preferences.Preferences.UNPAUSE_ACTION
import app.preferences.Preferences.KEEP_SOUND_AWAY
import app.room.sharedplaylist.mediaFoldersSupported
import app.utils.supportsBackgroundSound
import app.room.ui.misc.VisualizerNoticeControl

val GLOBAL_GENERAL = SettingCategory(
    key = "general",
    title = { it.settingsCategGeneral },
    icon = Icons.Filled.SettingsSuggest
) {
    +REMEMBER_INFO
    +SHOW_SETTING_DESCRIPTIONS
    +HAPTICS_ON_CONTROLS
        +REDUCE_MOTION
    // A browser has no launcher shortcuts and no media folders.
    if (platform != Platform.Web) +ERASE_SHORTCUTS
    if (mediaFoldersSupported) +MEDIA_DIRECTORIES
    +RESUME_PLAYBACK
    // Only a phone or a tablet leaves the screen with the room still wanted. See KEEP_SOUND_AWAY.
    if (supportsBackgroundSound) +KEEP_SOUND_AWAY
}

val GLOBAL_LANGUAGE = SettingCategory(
    key = "language",
    title = { it.settingsCategLanguage },
    icon = Icons.Filled.Translate
) {
    +DISPLAY_LANG
    +AUDIO_LANG
    +CC_LANG
}

val GLOBAL_SYNCING = SettingCategory(
    key = "syncing",
    title = { it.settingsCategSyncing },
    icon = Icons.Filled.ConnectWithoutContact
) {
    group({ it.settingsGroupReadiness }) {
        +READY_FIRST_HAND
        +UNPAUSE_ACTION
        +PAUSE_ON_SOMEONE_LEAVE
    }
    group({ it.settingsGroupPrivacy }) {
        +FILE_MISMATCH_WARNING
        +HASH_FILENAME
        +HASH_FILESIZE
    }
}

val GLOBAL_NETWORK = SettingCategory(
    key = "network",
    title = { it.settingsCategNetwork },
    icon = Icons.Filled.Hub
) {
    group({ it.settingsGroupConnection }) {
        +TLS_ENABLE
        +TLS_REQUIRED
        +NETWORK_ENGINE
    }
    group({ it.settingsGroupLinks }) {
        if (hasMediaResolver) +MEDIA_RESOLVER_ENABLED
        +TRUSTED_DOMAINS
    }
}

val GLOBAL_ADVANCED = SettingCategory(
    key = "advanced",
    title = { it.settingsCategAdvanced },
    icon = Icons.Filled.Stream
) {
    +DISABLE_FROSTED_GLASS
    group({ it.settingsGroupLogs }) {
        +EXPORT_SETTINGS
        +IMPORT_SETTINGS
        +EXPORT_LOGS
        +CLEAR_LOGS
    }
    +GLOBAL_RESET_DEFAULTS
}

val INROOM_SYNC = SettingCategory(
    key = "room-sync",
    title = { it.uisettingCategSyncMechanisms },
    icon = Icons.Filled.ConnectWithoutContact,
) {
    +SYNC_DONT_SLOW_WITH_ME
    +AUTOPLAY
    +USER_TIME_OFFSET
    // Each threshold sits under the switch it belongs to, and greys out with it.
    +SYNC_FASTFORWARD
    +SYNC_FASTFORWARD_THRESHOLD
    +SYNC_SLOWDOWN
    +SYNC_SLOWDOWN_THRESHOLD
    +SYNC_REWIND
    +SYNC_REWIND_THRESHOLD
}

val INROOM_CHAT_PROPERTIES = SettingCategory(
    key = "room-chat",
    title = { it.uisettingCategChatProperties },
    icon = Icons.AutoMirrored.Filled.Chat
) {
    group({ it.settingsGroupMessages }) {
        +CHAT_COLORS_ENTRY
        +MSG_OUTLINE_THICKNESS
        +MSG_SHADOW_ACTIVATE
        +MSG_BOX_ACTION
        +MSG_BG_OPACITY
        +MSG_FONTSIZE
        +MSG_FADING_DURATION
        +MSG_MAXCOUNT
        +GIF_REMEMBER_RECENTS
    }
}

/**
 * What the room may draw over the video, and for how long. Chat is a log that the user reads, but
 * these notices interrupt, so they get their own category instead of a group under chat.
 */
val INROOM_NOTICES = SettingCategory(
    key = "room-notices",
    title = { it.uisettingCategNotices },
    icon = Icons.Filled.Campaign,
) {
    +OSD_DURATION
    +OSD_SAME_ROOM
    +OSD_NON_OPERATOR
    +OSD_OTHER_ROOM
    +OSD_SLOWDOWN
    +OSD_WARNINGS
}

val INROOM_PLAYER_SETTINGS = SettingCategory(
    key = "room-player",
    title = { it.uisettingCategPlayerSettings },
    icon = Icons.Filled.VideoLabel,
) {
    +SUBTITLE_SIZE
    +HUD_AUTO_HIDE_SECONDS
    if (supportsBackgroundSound) +KEEP_SOUND_AWAY
    group({ it.settingsGroupSeeking }) {
        +SEEK_FORWARD_JUMP
        +SEEK_BACKWARD_JUMP
        +CUSTOM_SEEK_FRONT
        +CUSTOM_SEEK_AMOUNT
    }
    group({ it.settingsGroupSubtitles }) {
        /* The preferred track languages, repeated from the global Language category, so that
         * they can also be changed inside a room. */
        +CC_LANG
        +AUDIO_LANG
    }
    group({ it.settingsGroupChapters }) {
        +SHOW_CHAPTER_DOTS
        +CHAPTER_DOTS_CLICKABLE
    }
    group({ it.settingsGroupPicture }) {
        +VIDEO_BACKGROUND_COLOR
    }
}

val INROOM_HAPTICS = SettingCategory(
    key = "room-haptics",
    title = { it.uisettingCategHaptics },
    icon = Icons.Filled.Vibration,
) {
    +HAPTIC_ON_JOINED
    +HAPTIC_ON_LEFT
    +HAPTIC_ON_CHAT
    +HAPTIC_ON_PAUSED
    +HAPTIC_ON_PLAYED
    +HAPTIC_ON_SEEKED
    +HAPTIC_ON_PLAYLIST
    +HAPTIC_ON_CONNECTION
}

val INROOM_ADVANCED = SettingCategory(
    key = "room-advanced",
    title = { it.settingsCategAdvanced },
    icon = Icons.Filled.Stream
) {
    +RECONNECTION_INTERVAL
    +INROOM_RESET_DEFAULTS
}


/** Voice chat between the members of a room. The web app has no voice, so it has no voice rows. */
val VOICE_SETTINGS = SettingCategory(
    key = "voice",
    title = { it.voiceSettings },
    icon = VoiceChatGlyph,
) {
    +VOICE_CONSENT
    +VOICE_DEFAULT_MODE
    +VOICE_SPEAK_STYLE
    +VOICE_MIC_SENSITIVITY
    +VOICE_VOLUME
    +VOICE_LOWER_MOVIE
    +VOICE_NOISE_SUPPRESSION
    +VOICE_STUN_SERVERS
}

private val voiceCategories =
    if (platform == Platform.Web || !app.voice.VOICE_IN_RELEASE) emptyList() else listOf(VOICE_SETTINGS)

val SETTINGS_GLOBAL: List<SettingCategory> =
    listOf(GLOBAL_GENERAL, GLOBAL_LANGUAGE, GLOBAL_SYNCING, GLOBAL_NETWORK) + voiceCategories + GLOBAL_ADVANCED

/**
 * The in-room settings that apply to every engine.
 *
 * Engine-specific rows are not here. Each [app.player.PlayerImpl] returns its own category from
 * [app.player.PlayerImpl.configurableSettings], and [roomSettings] folds the active engine's rows
 * into the player category as its last group.
 */
val SETTINGS_ROOM: List<SettingCategory> = listOf(
    INROOM_SYNC,
    INROOM_CHAT_PROPERTIES,
    INROOM_NOTICES,
    INROOM_PLAYER_SETTINGS,
    INROOM_HAPTICS,
) + voiceCategories + INROOM_ADVANCED

/**
 * The room's categories. The player category also gets the audio visualizer row when the engine
 * supports it, and the active engine's rows as its last group.
 */
fun roomSettings(engine: SettingCategory?, supportsAudioVisualization: Boolean = false): List<SettingCategory> {
    if (engine == null && !supportsAudioVisualization) return SETTINGS_ROOM
    val player = SettingCategory(INROOM_PLAYER_SETTINGS.key, INROOM_PLAYER_SETTINGS.title, INROOM_PLAYER_SETTINGS.icon) {
        INROOM_PLAYER_SETTINGS.groups.forEach { include(it) }
        // The visualizer can flash, so its row asks once before it first turns on.
        if (supportsAudioVisualization) +AUDIO_VISUALIZATION.withControl(VisualizerNoticeControl)
        if (engine != null) include(SettingGroup(engine.title, engine.entries))
    }
    return SETTINGS_ROOM.map { if (it === INROOM_PLAYER_SETTINGS) player else it }
    }
