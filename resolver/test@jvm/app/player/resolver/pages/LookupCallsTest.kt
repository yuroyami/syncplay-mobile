package app.player.resolver.pages

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A lookup that nobody waits for any more closes its network calls (#320). Nothing here uses the network. */
class LookupCallsTest {

    private fun call(): Call = OkHttpClient().newCall(Request.Builder().url("https://example.com/").build())

    @Test
    fun aCancelledLookupCancelsItsRunningAndItsNextCall() {
        val lookup = LookupCalls()
        val running = call()
        val next = call()
        lookup.onThisThread {
            LookupCalls.tracked(running) { lookup.cancel() }
            LookupCalls.tracked(next) { }
        }
        assertTrue(running.isCanceled())
        assertTrue(next.isCanceled())
    }

    @Test
    fun aFinishedCallAndAnotherLookupAreLeftAlone() {
        val lookup = LookupCalls()
        val finished = call()
        val other = call()
        lookup.onThisThread { LookupCalls.tracked(finished) { } }
        LookupCalls().onThisThread { LookupCalls.tracked(other) { lookup.cancel() } }
        assertFalse(finished.isCanceled())
        assertFalse(other.isCanceled())
    }
}
