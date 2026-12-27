package app

import app.voice.ui.chooseVoiceMode
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.withResumed
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioAttributes
import android.os.VibratorManager
import android.os.VibrationAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.home.HomeViewmodel
import androidx.media3.session.MediaSession
import app.player.RoomMediaSessionHolder
import app.player.RoomMediaSessionPlayer
import app.player.SyncplayMediaSessionService
import app.server.SyncplayServerService
import app.home.JoinConfig
import app.utils.appName
import app.utils.contextObtainer
import app.utils.isTelevision
import app.utils.loggy
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce

/**
 * The Android side of [PlatformCallback], which is how shared code asks the platform for things
 * such as brightness, volume and shortcuts. It holds the Activity weakly.
 *
 * `platformCallback` is a process-wide reference, and the Activity is recreated on a theme,
 * locale or font-size change (those are not in its configChanges list). A strong reference would
 * keep the dead Activity alive for the life of the process and keep sending it work, such as a
 * brightness change or a file picker for a window that is gone. Each call that needs the
 * Activity reads the live one and returns early when there is none.
 */
internal class AndroidPlatformCallback(
    private val ref: WeakReference<SyncplayActivity>,
) : PlatformCallback {

    private val activity: SyncplayActivity? get() = ref.get()

    /** Services and system settings belong to the process, not to one window. */
    private val appContext: Context get() = contextObtainer().applicationContext

    private val audioManager by lazy { appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    // The room hides the bars, and the mask zeroes their insets, but not the height at rest.
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun statusBarsAtRest(): WindowInsets = WindowInsets.statusBarsIgnoringVisibility

    // A device feature cannot change while the app runs, so the system is asked once.
    override val supportsPictureInPicture: Boolean by lazy {
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    /* A television cannot turn. From Android 16, the system ignores the orientation request of an
     * app on a screen at least 600dp wide on its short side, so the key would do nothing there.
     * Read on each call, because a foldable changes that width. */
    override val canHoldLandscape: Boolean
        get() = !isTelevision() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || appContext.resources.configuration.smallestScreenWidthDp < 600)

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun mediaSessionInitialize(viewmodel: app.room.RoomViewmodel) {
        val a = activity ?: return
        // The engine calls this each time it creates its video view, also after Android recreates
        // the Activity. The room keeps its session then, because the session reads the room.
        if (!RoomMediaSessionHolder.isFor(viewmodel)) {
            // Media3 allows one live session per ID, so release the old session before the build.
            // The voice state stays: this room may have turned voice on before its engine started.
            RoomMediaSessionHolder.releaseSession()
            // Build the session here and leave it in RoomMediaSessionHolder for the service,
            // because the player behind it is whichever engine the room built.
            val player = RoomMediaSessionPlayer(viewmodel, android.os.Looper.getMainLooper())
            // A tap on the notification brings the room back. The session offers no other control.
            val openRoom = android.app.PendingIntent.getActivity(
                appContext, 0,
                Intent(appContext, SyncplayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            RoomMediaSessionHolder.install(MediaSession.Builder(appContext, player).setSessionActivity(openRoom).build())
            // Android refused the foreground: a room away from the screen cannot play, so it holds.
            RoomMediaSessionHolder.onForegroundRefused = {
                if (viewmodel.uiState.isAway) viewmodel.uiState.hold(app.room.HoldReason.ListeningEnded)
            }
            // The notification keys. Talk asks for nothing new: it shows only when the service already holds the microphone.
            RoomMediaSessionHolder.voiceAction = { mode ->
                viewmodel.viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) { viewmodel.chooseVoiceMode(mode) }
            }
            RoomMediaSessionHolder.leave = {
                viewmodel.viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) { viewmodel.goHome() }
            }
            app.player.AwayListening.watchHeadphones(appContext, viewmodel)
            // A new picture shape reshapes the picture-in-picture window. A moved picture (a turn
            // of the device) moves the window's start.
            viewmodel.viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                val moves = app.room.VideoBounds.changes.debounce(BOUNDS_SETTLE)
                combine(viewmodel.playerManager.videoAspect, moves) { _, _ -> }
                    .collect { activity?.updatePiPParams() }
            }
        }
        // The service enters the foreground itself when the room needs it (sound or voice away from
        // the screen). startForegroundService here would start Android's startForeground deadline
        // before the room needs it.
        a.startService(Intent(a, SyncplayMediaSessionService::class.java))
    }

    /* A television is the shared screen, so it never plays away from it. */
    override val supportsBackgroundSound: Boolean
        get() = !isTelevision()

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun backgroundSoundReady(ready: Boolean) {
        RoomMediaSessionHolder.setReadyOnScreen(ready)
    }

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onListeningAway(viewmodel: app.room.RoomViewmodel, active: Boolean) {
        RoomMediaSessionHolder.setListeningAway(active)
        app.player.AwayListening.update(appContext, viewmodel, active)
    }

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onRoomVoice(viewmodel: app.room.RoomViewmodel, mode: app.voice.protocol.VoiceMode) {
        RoomMediaSessionHolder.setVoice(mode)
        app.player.AwayListening.voice(appContext, mode != app.voice.protocol.VoiceMode.Off)
    }

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun mediaSessionFinalize() {
        app.player.AwayListening.watchHeadphones(appContext, null)
        app.player.AwayListening.voice(appContext, false)
        RoomMediaSessionHolder.clear()
        appContext.stopService(Intent(appContext, SyncplayMediaSessionService::class.java))
    }

    // These three use the application context: the server goes on after its activity is swiped
    // away, and its notification must still follow it (#304).
    override fun serverServiceStart(port: Int) {
        appContext.startForegroundService(
            Intent(appContext, SyncplayServerService::class.java).apply {
                putExtra(SyncplayServerService.EXTRA_PORT, port)
            }
        )
    }

    override fun serverServiceStop() {
        appContext.stopService(Intent(appContext, SyncplayServerService::class.java))
    }

    override fun serverClientsChanged(port: Int, clients: Int) {
        // The same start intent updates the running notification's client count.
        val intent = Intent(appContext, SyncplayServerService::class.java).apply {
            putExtra(SyncplayServerService.EXTRA_PORT, port)
            putExtra(SyncplayServerService.EXTRA_CLIENTS, clients)
        }
        val _ = runCatching { appContext.startForegroundService(intent) }
    }

    /**
     * Adds a dynamic shortcut for this join configuration, and asks the launcher to pin it when
     * the launcher supports that. The intent extras carry the join details.
     */
    override fun HomeViewmodel.onSaveConfigShortcut(joinInfo: JoinConfig) {
        val a = activity ?: return
        val name = joinInfo.user.trim()
        val room = joinInfo.room.trim()
        val ip = joinInfo.ip.trim()
        val shortcutIntent = Intent(a, SyncplayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            action = Intent.ACTION_MAIN
            putExtra("quickLaunch", true)
            putExtra("name", name)
            putExtra("room", room)
            putExtra("serverip", ip)
            putExtra("serverport", joinInfo.port)
            putExtra("serverpw", joinInfo.pw)
            putExtra("operatorpw", joinInfo.operatorPassword)
        }

        // Built from exactly what the extras carry. The launch path builds this id again from the
        // incoming extras and refuses any intent that matches no shortcut this app saved.
        val shortcutId = "$name$room$ip${joinInfo.port}"
        val shortcutInfo = ShortcutInfoCompat.Builder(a, shortcutId)
            .setShortLabel(joinInfo.room)
            // The app module owns the launcher icon, so read it from the manifest, not from this
            // module's resources.
            .setIcon(IconCompat.createWithResource(a, a.applicationInfo.icon))
            .setIntent(shortcutIntent)
            .build()

        ShortcutManagerCompat.addDynamicShortcuts(a, listOf(shortcutInfo))

        if (ShortcutManagerCompat.isRequestPinShortcutSupported(a)) {
            ShortcutManagerCompat.requestPinShortcut(a, shortcutInfo, null)
        }
    }

    /** Removes all dynamic room shortcuts and disables the pinned ones. */
    override fun onEraseConfigShortcuts() {
        val a = activity ?: return
        ShortcutManagerCompat.removeAllDynamicShortcuts(a)
        // Pinned shortcuts live on the launcher and keep the room password. The app can only
        // disable them, and a disabled shortcut can no longer join.
        val pinned = ShortcutManagerCompat.getShortcuts(a, ShortcutManagerCompat.FLAG_MATCH_PINNED)
        if (pinned.isNotEmpty()) {
            ShortcutManagerCompat.disableShortcuts(a, pinned.map { it.id }, null)
        }
    }

    override fun deviceVolumeSteps(): Int =
        if (audioManager.isVolumeFixed) 0 else audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override fun getDeviceVolume(): Int = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

    override fun setDeviceVolume(step: Int) {
        if (!audioManager.isVolumeFixed) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
    }

    override fun getMaxBrightness() = 1f

    /**
     * The screen brightness from 0 to 1: this window's override when it has one, and the system
     * setting otherwise. Automatic mode reports an unreliable raw value, so it returns 0.5.
     */
    override fun getCurrentBrightness(): Float {
        val a = activity ?: return 0.5f
        val brightness = a.window.attributes.screenBrightness
        if (brightness != -1f) return brightness

        val automatic = Settings.System.getInt(
            a.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

        return if (automatic) 0.5f
        else Settings.System.getInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128).toFloat() / 255
    }

    /** Sets this window's brightness, from 0.0 (darkest) to 1.0 (brightest). */
    override fun changeCurrentBrightness(v: Float) {
        val a = activity ?: return
        loggy("Brightness: $v")
        a.window.attributes = a.window.attributes.apply { screenBrightness = v.coerceIn(0f, 1f) }
    }

    /** Updates Picture-in-Picture controls when playback state changes. */
    override fun onPlayback(paused: Boolean) {
        activity?.updatePiPParams()
    }

    // Leaving the app from the room enters picture-in-picture by itself (SyncplayActivity.entersOnLeave).
    override val offersPictureInPictureKey: Boolean get() = false

    override fun onPictureInPicture(enable: Boolean) {
        if (enable) activity?.initiatePIPmode()
    }

    override fun onRoomScreen(shown: Boolean) {
        val a = activity ?: return
        a.roomOnScreen = shown
        a.updatePiPParams()
    }

    override fun performHapticFeedback() = vibrate(HapticKind.Control)

    override fun performEventHaptic() = vibrate(HapticKind.Event)

    /**
     * Vibrates through the vibrator itself. View.performHapticFeedback returns true for a request,
     * also when the device drops the pulse, so it cannot tell whether anything vibrated.
     */
    private fun vibrate(kind: HapticKind) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else appContext.getSystemService(Vibrator::class.java)
        if (vibrator?.hasVibrator() != true) return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        } else VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)
        // An unclassified vibration can be treated as an alert and suppressed during playback.
        val _ = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(kind.vibrationUsage))
            } else {
                vibrator.vibrate(effect, AudioAttributes.Builder()
                    .setUsage(kind.audioUsage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            }
        }.onFailure { loggy("Vibration failed: ${it.message}") }
    }

    override fun copyText(text: String) {
        appContext.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(appName, text))
    }

    /* A television has no review sheet, and the exoOnly app links no store. The sheet waits until
     * the activity is on top, because the notification question can cover it at a start. */
    override val storeReview: (() -> Unit)? by lazy {
        val review = (if (isTelevision()) null else linkedStoreReview()) ?: return@lazy null
        {
            activity?.let { a ->
                a.lifecycleScope.launch {
                    a.withResumed {
                        review.ask(a) {
                            a.lifecycle.currentState == Lifecycle.State.RESUMED && a.globalViewmodel.backstack.lastOrNull() is Screen.Home
                        }
                    }
                }
            }
        }
    }

    override fun shareText(text: String) {
        val a = activity ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        a.startActivity(Intent.createChooser(send, null))
    }

    /**
     * Opens the system file picker, where the user can browse with any installed file manager.
     * It reaches files that FileKit's extension filter hides, such as SMB-backed media for mpv.
     */
    override fun launchSystemFilePicker(onResult: (String?) -> Unit) {
        val a = activity ?: return onResult(null)
        a.pendingSystemFilePickerCallback = onResult
        runCatching {
            a.systemFilePickerLauncher.launch("*/*")
        }.onFailure {
            a.pendingSystemFilePickerCallback = null
            onResult(null)
        }
    }
}

/** How long the picture must stay in place before the window's start follows it. A turn of the device settles well within it. */
private val BOUNDS_SETTLE = 250.milliseconds

/**
 * What a pulse answers. A [Control] pulse is touch feedback and follows the device's touch-feedback
 * setting. An [Event] pulse tells about the room, so it vibrates like a notification.
 */
internal enum class HapticKind(val vibrationUsage: Int, val audioUsage: Int) {
    Control(VibrationAttributes.USAGE_TOUCH, AudioAttributes.USAGE_ASSISTANCE_SONIFICATION),
    Event(VibrationAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION),
}
