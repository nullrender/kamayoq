package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.SyncItem
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Slice 8, step 7: Undo and turning a page in the reader after opening a disputed chapter from Work or Home's Arrived.
@RunWith(RobolectricTestRunner::class)
class CrossChapterConflictUndoTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val localAt = Instant.parse("2026-10-10T23:14:00Z")
    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localServerAt = "2026-10-07T10:00:00"
    private val remoteServerAt = "2026-10-08T15:00:00"

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(description: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(label: String, timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty() }

    private fun tap(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
        compose.onNode(matcher).performClick()
    }

    private fun tapText(label: String) = tap(hasText(label))

    private fun optionCard(sideRes: Int): SemanticsMatcher =
        hasText(text(sideRes), substring = true) and isSelectable()

    private fun writeCbz(target: File, pages: Int) {
        ZipOutputStream(target.outputStream()).use { zip ->
            for (index in 1..pages) {
                zip.putNextEntry(ZipEntry("%03d.png".format(index)))
                zip.write(byteArrayOf(0))
                zip.closeEntry()
            }
        }
    }

    private data class ConflictSetup(
        val workId: String,
        val hereChapterId: String,
        val remoteChapterId: String,
        val savedToKavita: AtomicInteger,
    )

    private fun setupWorkConflict(cacheName: String): ConflictSetup {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val savedToKavita = AtomicInteger(0)
        val pagesByRemoteId = mapOf("92" to 30, "93" to 30, "94" to 40)
        val client = object : KavitaClient() {
            // Failing the library listing leaves the pre-imported work untouched on start.
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            // The remote chapter is already in sync with Kavita; the local chapter stays queued offline.
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                if (chapterId == 94) RemoteProgress(19, remoteServerAt) else throw IOException("No network")

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                savedToKavita.incrementAndGet()
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 30)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapters = listOf(
            ImportedChapter("92", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 7),
            ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 3.cbz", 7),
            ImportedChapter("94", "Cap. 1430", UnitKind.CHAPTER, 1430.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1430.cbz", 7),
        )
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Release That Witch", WorkType.COMICS, null, 2, chapters)),
        )
        val work = app.store.works().single { it.title == "Release That Witch" }
        val (_, ch3, ch1430) = app.store.chapters(work.id)
        app.store.saveProgress(ch3.id, ChapterProgress(null, StripPosition(4, 30, localAt, "phone-a"), 0))
        app.store.agree(ch3.id, 1, localServerAt, ownReread = false)
        app.store.queueProgress(ch3.id, 4, localAt)
        val before = app.store.resumeOf(ch3.id)
        app.store.adoptRemote(ch1430.id, 19, 40, remoteServerAt, remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(ch1430.id, localMoved = true, before = before)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor(text(R.string.section_comics))
        compose.onNode(
            hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        ).performScrollToNode(hasText("Release That Witch"))
        compose.onNodeWithText("Release That Witch").performClick()
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        return ConflictSetup(work.id, ch3.id, ch1430.id, savedToKavita)
    }

    private fun setupHomeArrivedConflict(cacheName: String): ConflictSetup {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val savedToKavita = AtomicInteger(0)
        val pagesByRemoteId = mapOf("91" to 20, "92" to 30, "93" to 40, "94" to 30)
        val client = object : KavitaClient() {
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                if (chapterId == 93) RemoteProgress(19, remoteServerAt) else throw IOException("No network")

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                savedToKavita.incrementAndGet()
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 30)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 2.cbz", 7)
        val cap3 = ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 3.cbz", 7)
        val cap4 = ImportedChapter("94", "Cap. 4", UnitKind.CHAPTER, 4.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 4.cbz", 7)
        val now = Instant.now()
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Gantz", WorkType.COMICS, null, 2, listOf(cap1))),
            at = now.minus(Duration.ofDays(3)),
        )
        val workId = app.store.works().single { it.title == "Gantz" }.id
        app.store.setReadingState(workId, ReadingState.READING)
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Gantz", WorkType.COMICS, null, 2, listOf(cap1, cap2, cap3, cap4))),
            at = now.minus(Duration.ofHours(2)),
        )
        val (_, cap2Id, cap3Id) = app.store.chapters(workId).map { it.id }
        val hereAt = now.minus(Duration.ofHours(1))
        app.store.saveProgress(cap2Id, ChapterProgress(null, StripPosition(5, 30, hereAt, "phone-a"), 0))
        app.store.agree(cap2Id, 1, localServerAt, ownReread = false)
        app.store.queueProgress(cap2Id, 5, hereAt)
        val before = app.store.resumeOf(cap2Id)
        app.store.adoptRemote(cap3Id, 19, 40, remoteServerAt, remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(cap3Id, localMoved = true, before = before)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        waitFor(text(R.string.nav_home))
        compose.onNode(hasText(text(R.string.nav_home)) and isSelectable()).performClick()
        waitFor(text(R.string.conflict_where_to_continue))
        return ConflictSetup(workId, cap2Id, cap3Id, savedToKavita)
    }

    private fun waitForList(timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }

    private fun tapWorkChapter(chapterName: String) {
        waitForList()
        val chapterRow = hasText(chapterName) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()
    }

    private fun tapArrivedChapter(workId: String, chapterName: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("arrived-$workId")
        compose.onNode(hasContentDescription(text(R.string.home_arrived_show, "Gantz"))).performClick()
        waitForDescription(text(R.string.home_arrived_hide, "Gantz"))
        val chapterRow = hasText(chapterName) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()
    }

    private fun assertRestoredConflictStore(setup: ConflictSetup, expectedLocalPage: Int) {
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(expectedLocalPage, app.store.progress(setup.hereChapterId).position?.strip()?.page)
        assertEquals(19, app.store.progress(setup.remoteChapterId).position?.strip()?.page)
        assertTrue(
            app.store.alternatives(setup.workId).any {
                it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId && it.page == 19
            },
        )
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })

        val hereSync = app.store.syncItem(setup.hereChapterId)
        assertEquals(1, hereSync?.agreedPage)
        assertEquals(localServerAt, hereSync?.serverAt)
        assertEquals("TO_SEND", hereSync?.outboxState)
        assertEquals(expectedLocalPage, hereSync?.outboxPage)

        val remoteSync = app.store.syncItem(setup.remoteChapterId)
        assertEquals(19, remoteSync?.agreedPage)
        assertEquals(remoteServerAt, remoteSync?.serverAt)
        assertNull(remoteSync?.outboxState)
        assertEquals(0, setup.savedToKavita.get())
    }

    @Test
    fun `dado um conflito entre capítulos aberto por toque no capítulo na Obra, quando escolho Neste aparelho e toco Desfazer no leitor, então volta à Obra com o conflito, a fila e a concordância como estavam`() {
        val setup = setupWorkConflict("work-tap-undo-here")

        tapWorkChapter("Cap. 1430")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        waitForDescription(text(R.string.reader_page_label, 5, 30))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 30))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)

        tap(hasText(text(R.string.undo)) and hasClickAction())

        compose.waitUntil(10_000) {
            app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId }
        }
        waitUntilGone(notice)
        waitFor(text(R.string.back), timeoutMs = 5_000)
        waitForList()
        compose.onAllNodes(hasText(text(R.string.nav_home)) and isSelectable()).assertCountEquals(0)
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 10_000)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertRestoredConflictStore(setup, expectedLocalPage = 4)
    }

    @Test
    fun `dado um conflito entre capítulos aberto por toque no capítulo na Obra, quando escolho No Kavita e toco Desfazer no leitor, então volta à Obra com o conflito, a fila e a concordância como estavam`() {
        val setup = setupWorkConflict("work-tap-undo-kavita")

        tapWorkChapter("Cap. 3")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId }
        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)

        tap(hasText(text(R.string.undo)) and hasClickAction())

        compose.waitUntil(10_000) {
            app.store.resumeChapter(setup.workId)?.id == setup.hereChapterId &&
                app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId }
        }
        waitUntilGone(notice)
        waitFor(text(R.string.back), timeoutMs = 5_000)
        waitForList()
        compose.onAllNodes(hasText(text(R.string.nav_home)) and isSelectable()).assertCountEquals(0)
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 10_000)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertRestoredConflictStore(setup, expectedLocalPage = 4)
    }

    @Test
    fun `dado um conflito entre capítulos aberto por toque no capítulo no Chegou do Início, quando escolho Neste aparelho e toco Desfazer no leitor, então volta ao Início com o conflito, a fila e a concordância como estavam`() {
        val setup = setupHomeArrivedConflict("home-tap-undo-here")

        tapArrivedChapter(setup.workId, "Cap. 3")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        waitForDescription(text(R.string.reader_page_label, 6, 30))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 2", text(R.string.position_page, 6, 30))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)

        tap(hasText(text(R.string.undo)) and hasClickAction())

        compose.waitUntil(10_000) {
            app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId }
        }
        waitUntilGone(notice)
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)
        waitForList()
        compose.onNodeWithText(text(R.string.back)).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.nav_home)) and isSelectable()).assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 10_000)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertRestoredConflictStore(setup, expectedLocalPage = 5)
    }

    @Test
    fun `dado um conflito entre capítulos aberto por toque no capítulo no Chegou do Início, quando escolho No Kavita e toco Desfazer no leitor, então volta ao Início com o conflito, a fila e a concordância como estavam`() {
        val setup = setupHomeArrivedConflict("home-tap-undo-kavita")

        tapArrivedChapter(setup.workId, "Cap. 2")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId }
        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)

        tap(hasText(text(R.string.undo)) and hasClickAction())

        compose.waitUntil(10_000) {
            app.store.resumeChapter(setup.workId)?.id == setup.hereChapterId &&
                app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId }
        }
        waitUntilGone(notice)
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)
        waitForList()
        compose.onNodeWithText(text(R.string.back)).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.nav_home)) and isSelectable()).assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 10_000)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertRestoredConflictStore(setup, expectedLocalPage = 5)
    }

    @Test
    fun `dado o leitor aberto depois de resolver o conflito por toque no capítulo na Obra, quando viro uma página, então o aviso com Desfazer fecha e mantém a leitura nova`() {
        val setup = setupWorkConflict("work-tap-turn-page")

        tapWorkChapter("Cap. 3")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId }
        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)

        compose.waitUntil(10_000) { app.store.progress(setup.remoteChapterId).position?.strip()?.page == 20 }
        waitUntilGone(notice)
        compose.onNodeWithText(text(R.string.undo)).assertDoesNotExist()
        assertEquals(setup.remoteChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT })
        assertTrue(
            app.store.alternatives(setup.workId).any {
                it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.hereChapterId && it.page == 4
            },
        )
    }

    @Test
    fun `dado o leitor aberto depois de resolver o conflito por toque no capítulo no Chegou do Início, quando viro uma página, então o aviso com Desfazer fecha e mantém a leitura nova`() {
        val setup = setupHomeArrivedConflict("home-tap-turn-page")

        tapArrivedChapter(setup.workId, "Cap. 3")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.alternatives(setup.workId).none { it.reason == LibraryStore.CONFLICT } }
        waitForDescription(text(R.string.reader_page_label, 6, 30))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 2", text(R.string.position_page, 6, 30))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(6)

        compose.waitUntil(10_000) { app.store.progress(setup.hereChapterId).position?.strip()?.page == 6 }
        waitUntilGone(notice)
        compose.onNodeWithText(text(R.string.undo)).assertDoesNotExist()
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT })
        assertTrue(
            app.store.alternatives(setup.workId).any {
                it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.remoteChapterId && it.page == 19
            },
        )
    }
}
