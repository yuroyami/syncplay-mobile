package app.voice.protocol

import app.voice.crypto.platformVoiceCrypto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Pins the bytes of the worked examples. A change here changes the protocol document too. */
class WorkedExamplesTest {

    private val crypto = assertNotNull(platformVoiceCrypto())

    private fun check(expected: List<Pair<String, String>>, actual: List<Pair<String, String>>) {
        if (expected.isEmpty()) {
            actual.forEach { println("STEP ${it.first} = ${it.second}") }
        }
        assertEquals(expected, actual)
    }

    @Test
    fun twoUsersGiveTheDocumentedBytes() = check(WorkedExampleBytes.TWO_USERS, WorkedExamples.twoUsers(crypto))

    @Test
    fun aGroupJoinGivesTheDocumentedBytes() = check(WorkedExampleBytes.GROUP_JOIN, WorkedExamples.groupJoin(crypto))
}
