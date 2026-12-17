package app.kamayoq.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import java.time.Instant
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Regression: a same-chapter conflict settled for this device must not turn into an open
// cross-chapter conflict when the person later reads another chapter of the same work.
class ResolvedConflictRegressionStoreTest {

    private val driver = JdbcSqliteDriver(
        JdbcSqliteDriver.IN_MEMORY,
        Properties().apply { put("foreign_keys", "true") },
        LibraryStore.schema,
    )
    private val store = LibraryStore(driver)

    @AfterTest
    fun close() = driver.close()

    private val zeroMark = Instant.parse("2026-10-01T10:00:00Z")
    private val arrivedAt = Instant.parse("2026-10-08T12:00:00Z")
    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localAt = Instant.parse("2026-10-10T23:14:00Z")
    private val laterAt = Instant.parse("2026-10-11T10:00:00Z")

    private fun importWorkWithArrivedChapters(): Triple<String, String, String> {
        store.linkKavita("https://a.example", "0.9.1.4", accountId = 1)
        val server = checkNotNull(store.kavitaServer()).id
        val cap0 = ImportedChapter("90", "Cap. 0", UnitKind.CHAPTER, 0.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 0.cbz", 7)
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 2.cbz", 7)
        store.importKavita(
            server,
            listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(cap0))),
            at = zeroMark,
        )
        val workId = store.works().single { it.title == "Obra dividida" }.id
        store.setReadingState(workId, ReadingState.READING)
        store.importKavita(
            server,
            listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(cap0, cap1, cap2))),
            at = arrivedAt,
        )
        val (_, ch1, ch2) = store.chapters(workId)
        return Triple(workId, ch1.id, ch2.id)
    }

    @Test
    fun `dado um conflito no mesmo capítulo resolvido Neste aparelho, quando a pessoa depois lê outro capítulo, então o Início não marca conflito entre capítulos nem disputa em Chegou e a posição do Kavita continua guardada`() {
        val (workId, ch1Id, ch2Id) = importWorkWithArrivedChapters()
        store.saveProgress(ch1Id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        store.resolveConflict(
            chapterId = ch1Id,
            remotePage = 12,
            pageCount = 40,
            serverAt = "2026-10-08T15:00:00",
            at = remoteAt,
            side = ConflictSide.HERE,
        )

        store.saveProgress(ch2Id, ChapterProgress(null, StripPosition(5, 30, laterAt, "phone-a"), 0))

        val home = store.home()
        val item = home.continueReading.single()
        assertEquals(ch2Id, item.target.id)
        assertFalse(item.crossing)

        val arrived = home.arrived.single()
        assertEquals(emptySet<String>(), arrived.disputedChapters)

        assertEquals(ch2Id, store.resumeChapter(workId)?.id)
        assertTrue(
            store.alternatives(workId).any {
                it.chapterId == ch1Id && it.page == 12 && it.total == 40 && it.device == KavitaProgress.DEVICE
            },
        )
    }

    @Test
    fun `dado um conflito no mesmo capítulo mantido localmente via keepLocal, quando a pessoa depois lê outro capítulo, então o Início não trata a posição recusada como conflito aberto entre capítulos`() {
        val (workId, ch1Id, ch2Id) = importWorkWithArrivedChapters()
        store.saveProgress(ch1Id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        store.keepLocal(
            chapterId = ch1Id,
            page = 12,
            pageCount = 40,
            serverAt = "2026-10-08T15:00:00",
            at = remoteAt,
        )

        store.saveProgress(ch2Id, ChapterProgress(null, StripPosition(5, 30, laterAt, "phone-a"), 0))

        val home = store.home()
        val item = home.continueReading.single()
        assertEquals(ch2Id, item.target.id)
        assertFalse(item.crossing)
        assertEquals(emptySet<String>(), home.arrived.single().disputedChapters)
        assertTrue(
            store.alternatives(workId).any {
                it.chapterId == ch1Id && it.page == 12 && it.total == 40 && it.device == KavitaProgress.DEVICE
            },
        )
    }
}
