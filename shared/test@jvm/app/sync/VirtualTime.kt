package app.sync

import app.utils.SyncClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.concurrent.Volatile

/**
 * A virtual clock for the room tests (#231). The main dispatcher, the room's work, the inbound
 * lines, the server and [SyncClock] all run on one test scheduler, and the test thread drives it.
 * So "wait three seconds" takes no real time, and two runs see the same order of events.
 *
 * A few parts still run on real threads, such as preference reads and writes. Their results come
 * back through the scheduler, so each step also gives real threads a moment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class VirtualTime : AutoCloseable {
    val scheduler = TestCoroutineScheduler()
    val dispatcher = StandardTestDispatcher(scheduler, "virtual-room")
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    init {
        // A test that failed in its constructor never closed its clock.
        active?.close()
        Dispatchers.setMain(dispatcher)
        SyncClock.installForTest { START_MILLIS + scheduler.currentTime }
        active = this
    }

    /** Runs every task that is due now, and lets real threads hand their results back. */
    fun settle() {
        repeat(SETTLE_ROUNDS) {
            scheduler.runCurrent()
            Thread.sleep(0, REAL_PAUSE_NANOS)
        }
        scheduler.runCurrent()
    }

    /** Lets [ms] of virtual time pass, in small steps. */
    fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(STEP_MS, left)
            settle()
            scheduler.advanceTimeBy(step)
            scheduler.runCurrent()
            left -= step
        }
        settle()
    }

    /** Lets virtual time pass until [condition] holds, or fails after [timeoutMs] of virtual time. */
    fun waitUntil(what: String, timeoutMs: Long, describe: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = scheduler.currentTime + timeoutMs
        settle()
        while (!condition()) {
            if (scheduler.currentTime > deadline) error("Timed out waiting until $what. ${describe()}".trimEnd())
            scheduler.advanceTimeBy(STEP_MS)
            settle()
        }
    }

    /** Runs [block] on the virtual dispatcher and drives the clock until it ends. */
    fun <T> drive(timeoutMs: Long = 30_000, block: suspend CoroutineScope.() -> T): T {
        val result = scope.async { block() }
        waitUntil("a driven block ends", timeoutMs) { result.isCompleted }
        return runBlocking { result.await() }
    }

    override fun close() {
        try {
            settle()
            scope.cancel()
        } finally {
            Dispatchers.resetMain()
            SyncClock.reset()
            active = null
        }
    }

    companion object {
        /** The clock of the running test, or null when the test runs in real time. */
        @Volatile
        var active: VirtualTime? = null
            private set

        private const val START_MILLIS = 1_700_000_000_000L
        private const val STEP_MS = 10L
        private const val SETTLE_ROUNDS = 2
        private const val REAL_PAUSE_NANOS = 200_000
    }
}

/** Waits [ms]: on the virtual clock when a test runs on one, else in real time. */
internal fun pause(ms: Long) {
    VirtualTime.active?.pass(ms) ?: Thread.sleep(ms)
}

/** Runs [block] to its end: on the virtual clock when a test runs on one, else with runBlocking. */
internal fun <T> drive(block: suspend CoroutineScope.() -> T): T {
    val time = VirtualTime.active ?: return runBlocking { block() }
    return time.drive(block = block)
}

/**
 * Runs [block] as the main thread would. On the virtual clock the test thread is the main thread,
 * so the block runs here and then everything it started runs too.
 */
internal fun runOnMain(block: () -> Unit) {
    val time = VirtualTime.active
    if (time == null) {
        runBlocking(Dispatchers.Main) { block() }
    } else {
        block()
        time.settle()
    }
}
