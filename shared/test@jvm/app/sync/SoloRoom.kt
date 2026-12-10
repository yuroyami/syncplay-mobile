package app.sync

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.ViewModelStore
import app.Screen
import app.design.DesignHarness
import app.design.RoomRig
import app.room.RoomViewmodel
import app.utils.platformCallback

/** Runs [test] in a room with no server, watching alone on a [ClockPlayer], over [backStack]. */
internal fun withSoloRoom(
    backStack: SnapshotStateList<Screen> = mutableStateListOf(Screen.Home, Screen.Room(null)),
    test: (RoomViewmodel, ClockPlayer) -> Unit,
) {
    DesignHarness.initDatastore()
    val field = Class.forName("app.utils.PlatformUtilsKt").getDeclaredField("platformCallback").apply { isAccessible = true }
    val previous = field.get(null)
    platformCallback = RoomRig.inertPlatform(pictureInPicture = false)
    val store = ViewModelStore()
    val time = VirtualTime()
    try {
        val viewmodel = RoomViewmodel(
            joinConfig = null,
            backStack = backStack,
            engineOverride = ClockEngine,
            workDispatcher = time.dispatcher,
            inboundDispatcher = time.dispatcher,
        )
        store.put("solo", viewmodel)
        waitFor("the engine") { viewmodel.playerManager.isPlayerReady.value }
        test(viewmodel, viewmodel.player as ClockPlayer)
    } finally {
        try {
            store.clear()
            time.settle()
        } finally {
            time.close()
            field.set(null, previous)
        }
    }
}

/** Polls [condition] until it holds, or fails after [timeoutMs] (on the virtual clock when a test runs on one). */
internal fun waitFor(what: String, timeoutMs: Long = 6_000, condition: () -> Boolean) {
    VirtualTime.active?.let { return it.waitUntil(what, timeoutMs, condition = condition) }
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for $what" }
        Thread.sleep(20)
    }
}
