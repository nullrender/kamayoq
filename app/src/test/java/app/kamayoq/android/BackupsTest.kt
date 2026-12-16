package app.kamayoq.android

import androidx.test.core.app.ApplicationProvider
import app.kamayoq.data.BackupResult
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupsTest {

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    @Test
    fun `dado um backup em andamento, quando pedem outro, então o segundo não começa`() {
        val backups = Backups(CoroutineScope(Dispatchers.Unconfined))
        val first = CompletableDeferred<Pair<String?, BackupResult>>()
        var started = 0
        val write: suspend () -> Pair<String?, BackupResult> = {
            started++
            first.await()
        }

        backups.start(write)
        backups.start(write)
        first.complete("Kamayoq" to BackupResult.Written("kamayoq_2026-10-29_18-40.json"))

        assertEquals(1, started)
        assertFalse(backups.running)
        assertEquals(BackupResult.Written("kamayoq_2026-10-29_18-40.json"), backups.result)
    }

    @Test
    fun `dado um backup gravado com sucesso, então o app guarda a hora do último backup e a lembra ao recriar`() {
        val at = Instant.parse("2026-12-16T14:30:00Z")
        val backups = Backups(CoroutineScope(Dispatchers.Unconfined), app, now = { at })

        backups.start { "Kamayoq" to BackupResult.Written("kamayoq_2026-12-16_11-30.json") }

        assertEquals(at, backups.lastWrittenAt)
        val recreated = Backups(CoroutineScope(Dispatchers.Unconfined), app)
        assertEquals(at, recreated.lastWrittenAt)
    }

    @Test
    fun `dado um backup que falha ou não confere, então a hora do último backup não muda`() {
        val firstAt = Instant.parse("2026-12-16T14:30:00Z")
        var now = firstAt
        val backups = Backups(CoroutineScope(Dispatchers.Unconfined), app, now = { now })

        backups.start { "Kamayoq" to BackupResult.Mismatch }
        assertNull(backups.lastWrittenAt)

        backups.start { "Kamayoq" to BackupResult.Written("kamayoq_2026-12-16_11-30.json") }
        assertEquals(firstAt, backups.lastWrittenAt)

        now = Instant.parse("2026-12-16T18:00:00Z")
        backups.start { "Kamayoq" to BackupResult.WriteFailed(IOException("No space")) }
        assertEquals(firstAt, backups.lastWrittenAt)

        backups.start { "Kamayoq" to BackupResult.Mismatch }
        assertEquals(firstAt, backups.lastWrittenAt)
    }
}
