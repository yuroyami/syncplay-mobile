package app.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.io.path.createTempFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * The preference store is read once, blocking, behind the splash screen. If an unreadable file
 * threw there, every launch would fail, with nothing on screen to say why and no way out but a
 * reinstall.
 */
class DatastoreRecoveryTest {

    @AfterTest
    fun restore() = resetPreferencesForTesting()

    @Test
    fun `garbage on disk becomes empty preferences, not a crash`() {
        val file = createTempFile(suffix = ".preferences_pb").toFile()
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9))

        resetPreferencesForTesting()
        datastore = createDataStore { file.absolutePath }

        assertEquals(0, datastoreStateFlow.value.asMap().size)
        assertNotNull(preferencesLoadFailure, "the reset has to be reportable, or nobody is told")
    }

    /** A store on a full disk: it reads, and each write fails. */
    private object FullDisk : DataStore<Preferences> {
        val key = stringPreferencesKey("kept")
        override val data = flowOf<Preferences>(preferencesOf(key to "old"))
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            transform(data.first())
            throw IOException("No space left on device")
        }
    }

    @Test
    fun `a write that fails keeps the old value and does not throw`() = runBlocking {
        val store = WriteFailureStore(FullDisk)
        val told = async(start = CoroutineStart.UNDISPATCHED) { preferenceWriteFailures.first() }

        val after = store.edit { it[FullDisk.key] = "new" }

        assertEquals("old", after[FullDisk.key])
        withTimeout(2_000) { told.await() }
    }

    @Test
    fun `an import hears about a write that fails`() = runBlocking<Unit> {
        assertFailsWith<IOException> { WriteFailureStore(FullDisk).editOrThrow { it[FullDisk.key] = "new" } }
    }

    @Test
    fun `a bug in a change still shows itself`() = runBlocking<Unit> {
        assertFailsWith<IllegalStateException> { WriteFailureStore(FullDisk).edit { error("bug") } }
    }
}
