package app.kamayoq.data.kavita

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.kamayoq.core.backup.BackupFormat
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.data.BackupRestore
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.RestoreOpening
import app.kamayoq.data.RestoreResult
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DisconnectedKavitaWorksTest {

    private val drivers = mutableListOf<JdbcSqliteDriver>()
    private val at = Instant.parse("2026-12-16T12:00:00Z")

    private fun open(): LibraryStore {
        val properties = Properties().apply { put("foreign_keys", "true") }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, properties, LibraryStore.schema)
        drivers += driver
        return LibraryStore(driver)
    }

    private fun work(seriesId: String, title: String, libraryId: Int, chapterId: String) = ImportedWork(
        path = seriesId,
        title = title,
        type = WorkType.COMICS,
        subtype = null,
        libraryId = libraryId,
        chapters = listOf(ImportedChapter(chapterId, "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 7)),
    )

    @AfterTest
    fun closeAll() {
        drivers.forEach { it.close() }
        drivers.clear()
    }

    @Test
    fun `dado o Kavita desconectado mantendo as obras, então a contagem de obras mantidas conta só as obras presentes do Kavita`() {
        val store = open()
        val localPath = "Comics/Sakamoto Days/Cap. 001.cbz"
        store.importLocal("content://tree/Kamayoq", FolderConvention.read(listOf(localPath)), mapOf(localPath to FileStamp(1_000, 5)))
        store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(store.kavitaServer()).id
        store.markLibraries(server, listOf(2, 3))
        store.importKavita(
            server,
            listOf(
                work("12", "Kaiju No. 8", libraryId = 2, chapterId = "91"),
                work("13", "Solo Leveling", libraryId = 2, chapterId = "92"),
                work("14", "Berserk", libraryId = 3, chapterId = "93"),
            ),
        )
        // Unmarking library 3 hides Berserk (present = 0); it must not count as a kept work shown in the Library.
        store.markLibraries(server, listOf(2))
        assertEquals(0, store.disconnectedKavitaWorkCount())

        store.disconnectKavita(deleteWorks = false)

        assertEquals(2, store.disconnectedKavitaWorkCount())
    }

    @Test
    fun `dado o Kavita desconectado apagando as obras, então a contagem de obras mantidas é zero`() {
        val store = open()
        store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(store.kavitaServer()).id
        store.markLibraries(server, listOf(2))
        store.importKavita(server, listOf(work("12", "Kaiju No. 8", libraryId = 2, chapterId = "91")))

        store.disconnectKavita(deleteWorks = true)

        assertEquals(0, store.disconnectedKavitaWorkCount())
    }

    @Test
    fun `dado obras mantidas de um Kavita desconectado, quando reconecto e adoto as obras, então a contagem volta a zero`() {
        val store = open()
        val works = listOf(
            work("12", "Kaiju No. 8", libraryId = 2, chapterId = "91"),
            work("13", "Solo Leveling", libraryId = 2, chapterId = "92"),
        )
        store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(store.kavitaServer()).id
        store.markLibraries(server, listOf(2))
        store.importKavita(server, works)
        store.disconnectKavita(deleteWorks = false)
        assertEquals(2, store.disconnectedKavitaWorkCount())

        store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val reconnected = checkNotNull(store.kavitaServer()).id
        store.markLibraries(reconnected, listOf(2))
        store.importKavita(reconnected, works)

        assertEquals(0, store.disconnectedKavitaWorkCount())
    }

    @Test
    fun `dado um backup com obras mantidas de um Kavita desconectado restaurado num app vazio, então a contagem reflete essas obras`() {
        val original = open()
        original.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(original.kavitaServer()).id
        original.markLibraries(server, listOf(2))
        original.importKavita(
            server,
            listOf(
                work("12", "Kaiju No. 8", libraryId = 2, chapterId = "91"),
                work("13", "Solo Leveling", libraryId = 2, chapterId = "92"),
            ),
        )
        original.disconnectKavita(deleteWorks = false)
        val exported = BackupFormat.write(original.backup("r800", at))

        val restored = open()
        val ready = assertIs<RestoreOpening.Ready>(
            BackupRestore(restored).open { ByteArrayInputStream(exported.toByteArray(Charsets.UTF_8)) },
        )
        assertEquals(RestoreResult.Restored(kavitaAddress = null), BackupRestore(restored).apply(ready.backup))

        assertEquals(2, restored.disconnectedKavitaWorkCount())
    }
}
