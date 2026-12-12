package app.utils

import kotlinx.browser.window
import org.w3c.dom.events.Event

actual fun watchNetworkReturn(onReturn: () -> Unit): () -> Unit {
    val listener: (Event) -> Unit = { onReturn() }
    window.addEventListener("online", listener)
    return { window.removeEventListener("online", listener) }
}
