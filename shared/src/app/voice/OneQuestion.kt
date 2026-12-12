package app.voice

import kotlinx.coroutines.CompletableDeferred

/**
 * One system question at a time, such as the microphone permission. A second ask while a question
 * is open waits for the same answer, so no answer is lost and no caller waits forever.
 */
class OneQuestion {
    private var open: CompletableDeferred<Unit>? = null

    /**
     * Returns the answer to wait for. [show] puts a new question on screen and returns false when it
     * could not. Call it on the main thread.
     */
    fun ask(show: () -> Boolean): CompletableDeferred<Unit> {
        open?.takeIf { !it.isCompleted }?.let { return it }
        val fresh = CompletableDeferred<Unit>()
        open = fresh
        if (!show()) answer()
        return fresh
    }

    /** True while a question waits for its answer. */
    val isOpen: Boolean get() = open?.isCompleted == false

    /** The question got its answer. Call it on the main thread. */
    fun answer() {
        open?.complete(Unit)
        open = null
    }
}
