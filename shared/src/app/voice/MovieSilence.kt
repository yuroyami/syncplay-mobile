package app.voice

import app.player.PlayerImpl
import app.player.VolumeLadder
import kotlin.concurrent.Volatile

/** The movie engine's own output in percent. The device volume is never part of it. */
interface EngineGain {
    fun get(): Int
    fun set(percent: Int)
}

/**
 * Silences the movie engine while the user talks on the loudspeaker. One instance exists per room.
 *
 * Volume changes during the silence are kept and applied at [end], so the movie never comes back
 * early. Call it on the main thread, like the engine volume setters.
 */
class MovieSilence(private val gain: () -> EngineGain?) {

    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    private var remembered = 0

    @Volatile
    private var keepPercent = 0

    /** Remembers the engine output, then lowers it to [keepPercent] of itself. */
    fun begin(keepPercent: Int = 0) {
        if (active) return
        val engine = gain() ?: return
        this.keepPercent = keepPercent.coerceIn(0, VolumeLadder.BASE_MAX)
        remembered = engine.get()
        active = true
        engine.set(kept(remembered))
    }

    fun end() {
        if (!active) return
        active = false
        gain()?.set(remembered)
    }

    /** A volume change: kept for [end] while active, applied at once otherwise. */
    fun engineWrite(percent: Int) {
        if (!active) {
            gain()?.set(percent)
            return
        }
        remembered = percent
        if (keepPercent > 0) gain()?.set(kept(percent))
    }

    /** The engine output that the volume control shows: the remembered one while active. */
    fun engineRead(): Int = if (active) remembered else gain()?.get() ?: 0

    private fun kept(percent: Int) = percent * keepPercent / VolumeLadder.BASE_MAX
}

/**
 * The engine output from 0 to [gainMax]: the engine volume up to 100, then the gain. VLCKit and mpv
 * keep both in one value, so the silence must save and restore the gain as well.
 */
class EngineOutput(
    private val gainMax: Int,
    private val readVolume: () -> Int,
    private val writeVolume: (Int) -> Unit,
    private val readGain: () -> Int,
    private val writeGain: (Int) -> Unit,
) : EngineGain {

    private val hasGain get() = gainMax > VolumeLadder.BASE_MAX

    override fun get(): Int {
        val gain = if (hasGain) readGain() else VolumeLadder.BASE_MAX
        return if (gain > VolumeLadder.BASE_MAX) gain else readVolume()
    }

    override fun set(percent: Int) {
        if (percent > VolumeLadder.BASE_MAX && hasGain) {
            writeVolume(VolumeLadder.BASE_MAX)
            writeGain(percent.coerceAtMost(gainMax))
            return
        }
        if (hasGain) writeGain(VolumeLadder.BASE_MAX)
        writeVolume(percent.coerceIn(0, VolumeLadder.BASE_MAX))
    }
}

fun PlayerImpl.engineOutput(): EngineGain =
    EngineOutput(gainMax, ::getEngineVolume, ::setEngineVolume, ::getGain, ::setGain)
