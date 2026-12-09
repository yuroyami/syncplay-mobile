package app.desktop

import app.utils.loggy
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer

/**
 * Gives the macOS window a taller title bar with the window buttons centered in it, the way a
 * window with a unified toolbar looks. The app draws under the bar (see Main.kt), so the close,
 * minimize and full-screen buttons then line up with the top bar of each screen.
 *
 * Java has no setting for this, so it calls AppKit through JNA: it adds an empty toolbar to the
 * window with the given [title]. AppKit runs it on the main thread. A failure only logs.
 *
 * AppKit keeps a toolbar on screen in fullscreen and lays the content out below it, which shows
 * as an empty bar across the top (#251). So the toolbar hides while the window is fullscreen.
 */
object MacTitleBar {

    /** objc_msgSend with fixed arguments. On Apple silicon a variadic call puts them in the wrong place. */
    private interface ObjC : Library {
        fun objc_getClass(name: String): Pointer?
        fun sel_registerName(name: String): Pointer
        fun objc_msgSend(receiver: Pointer?, selector: Pointer): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer, argument: Pointer?): Pointer?
        fun objc_msgSend(receiver: Pointer?, selector: Pointer, argument: Long): Pointer?
    }

    private interface Dispatch : Library {
        fun dispatch_async_f(queue: Pointer, context: Pointer?, work: Work)
    }

    fun interface Work : Callback {
        fun invoke(context: Pointer?)
    }

    /** NSWindowToolbarStyleUnified: a 52 point bar. */
    private const val UNIFIED = 3L

    /** NSTitlebarSeparatorStyleNone: no line under the bar. */
    private const val NO_SEPARATOR = 1L

    /** NSWindowStyleMaskFullScreen. */
    private const val FULL_SCREEN_MASK = 1L shl 14

    // JNA must keep each callback reachable until AppKit has run it.
    private val pending = mutableSetOf<Work>()

    fun apply(window: java.awt.Window, title: String) {
        onMainThread { objc -> addToolbar(objc, title) }
        // Every way into fullscreen (the green button, a key, the app) resizes the window.
        window.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentResized(e: java.awt.event.ComponentEvent?) {
                onMainThread { objc -> followFullScreen(objc, title) }
            }
        })
    }

    private fun onMainThread(block: (ObjC) -> Unit) {
        runCatching {
            val objc = Native.load("objc", ObjC::class.java)
            val dispatch = Native.load("System", Dispatch::class.java)
            val mainQueue = NativeLibrary.getInstance("System").getGlobalVariableAddress("_dispatch_main_q")
            lateinit var work: Work
            work = Work {
                runCatching { block(objc) }.onFailure { loggy("macOS title bar: ${it.message}") }
                synchronized(pending) { pending.remove(work) }
            }
            synchronized(pending) { pending.add(work) }
            dispatch.dispatch_async_f(mainQueue, null, work)
        }.onFailure { loggy("macOS title bar: ${it.message}") }
    }

    /** Hides the toolbar of each window with [title] while it is fullscreen, and shows it again after. */
    private fun followFullScreen(objc: ObjC, title: String) = forEachWindow(objc, title) { window ->
        val toolbar = objc.objc_msgSend(window, sel(objc, "toolbar")) ?: return@forEachWindow
        val mask = Pointer.nativeValue(objc.objc_msgSend(window, sel(objc, "styleMask")))
        val fullScreen = (mask and FULL_SCREEN_MASK) != 0L
        objc.objc_msgSend(toolbar, sel(objc, "setVisible:"), if (fullScreen) 0L else 1L)
    }

    private fun sel(objc: ObjC, name: String) = objc.sel_registerName(name)

    private fun forEachWindow(objc: ObjC, title: String, action: (Pointer?) -> Unit) {
        val app = objc.objc_msgSend(objc.objc_getClass("NSApplication"), sel(objc, "sharedApplication"))
        val windows = objc.objc_msgSend(app, sel(objc, "windows"))
        val count = Pointer.nativeValue(objc.objc_msgSend(windows, sel(objc, "count")))
        val wanted = string(objc, title)
        for (i in 0 until count) {
            val window = objc.objc_msgSend(windows, sel(objc, "objectAtIndex:"), i)
            val name = objc.objc_msgSend(window, sel(objc, "title"))
            if (Pointer.nativeValue(objc.objc_msgSend(name, sel(objc, "isEqualToString:"), wanted)) and 0xFF == 0L) continue
            action(window)
        }
    }

    private fun string(objc: ObjC, text: String): Pointer? = objc.objc_msgSend(
        objc.objc_getClass("NSString"), sel(objc, "stringWithUTF8String:"),
        com.sun.jna.Memory((text.toByteArray().size + 1).toLong()).apply { setString(0, text, "UTF-8") },
    )

    private fun addToolbar(objc: ObjC, title: String) = forEachWindow(objc, title) { window ->
        if (objc.objc_msgSend(window, sel(objc, "toolbar")) != null) return@forEachWindow
        val toolbar = objc.objc_msgSend(
            objc.objc_msgSend(objc.objc_getClass("NSToolbar"), sel(objc, "alloc")),
            sel(objc, "initWithIdentifier:"), string(objc, "synkplay.titlebar"),
        )
        objc.objc_msgSend(window, sel(objc, "setToolbar:"), toolbar)
        objc.objc_msgSend(window, sel(objc, "setToolbarStyle:"), UNIFIED)
        objc.objc_msgSend(window, sel(objc, "setTitlebarSeparatorStyle:"), NO_SEPARATOR)
    }
}
