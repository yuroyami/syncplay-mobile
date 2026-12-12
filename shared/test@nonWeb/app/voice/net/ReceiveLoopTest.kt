package app.voice.net

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ReceiveLoopTest {

    @Test
    fun aFailedReceiveOnAnOpenSocketDoesNotEndTheLoop() = runTest {
        val steps = ArrayDeque(listOf<() -> Int>({ error("A passing network error") }, { 1 }, { error("A bad datagram") }, { 2 }))
        var closed = false
        val delivered = mutableListOf<Int>()
        receiveUntilClosed(
            receive = {
                val next = steps.removeFirstOrNull() ?: run {
                    closed = true
                    error("The socket closed")
                }
                next()
            },
            isClosed = { closed },
            deliver = { delivered += it },
        )
        assertEquals(listOf(1, 2), delivered)
    }
}
