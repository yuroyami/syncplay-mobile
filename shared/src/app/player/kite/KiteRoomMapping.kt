package app.player.kite

import app.player.PlayerImpl.TrackType
import app.player.models.Chapter
import app.player.models.TrackTrait
import io.github.yuroyami.kiteplayer.PlaybackStatus
import io.github.yuroyami.kiteplayer.TrackInfo
import io.github.yuroyami.kiteplayer.Tracks
import io.github.yuroyami.kiteplayer.Chapter as KiteChapter

/** Width over height of the picture that plays, or null without one. */
internal val Tracks.selectedAspect: Float?
    get() = video.firstOrNull { it.id == selectedVideo }?.videoSize
        ?.takeIf { it.width > 0 && it.height > 0 }
        ?.let { it.width.toFloat() / it.height }

/** The tracks as the room lists them. No video track is selected while the picture is hidden. */
internal fun Tracks.toRoomTracks(pictureShown: Boolean): List<KiteTrack> =
    video.filterNot { it.isCoverArt }.mapIndexed { position, info ->
        KiteTrack(
            name = info.title ?: info.codec,
            type = TrackType.VIDEO,
            index = position,
            selected = info.id == selectedVideo && pictureShown,
            trackId = info.id,
            codec = info.codec,
            videoDescription = info.videoSize?.let { "${it.width} × ${it.height}" },
        )
    } + audio.mapIndexed { position, info -> info.toRoomTrack(TrackType.AUDIO, position, info.id == selectedAudio) } +
        subtitles.mapIndexed { position, info -> info.toRoomTrack(TrackType.SUBTITLE, position, info.id == selectedSubtitle) }

private fun TrackInfo.toRoomTrack(type: TrackType, position: Int, selected: Boolean) = KiteTrack(
    name = title?.takeIf { it.isNotBlank() } ?: language ?: codec,
    type = type,
    index = position,
    selected = selected,
    trackId = id,
    language = language,
    // KitePlayer sets both flags on the track itself, so nothing is read from the label.
    trait = when {
        isAccessibility -> TrackTrait.ACCESSIBILITY
        isForced -> TrackTrait.FORCED
        else -> null
    },
    channelCount = channels,
    codec = codec,
)

internal fun List<KiteChapter>.toRoomChapters(): List<Chapter> = mapIndexed { index, chapter ->
    Chapter(index = index, name = chapter.title ?: "Chapter ${index + 1}", timeOffsetMillis = chapter.start.inWholeMilliseconds)
}

/**
 * What one engine status means for the room. [playing] is the play state to mirror, or null to
 * leave it as it is. [ownStop] marks a stop that the engine made by itself, so the room is not
 * told about it: a failure is local, shown to the user and never broadcast as a pause.
 */
internal data class KiteStatusMirror(val playing: Boolean?, val buffering: Boolean, val ownStop: Boolean)

/**
 * Buffering counts as playing: the engine is trying to advance, and KitePlayer never pauses by
 * itself on underrun, so a stall must not look like a pause. Opening is the media's lifecycle,
 * not a playback intent, so the play state stays as it is, as with VLCKit's transitional states.
 */
internal fun mirrorOf(status: PlaybackStatus): KiteStatusMirror = when (status) {
    PlaybackStatus.Playing -> KiteStatusMirror(playing = true, buffering = false, ownStop = false)
    PlaybackStatus.Buffering -> KiteStatusMirror(playing = true, buffering = true, ownStop = false)
    PlaybackStatus.Opening -> KiteStatusMirror(playing = null, buffering = true, ownStop = false)
    PlaybackStatus.Paused, PlaybackStatus.Ended, PlaybackStatus.Idle -> KiteStatusMirror(playing = false, buffering = false, ownStop = false)
    PlaybackStatus.Failed -> KiteStatusMirror(playing = false, buffering = false, ownStop = true)
}
