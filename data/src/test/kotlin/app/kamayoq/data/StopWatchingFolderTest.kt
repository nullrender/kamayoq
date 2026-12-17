package app.kamayoq.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadMark
import app.kamayoq.core.progress.ReadMarkSource
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.TextPosition
import java.time.Instant
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StopWatchingFolderTest {

    private val source = "content://com.android.externalstorage.documents/tree/primary%3AKamayoq"
    private val at = Instant.parse("2026-12-16T12:00:00Z")
    private val later = Instant.parse("2026-12-16T14:00:00Z")
    private val read = ChapterProgress(
        readMark = ReadMark(at, ReadMarkSource.READ_TO_END),
        position = StripPosition(40, 40, at, "phone-a"),
        completeReads = 1,
    )
    private val halfway = ChapterProgress(
        readMark = null,
        position = StripPosition(12, 40, at, "phone-a"),
        completeReads = 0,
    )
    private val bookPlace = ChapterProgress(
        readMark = null,
        position = TextPosition(
            section = 1,
            sections = 3,
            cfi = "epubcfi(/6/4!/4/2/1:0)",
            fraction = checkNotNull(BasisPoints.fromFraction(0.4)),
            at = at,
            device = "phone-a",
        ),
        completeReads = 0,
    )
    private val drivers = mutableListOf<JdbcSqliteDriver>()

    private fun open(): LibraryStore {
        val properties = Properties().apply { put("foreign_keys", "true") }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, properties, LibraryStore.schema)
        drivers += driver
        return LibraryStore(driver)
    }

    @AfterTest
    fun cleanUp() {
        drivers.forEach { it.close() }
        drivers.clear()
    }

    private fun LibraryStore.importFolder(
        vararg paths: String,
        from: String = source,
        at: Instant = this@StopWatchingFolderTest.at,
    ) {
        importLocal(from, FolderConvention.read(paths.toList()), paths.associateWith { STAMP }, at = at)
    }

    private fun LibraryStore.importKavitaWork(title: String = "Kaiju No. 8"): Pair<StoredWork, StoredChapter> {
        linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(kavitaServer()).id
        markLibraries(server, listOf(2))
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        importKavita(server, listOf(ImportedWork("12", title, WorkType.COMICS, null, 2, listOf(chapter))), at = at)
        val work = works().single { it.title == title }
        val storedChapter = chapters(work.id).single()
        return work to storedChapter
    }

    @Test
    fun `dado obras locais e do Kavita, quando deixo de acompanhar mantendo, então as locais somem da Biblioteca e do Início, o progresso fica e o Kavita continua intacto`() {
        val store = open()
        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
        )
        val sakamoto = store.works().single { it.title == "Sakamoto Days" }
        val gantz = store.works().single { it.title == "Gantz" }
        val (cap1, cap2) = store.chapters(sakamoto.id)
        store.saveProgress(cap1.id, read)
        store.saveProgress(cap2.id, halfway)
        store.setReadingState(sakamoto.id, ReadingState.READING)
        store.setReadingState(gantz.id, ReadingState.ON_HOLD)
        // A second reading adds a new chapter and a new work so Home has local entries in Arrived and Added too.
        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Sakamoto Days/Cap. 003.cbz",
            "Comics/Gantz/Cap. 099.cbz",
            "Books/Dom Casmurro.epub",
            at = later,
        )
        val (kaiju, kaijuCap) = store.importKavitaWork()
        store.saveProgress(kaijuCap.id, halfway)
        store.setReadingState(kaiju.id, ReadingState.READING)

        val homeBefore = store.home()
        assertTrue(homeBefore.continueReading.any { it.work.id == sakamoto.id })
        assertTrue(homeBefore.continueReading.any { it.work.id == kaiju.id })
        assertTrue(homeBefore.arrived.any { it.work.id == sakamoto.id })
        assertTrue(homeBefore.added.any { it.work.title == "Dom Casmurro" })

        store.stopWatchingFolder(deleteProgress = false)

        assertEquals(listOf("Kaiju No. 8"), store.works().map { it.title })
        val homeAfter = store.home()
        assertEquals(listOf("Kaiju No. 8"), homeAfter.continueReading.map { it.work.title })
        assertEquals(emptyList(), homeAfter.arrived)
        assertEquals(emptyList(), homeAfter.added)

        assertEquals(read, store.progress(cap1.id))
        assertEquals(halfway, store.progress(cap2.id))
        assertEquals(cap2.copy(present = false), store.resumeChapter(sakamoto.id))
        assertEquals(ReadingState.READING, store.readingState(sakamoto.id).state)
        assertEquals(ReadingState.ON_HOLD, store.readingState(gantz.id).state)
        val backedSakamoto = store.backup("r950", later).works.single { it.id == sakamoto.id }
        assertFalse(backedSakamoto.present)
        assertEquals(read, backedSakamoto.chapters.single { it.id == cap1.id }.progress)

        assertNotNull(store.kavitaServer())
        assertEquals(listOf(kaijuCap.id), store.chapters(kaiju.id).map { it.id })
        assertEquals(halfway, store.progress(kaijuCap.id))
        assertEquals(ReadingState.READING, store.readingState(kaiju.id).state)
    }

    @Test
    fun `dado a pasta deixada de acompanhar mantendo, quando escolho a mesma pasta de novo, então voltam as mesmas obras com os mesmos ids e o progresso`() {
        val store = open()
        val paths = arrayOf(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
        )
        store.importFolder(*paths)
        val worksBefore = store.works()
        val sakamoto = worksBefore.single { it.title == "Sakamoto Days" }
        val gantz = worksBefore.single { it.title == "Gantz" }
        val (cap1, cap2) = store.chapters(sakamoto.id)
        val gantzCap = store.chapters(gantz.id).single()
        store.saveProgress(cap1.id, read)
        store.saveProgress(cap2.id, halfway)
        store.setReadingState(sakamoto.id, ReadingState.READING)
        store.setReadingState(gantz.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = false)
        assertEquals(emptyList(), store.works())

        store.importFolder(*paths, at = later)

        assertEquals(worksBefore, store.works())
        assertEquals(listOf(cap1.id, cap2.id), store.chapters(sakamoto.id).map { it.id })
        assertEquals(listOf(gantzCap.id), store.chapters(gantz.id).map { it.id })
        assertEquals(read, store.progress(cap1.id))
        assertEquals(halfway, store.progress(cap2.id))
        assertEquals(cap2.id, store.resumeChapter(sakamoto.id)?.id)
        assertTrue(checkNotNull(store.resumeChapter(sakamoto.id)).present)
        assertEquals(ReadingState.READING, store.readingState(sakamoto.id).state)
        assertEquals(ReadingState.ON_HOLD, store.readingState(gantz.id).state)
        assertEquals(listOf(sakamoto.id), store.home().continueReading.map { it.work.id })
    }

    @Test
    fun `dado obras locais mantidas depois de deixar de acompanhar a pasta, quando importo a mesma estrutura por outro endereço, então as ausentes são adotadas com os mesmos ids e o progresso sem duplicar e obra presente de outra pasta nunca é adotada`() {
        val store = open()
        val regranted = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AKamayoq"
        val other = "content://com.android.externalstorage.documents/tree/primary%3AOutra"
        val paths = arrayOf(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
        )
        store.importFolder(*paths)
        val worksBefore = store.works()
        val sakamoto = worksBefore.single { it.title == "Sakamoto Days" }
        val gantz = worksBefore.single { it.title == "Gantz" }
        val (cap1, cap2) = store.chapters(sakamoto.id)
        val gantzCap = store.chapters(gantz.id).single()
        store.saveProgress(cap1.id, read)
        store.saveProgress(cap2.id, halfway)
        store.setReadingState(sakamoto.id, ReadingState.READING)
        store.setReadingState(gantz.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = false)
        assertEquals(emptyList(), store.works())

        // Android SAF may grant a different tree URI when the person picks the same folder again.
        store.importFolder(*paths, from = regranted, at = later)

        assertEquals(worksBefore, store.works())
        assertEquals(listOf(cap1.id, cap2.id), store.chapters(sakamoto.id).map { it.id })
        assertEquals(listOf(gantzCap.id), store.chapters(gantz.id).map { it.id })
        assertEquals(read, store.progress(cap1.id))
        assertEquals(halfway, store.progress(cap2.id))
        assertEquals(cap2.id, store.resumeChapter(sakamoto.id)?.id)
        assertTrue(checkNotNull(store.resumeChapter(sakamoto.id)).present)
        assertEquals(ReadingState.READING, store.readingState(sakamoto.id).state)
        assertEquals(ReadingState.ON_HOLD, store.readingState(gantz.id).state)
        assertEquals(listOf(sakamoto.id), store.home().continueReading.map { it.work.id })
        val backedWorks = store.backup("r950", later).works
        assertEquals(worksBefore.map { it.id }.toSet(), backedWorks.map { it.id }.toSet())
        assertEquals(worksBefore.size, backedWorks.size)

        // Protection: importing the same relative path from another folder must never adopt a work that is still present.
        store.importFolder("Comics/Sakamoto Days/Cap. 001.cbz", from = other, at = later)

        val sakamotos = store.works().filter { it.title == "Sakamoto Days" }
        assertEquals(2, sakamotos.size)
        val fromOther = sakamotos.single { it.id != sakamoto.id }
        val otherCap = store.chapters(fromOther.id).single()
        assertNotEquals(cap1.id, otherCap.id)
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(otherCap.id))
        assertEquals(StoredReadingState.NONE, store.readingState(fromOther.id))
        assertEquals(listOf(cap1.id, cap2.id), store.chapters(sakamoto.id).map { it.id })
        assertEquals(read, store.progress(cap1.id))
        assertEquals(halfway, store.progress(cap2.id))
        assertEquals(ReadingState.READING, store.readingState(sakamoto.id).state)
    }

    @Test
    fun `dado obras locais e do Kavita, quando deixo de acompanhar apagando, então obras e progresso locais saem e o Kavita continua intacto`() {
        val store = open()
        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Books/Dom Casmurro.epub",
        )
        val sakamoto = store.works().single { it.title == "Sakamoto Days" }
        val dom = store.works().single { it.title == "Dom Casmurro" }
        val sakamotoCap = store.chapters(sakamoto.id).single()
        val domCap = store.chapters(dom.id).single()
        store.saveProgress(sakamotoCap.id, halfway)
        store.setReadingState(sakamoto.id, ReadingState.READING)
        // A book's reading state stores a StateMark pointing at its chapter: deleting must clear that reference too.
        store.saveProgress(domCap.id, bookPlace)
        store.setReadingState(dom.id, ReadingState.ON_HOLD)

        val (kaiju, kaijuCap) = store.importKavitaWork()
        store.saveProgress(kaijuCap.id, halfway)
        store.setReadingState(kaiju.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = true)

        assertEquals(listOf("Kaiju No. 8"), store.works().map { it.title })
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(sakamotoCap.id))
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(domCap.id))
        assertNull(store.resumeChapter(sakamoto.id))
        assertNull(store.resumeChapter(dom.id))
        assertEquals(StoredReadingState.NONE, store.readingState(sakamoto.id))
        assertEquals(StoredReadingState.NONE, store.readingState(dom.id))
        assertEquals(listOf(kaiju.id), store.backup("r950", at).works.map { it.id })

        assertNotNull(store.kavitaServer())
        assertEquals(listOf(kaijuCap.id), store.chapters(kaiju.id).map { it.id })
        assertEquals(halfway, store.progress(kaijuCap.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(kaiju.id).state)

        // Picking the same folder again starts fresh when progress was deleted.
        store.importFolder("Comics/Sakamoto Days/Cap. 001.cbz", at = later)
        val reimported = store.works().single { it.title == "Sakamoto Days" }
        assertNotEquals(sakamoto.id, reimported.id)
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(store.chapters(reimported.id).single().id))
        assertEquals(StoredReadingState.NONE, store.readingState(reimported.id))
    }

    @Test
    fun `dado obras locais e do Kavita com progresso, então o resumo da pasta conta só as obras locais presentes e os capítulos locais com progresso`() {
        val store = open()
        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
        )
        val sakamoto = store.works().single { it.title == "Sakamoto Days" }
        val cap1 = store.chapters(sakamoto.id).first { it.name == "Cap. 001" }
        store.saveProgress(cap1.id, halfway)

        val (_, kaijuCap) = store.importKavitaWork()
        store.saveProgress(kaijuCap.id, halfway)

        assertEquals(LocalFolderSummary(works = 2, chaptersWithProgress = 1), store.localFolderSummary())
    }

    @Test
    fun `dado só obras locais no banco, quando deixo de acompanhar mantendo o banco não fica vazio, e apagando fica vazio`() {
        val kept = open()
        kept.importFolder("Comics/Sakamoto Days/Cap. 001.cbz")
        val keptCap = kept.chapters(kept.works().single().id).single()
        kept.saveProgress(keptCap.id, halfway)

        kept.stopWatchingFolder(deleteProgress = false)

        assertTrue(kept.works().isEmpty())
        assertFalse(kept.isEmpty())

        val deleted = open()
        deleted.importFolder("Comics/Sakamoto Days/Cap. 001.cbz")
        val deletedCap = deleted.chapters(deleted.works().single().id).single()
        deleted.saveProgress(deletedCap.id, halfway)

        deleted.stopWatchingFolder(deleteProgress = true)

        assertTrue(deleted.works().isEmpty())
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `dado uma pasta antiga guardada ausente e outra acompanhada com um caminho em comum, quando deixo de acompanhar mantendo e escolho a antiga de novo, então ela volta com as obras e o progresso dela e o progresso da outra fica guardado`() {
        val store = open()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3APastaA"
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3APastaB"

        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
        )
        val domA = store.works().single { it.title == "Dom Casmurro" }
        val gantzA = store.works().single { it.title == "Gantz" }
        val domACap = store.chapters(domA.id).single()
        val gantzACap = store.chapters(gantzA.id).single()
        store.saveProgress(domACap.id, bookPlace)
        store.setReadingState(domA.id, ReadingState.ON_HOLD)
        store.saveProgress(gantzACap.id, read)
        store.setReadingState(gantzA.id, ReadingState.READING)

        store.keepOnlyFolder(folderB)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Sakamoto Days/Cap. 001.cbz",
            from = folderB,
        )
        val domB = store.works().single { it.title == "Dom Casmurro" }
        val sakamotoB = store.works().single { it.title == "Sakamoto Days" }
        val domBCap = store.chapters(domB.id).single()
        val sakamotoBCap = store.chapters(sakamotoB.id).single()
        assertNotEquals(domA.id, domB.id)
        store.saveProgress(domBCap.id, read)
        store.setReadingState(domB.id, ReadingState.READING)
        store.saveProgress(sakamotoBCap.id, halfway)
        store.setReadingState(sakamotoB.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = false)
        assertEquals(emptyList(), store.works())

        store.keepOnlyFolder(folderA)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
            at = later,
        )

        assertEquals(setOf(domA.id, gantzA.id), store.works().map { it.id }.toSet())
        assertEquals(listOf(domACap.id), store.chapters(domA.id).map { it.id })
        assertEquals(listOf(gantzACap.id), store.chapters(gantzA.id).map { it.id })
        assertEquals(bookPlace, store.progress(domACap.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(domA.id).state)
        assertEquals(read, store.progress(gantzACap.id))
        assertEquals(ReadingState.READING, store.readingState(gantzA.id).state)

        assertEquals(read, store.progress(domBCap.id))
        assertEquals(ReadingState.READING, store.readingState(domB.id).state)
        assertEquals(halfway, store.progress(sakamotoBCap.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(sakamotoB.id).state)
        val backedB = store.backup("r950", later).works.filter { it.id in setOf(domB.id, sakamotoB.id) }
        assertEquals(2, backedB.size)
        assertTrue(backedB.all { !it.present })

        store.keepOnlyFolder(folderB)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Sakamoto Days/Cap. 001.cbz",
            from = folderB,
            at = later,
        )
        assertEquals(setOf(domB.id, sakamotoB.id), store.works().map { it.id }.toSet())
        assertEquals(read, store.progress(domBCap.id))
        assertEquals(halfway, store.progress(sakamotoBCap.id))
    }

    @Test
    fun `dado uma pasta antiga guardada ausente e outra acompanhada com um caminho em comum, quando deixo de acompanhar apagando, então só a pasta atual sai e o progresso da antiga não é tocado`() {
        val store = open()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3APastaA"
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3APastaB"

        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
        )
        val domA = store.works().single { it.title == "Dom Casmurro" }
        val gantzA = store.works().single { it.title == "Gantz" }
        val domACap = store.chapters(domA.id).single()
        val gantzACap = store.chapters(gantzA.id).single()
        store.saveProgress(domACap.id, bookPlace)
        store.setReadingState(domA.id, ReadingState.ON_HOLD)
        store.saveProgress(gantzACap.id, read)
        store.setReadingState(gantzA.id, ReadingState.READING)

        store.keepOnlyFolder(folderB)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Sakamoto Days/Cap. 001.cbz",
            from = folderB,
        )
        val domB = store.works().single { it.title == "Dom Casmurro" }
        val sakamotoB = store.works().single { it.title == "Sakamoto Days" }
        val domBCap = store.chapters(domB.id).single()
        val sakamotoBCap = store.chapters(sakamotoB.id).single()
        store.saveProgress(domBCap.id, bookPlace)
        store.setReadingState(domB.id, ReadingState.READING)
        store.saveProgress(sakamotoBCap.id, halfway)
        store.setReadingState(sakamotoB.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = true)

        assertEquals(emptyList(), store.works())
        assertFalse(store.isEmpty())
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(domBCap.id))
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(sakamotoBCap.id))
        assertNull(store.resumeChapter(domB.id))
        assertNull(store.resumeChapter(sakamotoB.id))
        assertEquals(StoredReadingState.NONE, store.readingState(domB.id))
        assertEquals(StoredReadingState.NONE, store.readingState(sakamotoB.id))

        assertEquals(bookPlace, store.progress(domACap.id))
        assertEquals(read, store.progress(gantzACap.id))
        assertEquals(domACap.id, store.resumeChapter(domA.id)?.id)
        assertEquals(ReadingState.ON_HOLD, store.readingState(domA.id).state)
        assertEquals(ReadingState.READING, store.readingState(gantzA.id).state)
        assertEquals(setOf(domA.id, gantzA.id), store.backup("r950", later).works.map { it.id }.toSet())

        store.keepOnlyFolder(folderA)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
            at = later,
        )
        assertEquals(setOf(domA.id, gantzA.id), store.works().map { it.id }.toSet())
        assertEquals(bookPlace, store.progress(domACap.id))
        assertEquals(read, store.progress(gantzACap.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(domA.id).state)
        assertEquals(ReadingState.READING, store.readingState(gantzA.id).state)
    }

    @Test
    fun `dado obras destacadas de uma pasta, quando escolho outra pasta que só tem um dos caminhos, então ela adota só esse caminho e escolher a original de novo traz o resto com os ids`() {
        val store = open()
        val folderO = "content://com.android.externalstorage.documents/tree/primary%3AOriginal"
        val folderF = "content://com.android.externalstorage.documents/tree/primary%3AOutra"

        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderO,
        )
        val dom = store.works().single { it.title == "Dom Casmurro" }
        val sakamoto = store.works().single { it.title == "Sakamoto Days" }
        val gantz = store.works().single { it.title == "Gantz" }
        val domCap = store.chapters(dom.id).single()
        val sakamotoCap = store.chapters(sakamoto.id).single()
        val gantzCap = store.chapters(gantz.id).single()
        store.saveProgress(domCap.id, bookPlace)
        store.setReadingState(dom.id, ReadingState.ON_HOLD)
        store.saveProgress(sakamotoCap.id, read)
        store.setReadingState(sakamoto.id, ReadingState.READING)
        store.saveProgress(gantzCap.id, halfway)
        store.setReadingState(gantz.id, ReadingState.READING)

        store.stopWatchingFolder(deleteProgress = false)
        assertEquals(emptyList(), store.works())

        store.keepOnlyFolder(folderF)
        store.importFolder("Books/Dom Casmurro.epub", from = folderF, at = later)

        assertEquals(listOf(dom.id), store.works().map { it.id })
        assertEquals(listOf(domCap.id), store.chapters(dom.id).map { it.id })
        assertEquals(bookPlace, store.progress(domCap.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(dom.id).state)

        store.keepOnlyFolder(folderO)
        store.importFolder(
            "Books/Dom Casmurro.epub",
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderO,
            at = later,
        )

        val sakamotoBack = store.works().single { it.title == "Sakamoto Days" }
        val gantzBack = store.works().single { it.title == "Gantz" }
        val domInO = store.works().single { it.title == "Dom Casmurro" }
        assertEquals(sakamoto.id, sakamotoBack.id)
        assertEquals(gantz.id, gantzBack.id)
        assertEquals(listOf(sakamotoCap.id), store.chapters(sakamotoBack.id).map { it.id })
        assertEquals(listOf(gantzCap.id), store.chapters(gantzBack.id).map { it.id })
        assertEquals(read, store.progress(sakamotoCap.id))
        assertEquals(halfway, store.progress(gantzCap.id))
        assertEquals(ReadingState.READING, store.readingState(sakamotoBack.id).state)
        assertEquals(ReadingState.READING, store.readingState(gantzBack.id).state)
        assertNotEquals(dom.id, domInO.id)
        assertEquals(bookPlace, store.progress(domCap.id))
    }

    @Test
    fun `dado duas candidatas destacadas com o mesmo caminho, quando escolho outra pasta com esse caminho, então nenhuma é adotada`() {
        val store = open()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3APastaA"
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3APastaB"
        val folderC = "content://com.android.externalstorage.documents/tree/primary%3APastaC"
        val sharedPath = "Comics/Gantz/Cap. 099.cbz"

        store.importFolder(sharedPath, from = folderA)
        val gantzA = store.works().single()
        val capA = store.chapters(gantzA.id).single()
        store.saveProgress(capA.id, read)
        store.setReadingState(gantzA.id, ReadingState.READING)

        store.keepOnlyFolder(folderB)
        store.importFolder(sharedPath, from = folderB)
        val gantzB = store.works().single()
        val capB = store.chapters(gantzB.id).single()
        assertNotEquals(gantzA.id, gantzB.id)
        store.saveProgress(capB.id, halfway)
        store.setReadingState(gantzB.id, ReadingState.ON_HOLD)

        store.stopWatchingFolder(deleteProgress = false)
        store.keepOnlyFolder(folderA)
        store.importFolder(sharedPath, from = folderA)
        assertEquals(gantzA.id, store.works().single().id)
        store.stopWatchingFolder(deleteProgress = false)

        store.keepOnlyFolder(folderC)
        store.importFolder(sharedPath, from = folderC, at = later)

        val gantzC = store.works().single()
        val capC = store.chapters(gantzC.id).single()
        assertNotEquals(gantzA.id, gantzC.id)
        assertNotEquals(gantzB.id, gantzC.id)
        assertNotEquals(capA.id, capC.id)
        assertNotEquals(capB.id, capC.id)
        assertEquals(ChapterProgress.NEVER_OPENED, store.progress(capC.id))
        assertEquals(StoredReadingState.NONE, store.readingState(gantzC.id))
        assertEquals(read, store.progress(capA.id))
        assertEquals(ReadingState.READING, store.readingState(gantzA.id).state)
        assertEquals(halfway, store.progress(capB.id))
        assertEquals(ReadingState.ON_HOLD, store.readingState(gantzB.id).state)

        store.keepOnlyFolder(folderA)
        store.importFolder(sharedPath, from = folderA, at = later)
        assertEquals(gantzA.id, store.works().single().id)
        assertEquals(read, store.progress(capA.id))

        store.keepOnlyFolder(folderB)
        store.importFolder(sharedPath, from = folderB, at = later)
        assertEquals(gantzB.id, store.works().single().id)
        assertEquals(halfway, store.progress(capB.id))
    }

    @Test
    fun `dado pastas antigas guardadas com progresso, então a contagem da confirmação ignora as pastas antigas`() {
        val store = open()
        val folderA = "content://com.android.externalstorage.documents/tree/primary%3APastaA"
        val folderB = "content://com.android.externalstorage.documents/tree/primary%3APastaB"

        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
        )
        val sakamotoA = store.works().single { it.title == "Sakamoto Days" }
        val gantzA = store.works().single { it.title == "Gantz" }
        store.saveProgress(store.chapters(sakamotoA.id).first().id, read)
        store.saveProgress(store.chapters(gantzA.id).single().id, halfway)

        store.keepOnlyFolder(folderB)
        store.importFolder("Books/Dom Casmurro.epub", from = folderB)

        assertEquals(LocalFolderSummary(works = 1, chaptersWithProgress = 0), store.localFolderSummary())

        val domB = store.works().single()
        store.saveProgress(store.chapters(domB.id).single().id, bookPlace)
        assertEquals(LocalFolderSummary(works = 1, chaptersWithProgress = 1), store.localFolderSummary())

        store.stopWatchingFolder(deleteProgress = false)
        store.keepOnlyFolder(folderA)
        store.importFolder(
            "Comics/Sakamoto Days/Cap. 001.cbz",
            "Comics/Sakamoto Days/Cap. 002.cbz",
            "Comics/Gantz/Cap. 099.cbz",
            from = folderA,
            at = later,
        )
        assertEquals(LocalFolderSummary(works = 2, chaptersWithProgress = 2), store.localFolderSummary())
    }

    private companion object {
        val STAMP = FileStamp(1_000, 5)
    }
}
