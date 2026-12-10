package app.player

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import app.i18n.Localization
import app.utils.appResource
import app.utils.loggy
import app.voice.protocol.VoiceMode
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The room service: it keeps the room alive while it leaves the screen (issue #125), and it puts
 * the room on the lock screen.
 *
 * The room stays live away from the screen while its movie sound plays there or while voice chat
 * is on. The service is then a foreground service with one notification: the room, a voice key
 * (Listen or Talk) and Leave. Without sound and voice, the service leaves the foreground, and the
 * room holds as before.
 *
 * The service posts the notification itself. Media3 would restart the foreground with the media
 * playback type on each update, and that drops the microphone type that voice needs away from
 * the screen. The session still offers no controls (see [RoomMediaSessionPlayer]), so a headset
 * button reaches this app and changes nothing.
 *
 * The room creates the session and hands it over through [RoomMediaSessionHolder], because the
 * player behind the session is whichever engine the room built.
 */
@UnstableApi
class SyncplayMediaSessionService : MediaSessionService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    /** The foreground service types this service holds now, or 0 outside the foreground. */
    private var heldTypes = 0

    private var labels: Labels? = null

    private data class Labels(val listen: String, val talk: String, val leave: String)

    override fun onCreate() {
        super.onCreate()
        RoomMediaSessionHolder.service = this
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(appResource("string", "default_notification_channel_name")),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        scope.launch {
            val strings = Localization.strings
            labels = Labels(strings.voiceModeHear, strings.voiceModeSpeak, strings.roomOverflowLeaveRoom)
            refresh()
        }
    }

    /** Media3 asks for a notification on each change of the session. The service draws its own. */
    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void?> {
        refresh()
        return Futures.immediateFuture(null)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LISTEN -> RoomMediaSessionHolder.voiceAction?.invoke(VoiceMode.Hear)
            ACTION_TALK -> RoomMediaSessionHolder.voiceAction?.invoke(VoiceMode.Speak)
            ACTION_LEAVE -> RoomMediaSessionHolder.leave?.invoke()
            else -> {
                // Joining starts this service directly, without a MediaController binding. That
                // path never calls onGetSession, so register the room before Media3 watches it.
                val session = RoomMediaSessionHolder.session
                sessions.filter { it !== session }.forEach(::removeSession)
                if (session != null) addSession(session)
                // Keep Media3's media-button handling.
                super.onStartCommand(intent, flags, startId)
                if (session == null) stopSelf(startId)
                refresh()
            }
        }
        // The room and its player cannot be restored after process death.
        return START_NOT_STICKY
    }

    /**
     * Enters, updates or leaves the foreground, from the room's state in [RoomMediaSessionHolder].
     * A type is only ever added while the service runs, never taken away, except when voice turns
     * off. Android refuses to add the microphone type away from the screen, and the room adds it
     * only while the user is on screen and chooses Talk.
     */
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(::refresh)
            return
        }
        val session = RoomMediaSessionHolder.session
        if (session == null || !RoomMediaSessionHolder.keepForeground) {
            if (heldTypes != 0) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                heldTypes = 0
            }
            return
        }
        val voice = RoomMediaSessionHolder.voiceMode
        val wanted = foregroundTypes(voice)
        val types = if (voice == VoiceMode.Off) wanted else wanted or heldTypes
        val notification = build(session, voice, types)
        if (types == heldTypes) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
            return
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
            heldTypes = types
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException away from the screen, or SecurityException
            // when a type is not allowed now. A room that is not in the foreground cannot stay live.
            loggy("Room service: foreground refused: ${e::class.simpleName}")
            if (heldTypes == 0) RoomMediaSessionHolder.onForegroundRefused?.invoke()
            else getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    /** Media playback for the sound and the voices, and the microphone while the user may talk. */
    private fun foregroundTypes(voice: VoiceMode): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val microphone = voice == VoiceMode.Speak &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (microphone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return types
    }

    private fun build(session: MediaSession, voice: VoiceMode, types: Int): Notification {
        val metadata = session.player.mediaMetadata
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(appResource("drawable", "media3_notification_small_icon"))
            .setContentTitle(metadata.title)
            .setContentText(metadata.artist)
            .setContentIntent(session.sessionActivity)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val names = labels
        var actions = 0
        if (names != null) {
            // Talk shows only when the service already holds the microphone, so a tap away from
            // the screen can open it.
            val canTalk = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                types and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE != 0
            when {
                voice == VoiceMode.Speak -> builder.addAction(0, names.listen, action(ACTION_LISTEN)).also { actions++ }
                voice == VoiceMode.Hear && canTalk -> builder.addAction(0, names.talk, action(ACTION_TALK)).also { actions++ }
                else -> {}
            }
            builder.addAction(0, names.leave, action(ACTION_LEAVE))
            actions++
        }
        val style = MediaStyleNotificationHelper.MediaStyle(session)
        if (actions > 0) style.setShowActionsInCompactView(*IntArray(actions) { it })
        return builder.setStyle(style).build()
    }

    private fun action(name: String): PendingIntent = PendingIntent.getService(
        this, name.hashCode(), Intent(this, SyncplayMediaSessionService::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        RoomMediaSessionHolder.session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // After a swipe from recents, stop when there is no room, or when the room has neither
        // sound nor voice, so no notification stays behind without a live room.
        val session = RoomMediaSessionHolder.session
        if (session == null || (!session.player.playWhenReady && RoomMediaSessionHolder.voiceMode == VoiceMode.Off)) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // Detach this service's controllers; the room still owns the session and the engine.
        scope.cancel()
        main.removeCallbacksAndMessages(null)
        if (RoomMediaSessionHolder.service === this) RoomMediaSessionHolder.service = null
        sessions.forEach(::removeSession)
        loggy("Media session service destroyed")
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "synkplay_room"
        const val NOTIFICATION_ID = 3
        const val ACTION_LISTEN = "app.player.action.LISTEN"
        const val ACTION_TALK = "app.player.action.TALK"
        const val ACTION_LEAVE = "app.player.action.LEAVE"
    }
}

/**
 * Where the room leaves its session for the service to pick up.
 *
 * A process-wide holder, not a binder: the service and the room live in the same process, and a
 * binder is a lot of extra code for one reference. The room clears it on teardown, so a stale
 * notification can never drive a dead room.
 */
@UnstableApi
object RoomMediaSessionHolder {
    @Volatile
    var session: MediaSession? = null
        private set

    /** The running service, so the room can ask it to show the notification again. */
    @Volatile
    var service: SyncplayMediaSessionService? = null

    /** True while the room could play away (on screen and ready), plays away, or has voice on. */
    @Volatile
    var keepForeground: Boolean = false
        private set

    /** The voice mode of the room. */
    @Volatile
    var voiceMode: VoiceMode = VoiceMode.Off
        private set

    @Volatile private var readyOnScreen = false
    @Volatile private var listeningAway = false

    /** Called when Android refuses to start the service in the foreground. */
    @Volatile
    var onForegroundRefused: (() -> Unit)? = null

    /** Changes the voice mode of the room, from the notification. */
    @Volatile
    var voiceAction: ((VoiceMode) -> Unit)? = null

    /** Leaves the room, from the notification. */
    @Volatile
    var leave: (() -> Unit)? = null

    /** The room on screen could keep its sound ([ready]), or no longer can. */
    fun setReadyOnScreen(ready: Boolean) {
        readyOnScreen = ready
        updateForeground()
    }

    /** The room plays its sound away from the screen ([active]), or that ended. */
    fun setListeningAway(active: Boolean) {
        listeningAway = active
        updateForeground()
    }

    /** Voice chat of the room changed to [mode]. */
    fun setVoice(mode: VoiceMode) {
        voiceMode = mode
        updateForeground(force = true)
    }

    private fun updateForeground(force: Boolean = false) {
        val keep = readyOnScreen || listeningAway || voiceMode != VoiceMode.Off
        if (keep == keepForeground && !force) return
        keepForeground = keep
        service?.refresh()
    }

    /** True when the held session belongs to [room]. */
    fun isFor(room: app.room.RoomViewmodel): Boolean =
        (session?.player as? RoomMediaSessionPlayer)?.isFor(room) == true

    fun install(session: MediaSession) {
        releaseSession()
        this.session = session
    }

    /** Ends the room: the session, the flags and the voice state. */
    fun clear() {
        voiceMode = VoiceMode.Off
        releaseSession()
    }

    /** Releases the session and its flags. The voice state stays. */
    fun releaseSession() {
        readyOnScreen = false
        listeningAway = false
        keepForeground = voiceMode != VoiceMode.Off
        onForegroundRefused = null
        voiceAction = null
        leave = null
        val current = session ?: return
        (current.player as? RoomMediaSessionPlayer)?.stopWatching()
        current.release()
        session = null
    }
}
