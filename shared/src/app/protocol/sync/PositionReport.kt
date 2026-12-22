package app.protocol.sync

import kotlin.math.abs
import kotlin.time.Instant

/**
 * What position to put on the wire, as a function.
 *
 * This is the other half of [decideSync]: the outbound side. Both are plain functions so that
 * tests can reach them without a whole room, and in both a wrong answer breaks everyone else's
 * playback, not just our own.
 *
 * The masking rule exists because a freshly loaded file reads near zero for a second or two. The
 * official server adopts its slowest watcher, so advertising that zero drags the whole room back
 * to the start of the file. While a load is settling, the report advertises the room's own
 * position instead. It stops the moment the engine catches up, proves it never can, or the
 * deadline passes, so a real standing desync stays visible.
 */

/** Everything the outbound position depends on. */
data class PositionInputs(
    val now: Instant,
    /** The last room position we were told, in milliseconds. */
    val globalPositionMs: Double,
    /** When we were told it. Null means never, so there is nothing to extrapolate from. */
    val globalPositionSetAt: Instant?,
    val globalPaused: Boolean,
    val hasMedia: Boolean,
    /** True while this device holds its playback (paused on purpose). The name stays for the recorded sessions. */
    val isInBackground: Boolean,
    /** The engine's estimated position, in milliseconds. */
    val localPositionMs: Double,
    /** The file's duration in milliseconds, or 0 when unknown. */
    val durationMs: Double,
    /** Non-null while a fresh load is still settling; the instant masking gives up. */
    val awaitingRoomResyncDeadline: Instant?,
    /**
     * How far our copy runs ahead of the room's, in seconds. Subtracted from what we advertise,
     * so a room full of people with different rips still agrees on one position.
     */
    val userOffsetSeconds: Double = 0.0,
    /** Accepted seek whose player command is still queued on Main. */
    val pendingSeekPositionMs: Long? = null,
    /** True while the room is not on screen. Such a device follows the room and never moves it. */
    val isAway: Boolean = false,
    /** False while the file still opens, and after it failed to open. */
    val fileOpen: Boolean = true,
)

/** The position to send, and whether masking should stay armed. */
data class PositionReport(val positionSeconds: Double, val keepMasking: Boolean)

/** How close the engine must get to the room before we stop masking, in seconds. */
const val SEEK_THRESHOLD_SECONDS = 1.0

/** The room's position now, carried forward by wall clock while it plays. */
fun extrapolatedGlobalPositionMs(inputs: PositionInputs): Double {
    val anchor = inputs.globalPositionSetAt ?: return inputs.globalPositionMs
    if (inputs.globalPaused) return inputs.globalPositionMs
    return inputs.globalPositionMs + (inputs.now - anchor).inWholeMilliseconds.toDouble()
}

/** Decides what to advertise. */
fun reportablePosition(inputs: PositionInputs): PositionReport {
    val globalMs = extrapolatedGlobalPositionMs(inputs)

    // No file: nothing local to report. The reference server already sorts file-less watchers
    // last, but this keeps us from ever announcing a bare zero.
    if (!inputs.hasMedia) return PositionReport(globalMs / 1000.0, keepMasking = true)

    // Not open yet, or never opened: the position still belongs to the last file, or it is a bare
    // zero. A match with the room proves nothing before the file is open (#273, #275).
    if (!inputs.fileOpen) return PositionReport(globalMs / 1000.0, keepMasking = true)

    // Paused in the background: the room must not adopt a frozen watcher as its slowest.
    if (inputs.isInBackground) return PositionReport(globalMs / 1000.0, keepMasking = true)

    // Away from the screen: a stall in a pocket must never pull the room back, so report the room.
    if (inputs.isAway) return PositionReport(globalMs / 1000.0, keepMasking = true)

    // The seek ACK can run before Main updates the position cache. Never acknowledge the old
    // timeline.
    inputs.pendingSeekPositionMs?.let { target ->
        return PositionReport(localToRoomSeconds(target, inputs.userOffsetSeconds), keepMasking = true)
    }

    // What the room should hear: our position, less the offset that is ours alone.
    val localAsRoomSeesIt = localToRoomSeconds(inputs.localPositionMs.toLong(), inputs.userOffsetSeconds)

    val deadline = inputs.awaitingRoomResyncDeadline
        ?: return PositionReport(localAsRoomSeesIt, keepMasking = false)

    val thresholdMs = SEEK_THRESHOLD_SECONDS * 1000.0
    val converged = abs(localAsRoomSeesIt * 1000.0 - globalMs) <= thresholdMs
    /* Where in our own copy the room is asking us to be. Comparing the room's position against
     * our duration directly would skip the offset, and an offset viewer would give up, or keep
     * trying, based on a number from someone else's copy. */
    val localTargetMs = roomToLocalMs(globalMs, inputs.userOffsetSeconds)
    val cannotCatchUp = localTargetMs < 0.0 ||
        (inputs.durationMs > 0.0 && localTargetMs >= inputs.durationMs - thresholdMs)
    val timedOut = inputs.now >= deadline

    return if (converged || cannotCatchUp || timedOut) {
        PositionReport(localAsRoomSeesIt, keepMasking = false)
    } else {
        PositionReport(globalMs / 1000.0, keepMasking = true)
    }
}
