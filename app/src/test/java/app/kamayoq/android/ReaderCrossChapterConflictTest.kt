package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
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
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Slice 8, step 7: moving from inside the reader into either chapter of an open cross-chapter
// conflict must ask where to continue before opening it (progress contract, section 4, case 5).
@RunWith(RobolectricTestRunner::class)
class ReaderCrossChapterConflictTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localAt = Instant.parse("2026-10-10T23:14:00Z")

    private data class ReaderConflictSetup(
        val workId: String,
        val hereChapterId: String,
        val beforeRemoteChapterId: String,
        val remoteChapterId: String,
        val opening: ChapterOpening,
    )

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(description: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(label: String, timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty() }

    private inner class SaveGate(
        private val held: CountDownLatch,
        private val release: CountDownLatch,
        private val timedOut: AtomicBoolean,
        private val failure: AtomicReference<Throwable?>,
        private val holder: Thread,
        private val holdTimeoutMs: Long,
    ) {
        fun awaitHeld(timeoutMs: Long = 5_000) {
            try {
                compose.waitUntil(timeoutMs) { held.count == 0L || failure.get() != null }
            } catch (e: Throwable) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting to hold OpeningTurns save gate", e)
            }
            failure.get()?.let { throw AssertionError("Save gate failed while acquiring OpeningTurns", it) }
            assertTrue("Save gate was not held within ${timeoutMs}ms", held.count == 0L)
        }

        fun releaseAndJoin(timeoutMs: Long = 5_000) {
            release.countDown()
            holder.join(timeoutMs)
            assertFalse("Timed out after ${timeoutMs}ms waiting for save gate thread to finish", holder.isAlive)
            failure.get()?.let { throw AssertionError("Save gate failed while holding OpeningTurns", it) }
            assertFalse("Save gate expired after ${holdTimeoutMs}ms before the test released it", timedOut.get())
        }

        fun closeQuietly(timeoutMs: Long = 5_000) {
            release.countDown()
            if (held.count > 0L) holder.interrupt()
            holder.join(timeoutMs)
            if (holder.isAlive) holder.interrupt()
        }
    }

    private fun holdSaveGate(turns: OpeningTurns, holdTimeoutMs: Long = 10_000): SaveGate {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val timedOut = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val holder = thread(isDaemon = true, name = "save-gate-holder") {
            try {
                runBlocking {
                    withTimeout(holdTimeoutMs + 5_000) {
                        turns.afterSaves {
                            held.countDown()
                            if (!release.await(holdTimeoutMs, TimeUnit.MILLISECONDS)) {
                                timedOut.set(true)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        return SaveGate(held, release, timedOut, failure, holder, holdTimeoutMs)
    }

    // Runs waitForSaves() off the main thread while pumping Compose so any OpeningTurns.open()
    // coroutine on Dispatchers.Main can resume and release the mutex instead of deadlocking.
    private fun waitForSaves(turns: OpeningTurns, timeoutMs: Long = 5_000) {
        val finished = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val waiter = thread(isDaemon = true, name = "wait-for-saves") {
            try {
                runBlocking {
                    withTimeout(timeoutMs) {
                        turns.waitForSaves()
                    }
                }
            } catch (t: Throwable) {
                failure.set(t)
            } finally {
                finished.set(true)
            }
        }
        try {
            try {
                compose.waitUntil(timeoutMs) { finished.get() }
            } catch (e: Throwable) {
                waiter.interrupt()
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for OpeningTurns.waitForSaves()", e)
            }
            waiter.join(1_000)
            assertFalse("Timed out waiting for OpeningTurns.waitForSaves() thread to stop", waiter.isAlive)
            failure.get()?.let { cause ->
                throw AssertionError("OpeningTurns.waitForSaves() did not finish within ${timeoutMs}ms", cause)
            }
        } finally {
            if (waiter.isAlive) waiter.interrupt()
        }
    }

    private fun ensureReaderControlsShown() {
        val label = text(R.string.reader_show_controls)
        val matcher = SemanticsMatcher("has the action '$label'") {
            it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == label
        }
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    private fun hideReaderControls() {
        val label = text(R.string.reader_hide_controls)
        val matcher = SemanticsMatcher("has the action '$label'") {
            it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == label
        }
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    private fun tap(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
        compose.onNode(matcher).performClick()
    }

    private fun tapText(label: String) = tap(hasText(label))

    private fun optionCard(sideRes: Int): SemanticsMatcher =
        hasText(text(sideRes), substring = true) and isSelectable()

    private fun pressBack() = compose.runOnUiThread {
        // ModalBottomSheet runs inside its own ComponentDialog window, which receives Back before the Activity.
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
    }

    private fun assertReaderPage(chapterTitle: String, page: Int, totalPages: Int) {
        waitForDescription(text(R.string.reader_page_label, page, totalPages), timeoutMs = 5_000)
        if (page > 1) {
            compose.onNodeWithContentDescription(text(R.string.reader_page_label, 1, totalPages)).assertDoesNotExist()
        }
        ensureReaderControlsShown()
        waitFor(chapterTitle, timeoutMs = 5_000)
        assertEquals(
            page,
            compose.onNodeWithContentDescription(text(R.string.reader_page_slider))
                .fetchSemanticsNode()
                .config[SemanticsProperties.ProgressBarRangeInfo]
                .current
                .toInt(),
        )
    }

    // Material 3 accessibility: a snackbar with Undo must not auto-dismiss while untouched.
    private fun passThirtySeconds() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.mainClock.advanceTimeBy(30_000L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    private fun writeCbz(target: File, pages: Int) {
        ZipOutputStream(target.outputStream()).use { zip ->
            for (index in 1..pages) {
                zip.putNextEntry(ZipEntry("%03d.png".format(index)))
                zip.write(byteArrayOf(0))
                zip.closeEntry()
            }
        }
    }

    /**
     * Imports a 7-chapter Kavita comic with an open cross-chapter conflict between Cap. 3 (this
     * device, page 5 of 20) and Cap. 1430 (Kavita, page 20 of 40), surrounded by non-disputed
     * neighbours. Each chapter has a distinct page count (>= 20) so opening page 1 never reaches
     * the end block (P1: no save on open) and page labels distinguish every chapter on screen.
     */
    private fun setupReadableCrossChapterConflict(cacheName: String): ReaderConflictSetup {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val pagesByRemoteId = mapOf(
            "91" to 22,
            "92" to 24,
            "93" to 20,
            "94" to 26,
            "95" to 28,
            "96" to 40,
            "97" to 32,
        )
        val client = object : KavitaClient() {
            // Failing the library listing leaves the pre-imported work untouched on start.
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            // Offline progress check lets chapters open without triggering a same-chapter conflict.
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                throw IOException("No network")

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 22)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapters = listOf(
            ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "22|100", 22, "Cap. 1.cbz", 7),
            ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "24|100", 24, "Cap. 2.cbz", 7),
            ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 3.cbz", 7),
            ImportedChapter("94", "Cap. 4", UnitKind.CHAPTER, 4.0, ChapterFormat.ARCHIVE, "26|100", 26, "Cap. 4.cbz", 7),
            ImportedChapter("95", "Cap. 1429", UnitKind.CHAPTER, 1429.0, ChapterFormat.ARCHIVE, "28|100", 28, "Cap. 1429.cbz", 7),
            ImportedChapter("96", "Cap. 1430", UnitKind.CHAPTER, 1430.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1430.cbz", 7),
            ImportedChapter("97", "Cap. 1431", UnitKind.CHAPTER, 1431.0, ChapterFormat.ARCHIVE, "32|100", 32, "Cap. 1431.cbz", 7),
        )
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Release That Witch", WorkType.COMICS, null, 2, chapters)),
        )
        val work = app.store.works().single { it.title == "Release That Witch" }
        val stored = app.store.chapters(work.id)
        val ch3 = stored[2]
        val ch1429 = stored[4]
        val ch1430 = stored[5]
        app.store.saveProgress(ch3.id, ChapterProgress(null, StripPosition(4, 20, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(ch3.id)
        // Kavita stopped mid-chapter so choosing it reopens on page 20 of 40.
        app.store.adoptRemote(ch1430.id, 19, 40, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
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
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Release That Witch"))
        compose.onNodeWithText("Release That Witch").performClick()
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        return ReaderConflictSetup(work.id, ch3.id, ch1429.id, ch1430.id, opening)
    }

    private fun openChapterFromWork(chapterName: String, totalPages: Int) {
        val row = hasText(chapterName) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(row)
        compose.onNode(row).performClick()
        waitForDescription(text(R.string.reader_page_label, 1, totalPages))
    }

    private fun assertDefaultConflictSheet() {
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remotePlace, substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsDisplayed().assertIsNotEnabled()
    }

    private fun openReaderChaptersAndTap(currentChapterName: String, targetChapterName: String) {
        ensureReaderControlsShown()
        compose.onNodeWithText(text(R.string.reader_chapters)).performClick()
        val countLabel = app.resources.getQuantityString(R.plurals.chapter_count, 7, 7)
        waitFor(countLabel, timeoutMs = 5_000)
        // Distinguish the sheet's chapter list from the Strip LazyColumn behind the modal sheet.
        val sheetList = hasScrollToIndexAction() and hasAnyDescendant(hasText(currentChapterName))
        val targetRow = hasText(targetChapterName) and hasClickAction()
        compose.onNode(sheetList).performScrollToNode(targetRow)
        compose.onNode(targetRow).performClick()
    }

    @Test
    fun `dado conflito entre capítulos, quando avanço pela barra ao capítulo local, então abre a folha e Decidir depois mantém o leitor`() {
        val setup = setupReadableCrossChapterConflict("reader-bar-next-here")
        openChapterFromWork("Cap. 2", totalPages = 24)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 2", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))

        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 1, 24)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 2", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
    }

    @Test
    fun `dado conflito entre capítulos, quando avanço pela barra ao do Kavita e escolho No Kavita, então abre o capítulo do Kavita com Desfazer`() {
        val setup = setupReadableCrossChapterConflict("reader-bar-next-remote")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()

        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId &&
                app.store.openConflicts()[setup.workId] == null
        }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.hereChapterId && it.page == 4 })

        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1430", timeoutMs = 5_000)
    }

    @Test
    fun `dado conflito entre capítulos, quando volto pela barra ao capítulo local, então abre a folha e Decidir depois mantém o leitor`() {
        val setup = setupReadableCrossChapterConflict("reader-bar-prev-here")
        openChapterFromWork("Cap. 4", totalPages = 26)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 4", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))

        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 1, 26)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 4", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
    }

    @Test
    fun `dado conflito entre capítulos, quando volto pela barra ao do Kavita e escolho Neste aparelho, então abre o capítulo local com Desfazer`() {
        val setup = setupReadableCrossChapterConflict("reader-bar-prev-remote")
        openChapterFromWork("Cap. 1431", totalPages = 32)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1431", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()

        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.openConflicts()[setup.workId] == null }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.remoteChapterId && it.page == 19 })

        waitForDescription(text(R.string.reader_page_label, 5, 20))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 3", timeoutMs = 5_000)

        tapText(text(R.string.undo))
        compose.waitUntil(10_000) {
            app.store.openConflicts()[setup.workId]?.chapterId == setup.remoteChapterId &&
                app.store.resumeChapter(setup.workId)?.id == setup.hereChapterId
        }
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })
    }

    @Test
    fun `dado conflito entre capítulos, quando avanço pelo fim de capítulo ao do Kavita, então Decidir depois mantém e No Kavita abre com Desfazer`() {
        val setup = setupReadableCrossChapterConflict("reader-end-block-remote")
        openChapterFromWork("Cap. 1429", totalPages = 28)

        // Scrolling to the end block saves Cap. 1429 as resume while Cap. 1430 stays an open conflict.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(28)
        waitFor(text(R.string.reader_image_read_next), timeoutMs = 5_000)
        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId }
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        compose.onNodeWithText(text(R.string.reader_image_read_next)).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        val hereEndPlace = text(R.string.conflict_chapter_position, "Cap. 1429", text(R.string.position_end))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(hereEndPlace, substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remotePlace, substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))

        compose.onNodeWithText(text(R.string.reader_image_read_next)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        // The end block's own Chapters button opens the same sheet and must also ask before opening Cap. 1430.
        compose.onNodeWithText(text(R.string.reader_chapters)).performClick()
        val countLabel = app.resources.getQuantityString(R.plurals.chapter_count, 7, 7)
        waitFor(countLabel, timeoutMs = 5_000)
        val sheetList = hasScrollToIndexAction() and hasAnyDescendant(hasText("Cap. 1429"))
        val remoteRow = hasText("Cap. 1430") and hasClickAction()
        compose.onNode(sheetList).performScrollToNode(remoteRow)
        compose.onNode(remoteRow).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        compose.onNodeWithText(text(R.string.reader_image_read_next)).assertIsDisplayed()

        compose.onNodeWithText(text(R.string.reader_image_read_next)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId &&
                app.store.openConflicts()[setup.workId] == null
        }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.beforeRemoteChapterId && it.page == 28 })

        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1430", timeoutMs = 5_000)
    }

    @Test
    fun `dado conflito entre capítulos, quando toco em capítulo em disputa na lista do leitor, então Decidir depois mantém e escolher abre com Desfazer`() {
        val setup = setupReadableCrossChapterConflict("reader-chapters-sheet")
        openChapterFromWork("Cap. 1", totalPages = 22)

        openReaderChaptersAndTap(currentChapterName = "Cap. 1", targetChapterName = "Cap. 3")

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))

        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 1, 22)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        openReaderChaptersAndTap(currentChapterName = "Cap. 1", targetChapterName = "Cap. 1430")

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        assertDefaultConflictSheet()
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId &&
                app.store.openConflicts()[setup.workId] == null
        }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.hereChapterId && it.page == 4 })

        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1430", timeoutMs = 5_000)
    }

    @Test
    fun `dado conflito entre capítulos, quando mudo no leitor para capítulo fora da disputa, então abre direto e o conflito continua aberto`() {
        val setup = setupReadableCrossChapterConflict("reader-third-chapter")
        openChapterFromWork("Cap. 1", totalPages = 22)

        // Bottom bar: Next chapter into a third chapter (Cap. 1 -> Cap. 2).
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1", timeoutMs = 5_000)
        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitForDescription(text(R.string.reader_page_label, 1, 24))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 2", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        // Bottom bar: Previous chapter into a third chapter (Cap. 2 -> Cap. 1).
        compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)).performClick()
        waitForDescription(text(R.string.reader_page_label, 1, 22))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        // Chapters sheet: picking a third chapter (Cap. 1 -> Cap. 4).
        openReaderChaptersAndTap(currentChapterName = "Cap. 1", targetChapterName = "Cap. 4")
        waitForDescription(text(R.string.reader_page_label, 1, 26))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 4", timeoutMs = 5_000)
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

        // End-of-chapter block: Read the next chapter into a third chapter (Cap. 4 -> Cap. 1429).
        hideReaderControls()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(26)
        waitFor(text(R.string.reader_image_read_next), timeoutMs = 5_000)
        compose.onNodeWithText(text(R.string.reader_image_read_next)).performClick()
        waitForDescription(text(R.string.reader_page_label, 1, 28))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
        assertNull(app.store.alternatives(setup.workId).firstOrNull { it.reason == LibraryStore.PREVIOUS })
    }

    @Test
    fun `dado conflito no leitor, quando escolho No Kavita e toco em Desfazer, então volta ao capítulo e página de onde saiu com conflito intacto`() {
        val setup = setupReadableCrossChapterConflict("reader-undo-remote-returns")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        compose.waitUntil(10_000) {
            app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page == 10 &&
                app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId
        }
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.openConflicts()[setup.workId]?.chapterId == setup.remoteChapterId &&
                app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId
        }
        assertEquals(10, app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page)
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })

        assertReaderPage("Release That Witch · Cap. 1429", page = 11, totalPages = 28)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
    }

    @Test
    fun `dado conflito no leitor, quando escolho Neste aparelho sendo o capítulo aberto e Desfazer, então mantém capítulo e página com conflito intacto`() {
        val setup = setupReadableCrossChapterConflict("reader-undo-here-same-chapter")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        compose.waitUntil(10_000) {
            app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page == 10 &&
                app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId
        }
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.openConflicts()[setup.workId] == null }
        waitUntilGone(text(R.string.conflict_continue_here))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 1429", text(R.string.position_page, 11, 28))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.openConflicts()[setup.workId]?.chapterId == setup.remoteChapterId &&
                app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId
        }
        assertEquals(10, app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page)
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })
        waitUntilGone(notice)
        compose.waitForIdle()

        assertReaderPage("Release That Witch · Cap. 1429", page = 11, totalPages = 28)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
    }

    @Test
    fun `dado conflito no leitor, quando escolho Neste aparelho sendo outro capítulo e Desfazer, então volta ao capítulo e página com conflito intacto`() {
        val setup = setupReadableCrossChapterConflict("reader-undo-here-other-chapter")
        openChapterFromWork("Cap. 1431", totalPages = 32)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1431", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        waitForDescription(text(R.string.reader_page_label, 5, 20))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.openConflicts()[setup.workId]?.chapterId == setup.remoteChapterId &&
                app.store.resumeChapter(setup.workId)?.id == setup.hereChapterId
        }
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })

        assertReaderPage("Release That Witch · Cap. 1431", page = 1, totalPages = 32)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
    }

    @Test
    fun `dado conflito no leitor, quando aperto Voltar após confirmar enquanto grava, então mostra aviso com Desfazer ou nada fica gravado`() {
        val setup = setupReadableCrossChapterConflict("reader-confirm-then-back")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)

        val saveGate = holdSaveGate(setup.opening.turns)
        try {
            saveGate.awaitHeld()

            tap(optionCard(R.string.conflict_side_kavita))
            compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
            tapText(text(R.string.conflict_continue_here))
            waitUntilGone(text(R.string.conflict_continue_here))
            compose.waitForIdle()

            pressBack()
            compose.waitForIdle()

            saveGate.releaseAndJoin()
            waitForSaves(setup.opening.turns)

            // Wait briefly for any uncancelled resolveCrossChapterConflict on IO so a silent write cannot slip past the check.
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1_500)
            while (System.nanoTime() < deadline && app.store.openConflicts()[setup.workId] != null) {
                compose.waitForIdle()
                Thread.sleep(20)
            }
            compose.waitForIdle()

            if (app.store.openConflicts()[setup.workId] != null) {
                assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
                assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
                assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })
                compose.waitUntil(5_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
                waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
            } else {
                val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
                val notice = text(R.string.conflict_used_kavita, remotePlace)
                waitFor(notice, timeoutMs = 5_000)
                compose.onNode(hasText(notice)).assertIsDisplayed()
                compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()
            }
        } finally {
            saveGate.closeQuietly()
        }
    }

    @Test
    fun `dado conflito no leitor, quando aperto Voltar com a folha aberta, então fecha como Decidir depois e mantém capítulo, página e conflito`() {
        val setup = setupReadableCrossChapterConflict("reader-conflict-sheet-back")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        compose.waitUntil(10_000) {
            app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page == 10 &&
                app.store.resumeChapter(setup.workId)?.id == setup.beforeRemoteChapterId
        }
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()

        pressBack()
        waitUntilGone(text(R.string.conflict_title))
        compose.waitForIdle()

        assertReaderPage("Release That Witch · Cap. 1429", page = 11, totalPages = 28)
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
        assertEquals(setup.beforeRemoteChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertEquals(10, app.store.progress(setup.beforeRemoteChapterId).position?.strip()?.page)
        assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })
    }

    @Test
    fun `dado conflito no leitor, quando toco em próximo capítulo após confirmar enquanto grava, então grava com Desfazer ou nada grava nem abre disputa`() {
        val setup = setupReadableCrossChapterConflict("reader-confirm-then-next")
        openChapterFromWork("Cap. 1429", totalPages = 28)
        ensureReaderControlsShown()
        waitFor("Release That Witch · Cap. 1429", timeoutMs = 5_000)

        compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)

        val saveGate = holdSaveGate(setup.opening.turns)
        try {
            saveGate.awaitHeld()

            tap(optionCard(R.string.conflict_side_kavita))
            compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
            tapText(text(R.string.conflict_continue_here))
            waitUntilGone(text(R.string.conflict_continue_here))
            compose.waitForIdle()

            compose.onNodeWithContentDescription(text(R.string.reader_next_chapter)).performClick()
            compose.waitForIdle()
            // The confirmation must wait in OpeningTurns rather than writing while saves are held.
            assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)

            saveGate.releaseAndJoin()
            waitForSaves(setup.opening.turns)

            // Wait briefly for any uncancelled write on IO so a silent change cannot slip past the check.
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1_500)
            while (System.nanoTime() < deadline && app.store.openConflicts()[setup.workId] != null) {
                compose.waitForIdle()
                Thread.sleep(20)
            }
            compose.waitForIdle()

            if (app.store.openConflicts()[setup.workId] != null) {
                assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
                assertEquals(setup.remoteChapterId, app.store.openConflicts()[setup.workId]?.chapterId)
                assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS })
                compose.onNodeWithContentDescription(text(R.string.reader_page_label, 20, 40)).assertDoesNotExist()
                compose.onNodeWithContentDescription(text(R.string.reader_page_label, 5, 20)).assertDoesNotExist()
                compose.waitUntil(5_000) {
                    compose.onAllNodes(hasText(text(R.string.conflict_title))).fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodes(hasContentDescription(text(R.string.reader_page_label, 1, 28))).fetchSemanticsNodes().isNotEmpty()
                }
            } else {
                assertEquals(setup.remoteChapterId, app.store.resumeChapter(setup.workId)?.id)
                assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.hereChapterId && it.page == 4 })
                waitForDescription(text(R.string.reader_page_label, 20, 40))
                val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
                val notice = text(R.string.conflict_used_kavita, remotePlace)
                waitFor(notice, timeoutMs = 5_000)
                compose.onNode(hasText(notice)).assertIsDisplayed()
                compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()
                ensureReaderControlsShown()
                waitFor("Release That Witch · Cap. 1430", timeoutMs = 5_000)
            }
        } finally {
            saveGate.closeQuietly()
        }
    }
}
