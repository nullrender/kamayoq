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
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Slice 4 of the v1 interface: a conflict between two chapters is the person's to settle before the
// reader opens (progress contract, case 5), from Home too.
@RunWith(RobolectricTestRunner::class)
class HomeConflictTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val folder = FolderInMemory(app, listOf("Gantz")).apply { moreChapters = mapOf("Gantz" to listOf("Cap. 2.cbz")) }

    /** Gantz read here up to page 5 of Cap. 1, and Kavita's reading in Cap. 2 kept aside as the other choice. */
    private fun crossingChapters() {
        val paths = listOf("Comics/Gantz/Cap. 1.cbz", "Comics/Gantz/Cap. 2.cbz")
        app.store.importLocal(folder.tree.toString(), FolderConvention.read(paths), paths.associateWith { FileStamp(10, 1) }, at = Instant.now().minus(Duration.ofDays(30)))
        val work = app.store.works().single().id
        val (cap1, cap2) = app.store.chapters(work).map { it.id }
        val now = Instant.now()
        app.store.saveProgress(cap2, ChapterProgress(null, StripPosition(8, 20, now.minus(Duration.ofHours(3)), "kavita"), 0))
        app.store.saveProgress(cap1, ChapterProgress(null, StripPosition(5, 20, now.minus(Duration.ofHours(2)), "test-device"), 0))
        app.store.setReadingState(work, ReadingState.READING)
        app.store.settleResume(cap2, localMoved = true, before = null)
    }

    // 30 s, as in LibraryAppTest: the first screen of a run is slow on a 2-core CI runner.
    private fun waitFor(text: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(description: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(text: String, timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    private fun tap(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
        compose.onNode(matcher).performClick()
    }

    private fun tapText(label: String) = tap(hasText(label))

    private fun optionCard(sideRes: Int): SemanticsMatcher =
        hasText(app.getString(sideRes), substring = true) and isSelectable()

    private fun pressBack() = compose.runOnUiThread {
        // ModalBottomSheet runs inside its own ComponentDialog window, which receives Back before the Activity.
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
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

    private fun showReaderControls() {
        val label = app.getString(R.string.reader_show_controls)
        compose.onNode(
            SemanticsMatcher("has the action '$label'") {
                it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == label
            },
        ).performSemanticsAction(SemanticsActions.OnClick)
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

    private data class ReadableArrivedConflict(
        val workId: String,
        val localChapterId: String,
        val remoteChapterId: String,
    )

    /**
     * Kavita work whose Arrived list shows both disputed chapters (Cap. 2 here, Cap. 3 on Kavita)
     * plus a third chapter outside the dispute (Cap. 4), with in-memory CBZ downloads so the reader opens.
     */
    private fun setupReadableArrivedConflict(cacheName: String): ReadableArrivedConflict {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val pagesByRemoteId = mapOf("91" to 20, "92" to 20, "93" to 40, "94" to 30)
        val client = object : KavitaClient() {
            // Failing the library listing leaves the pre-imported work untouched on start.
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            // Offline progress check lets the chosen chapter open without triggering a same-chapter conflict.
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                throw IOException("No network")

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 30)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 2.cbz", 7)
        val cap3 = ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 3.cbz", 7)
        val cap4 = ImportedChapter("94", "Cap. 4", UnitKind.CHAPTER, 4.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 4.cbz", 7)
        val now = Instant.now()
        // First import sets the zero mark with Cap. 1; the second brings Cap. 2, Cap. 3 and Cap. 4 into Arrived.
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
        val localAt = now.minus(Duration.ofHours(1))
        val remoteAt = now.minus(Duration.ofHours(3))
        app.store.saveProgress(cap2Id, ChapterProgress(null, StripPosition(5, 20, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(cap2Id)
        app.store.adoptRemote(cap3Id, 19, 40, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(cap3Id, localMoved = true, before = before)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        waitFor(app.getString(R.string.nav_home))
        compose.onNodeWithText(app.getString(R.string.nav_home)).performClick()
        waitFor(app.getString(R.string.conflict_where_to_continue))
        return ReadableArrivedConflict(workId, cap2Id, cap3Id)
    }

    private fun tapArrivedChapter(workId: String, chapterName: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("arrived-$workId")
        compose.onNode(hasContentDescription(app.getString(R.string.home_arrived_show, "Gantz"))).performClick()
        waitForDescription(app.getString(R.string.home_arrived_hide, "Gantz"))
        val chapterRow = hasText(chapterName) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()
    }

    private data class ArrivedConflict(
        val folder: FolderInMemory,
        val workId: String,
        val localChapterId: String,
        val remoteChapterId: String,
    )

    /**
     * Gantz with Cap. 1 from the zero mark and Cap. 2 and Cap. 3 arrived later: Cap. 2 read partly
     * here and Cap. 3 read partly on Kavita, so both disputed chapters show under Home's Arrived.
     */
    private fun arrivedCrossingChapters(): ArrivedConflict {
        val arrivedFolder = FolderInMemory(app, listOf("Gantz")).apply {
            moreChapters = mapOf("Gantz" to listOf("Cap. 2.cbz", "Cap. 3.cbz"))
        }
        val cap1 = "Comics/Gantz/Cap. 1.cbz"
        val cap2 = "Comics/Gantz/Cap. 2.cbz"
        val cap3 = "Comics/Gantz/Cap. 3.cbz"
        val now = Instant.now()
        app.store.importLocal(
            arrivedFolder.tree.toString(),
            FolderConvention.read(listOf(cap1)),
            mapOf(cap1 to FileStamp(10, 1)),
            at = now.minus(Duration.ofDays(3)),
        )
        val workId = app.store.works().single().id
        app.store.setReadingState(workId, ReadingState.READING)
        val all = listOf(cap1, cap2, cap3)
        app.store.importLocal(
            arrivedFolder.tree.toString(),
            FolderConvention.read(all),
            all.associateWith { FileStamp(10, 1) },
            at = now.minus(Duration.ofHours(2)),
        )
        val (_, cap2Id, cap3Id) = app.store.chapters(workId).map { it.id }
        app.store.saveProgress(cap3Id, ChapterProgress(null, StripPosition(8, 20, now.minus(Duration.ofHours(3)), "kavita"), 0))
        app.store.saveProgress(cap2Id, ChapterProgress(null, StripPosition(5, 20, now.minus(Duration.ofHours(1)), "test-device"), 0))
        app.store.settleResume(cap3Id, localMoved = true, before = null)
        return ArrivedConflict(arrivedFolder, workId, cap2Id, cap3Id)
    }

    private fun openArrivedChapterAndExpectConflict(chapterName: String) {
        val setup = arrivedCrossingChapters()
        compose.setContent { LibraryApp(app.store, setup.folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        waitFor(app.getString(R.string.nav_home))
        compose.onNodeWithText(app.getString(R.string.nav_home)).performClick()
        waitFor(app.getString(R.string.conflict_where_to_continue))

        compose.onNode(hasScrollToIndexAction()).performScrollToKey("arrived-${setup.workId}")
        compose.onNode(hasContentDescription(app.getString(R.string.home_arrived_show, "Gantz"))).performClick()
        waitFor(chapterName)
        compose.onNode(hasText(chapterName) and hasClickAction()).performClick()

        waitFor(app.getString(R.string.conflict_title), timeoutMs = 5_000)
        compose.onNodeWithText(app.getString(R.string.reader_opening)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_missing)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_failed)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_download_failed)).assertDoesNotExist()

        val herePlace = app.getString(R.string.conflict_chapter_position, "Cap. 2", app.getString(R.string.position_page, 6, 20))
        val kavitaPlace = app.getString(R.string.conflict_chapter_position, "Cap. 3", app.getString(R.string.position_page, 9, 20))
        compose.onNode(hasText(app.getString(R.string.conflict_side_here), substring = true) and isSelectable())
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
        compose.onNode(hasText(app.getString(R.string.conflict_side_kavita), substring = true) and isSelectable())
            .assertIsNotSelected()
            .assert(hasText(kavitaPlace, substring = true))
        compose.onNodeWithText(app.getString(R.string.conflict_choose_position)).assertIsNotEnabled()

        tap(hasText(app.getString(R.string.conflict_decide_later)))
        waitUntilGone(app.getString(R.string.conflict_decide_later))
        compose.onNodeWithText(app.getString(R.string.reader_opening)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_missing)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_failed)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.reader_download_failed)).assertDoesNotExist()
        assertEquals(setup.localChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId })
    }

    @Test
    fun `dado um conflito entre dois capítulos, quando toco Onde continuar no cartão do Início, então a folha mostra as duas posições`() {
        crossingChapters()
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        waitFor(app.getString(R.string.nav_home))
        compose.onNodeWithText(app.getString(R.string.nav_home)).performClick()
        val whereToContinue = app.getString(R.string.conflict_where_to_continue)
        waitFor(whereToContinue)

        compose.onNode(hasText(whereToContinue) and hasClickAction()).performClick()

        waitFor(app.getString(R.string.conflict_title))
        val herePlace = app.getString(R.string.conflict_chapter_position, "Cap. 1", app.getString(R.string.position_page, 6, 20))
        val kavitaPlace = app.getString(R.string.conflict_chapter_position, "Cap. 2", app.getString(R.string.position_page, 9, 20))
        compose.onNode(hasText(app.getString(R.string.conflict_side_here), substring = true) and isSelectable())
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
        compose.onNode(hasText(app.getString(R.string.conflict_side_kavita), substring = true) and isSelectable())
            .assertIsNotSelected()
            .assert(hasText(kavitaPlace, substring = true))
        compose.onNodeWithText(app.getString(R.string.conflict_choose_position)).assertIsNotEnabled()
    }

    // Slice 8, step 7: tapping either disputed chapter under Home's Arrived opens the conflict sheet before the reader.

    @Test
    fun `dado um conflito entre dois capítulos, quando toco no capítulo deste aparelho no Chegou do Início, então abre a folha do conflito antes do leitor e Decidir depois mantém o conflito`() {
        openArrivedChapterAndExpectConflict("Cap. 2")
    }

    @Test
    fun `dado um conflito entre dois capítulos, quando toco no capítulo do Kavita no Chegou do Início, então abre a folha do conflito antes do leitor e Decidir depois mantém o conflito`() {
        openArrivedChapterAndExpectConflict("Cap. 3")
    }

    @Test
    fun `dado um conflito entre dois capítulos, quando toco num terceiro capítulo fora da disputa no Chegou do Início, então o leitor abre direto nele e ao voltar o conflito continua em Onde continuar`() {
        val setup = setupReadableArrivedConflict("home-conflict-third-chapter")

        tapArrivedChapter(setup.workId, "Cap. 4")

        waitForDescription(app.getString(R.string.reader_page_label, 1, 30))
        compose.onNodeWithText(app.getString(R.string.conflict_title)).assertDoesNotExist()
        showReaderControls()
        waitFor("Gantz · Cap. 4", timeoutMs = 5_000)

        pressBack()

        waitUntilGone("Gantz · Cap. 4")
        waitFor(app.getString(R.string.nav_home), timeoutMs = 5_000)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(app.getString(R.string.conflict_where_to_continue)))
        compose.onNodeWithText(app.getString(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(setup.localChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId })

        compose.goToLibrary(app)
        waitFor(app.getString(R.string.section_comics))
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText("Gantz"))
        compose.onNodeWithText("Gantz").performClick()
        waitFor(app.getString(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        compose.onNodeWithText(app.getString(R.string.conflict_where_to_continue)).assertIsDisplayed()
    }

    @Test
    fun `dado um conflito entre dois capítulos, quando toco no capítulo deste aparelho no Chegou do Início e escolho No Kavita, então o leitor abre no capítulo do Kavita com o aviso de Desfazer`() {
        val setup = setupReadableArrivedConflict("home-conflict-tap-choose-kavita")

        tapArrivedChapter(setup.workId, "Cap. 2")

        waitFor(app.getString(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(app.getString(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(app.getString(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId }
        waitUntilGone(app.getString(R.string.conflict_continue_here))
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT })
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.localChapterId && it.page == 5 })

        waitForDescription(app.getString(R.string.reader_page_label, 20, 40))
        val remotePlace = app.getString(R.string.conflict_chapter_position, "Cap. 3", app.getString(R.string.position_page, 20, 40))
        val notice = app.getString(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        showReaderControls()
        waitFor("Gantz · Cap. 3", timeoutMs = 5_000)
    }

    @Test
    fun `dado um conflito entre dois capítulos, quando toco no capítulo do Kavita no Chegou do Início e escolho Neste aparelho, então o leitor abre no capítulo deste aparelho com o aviso de Desfazer`() {
        val setup = setupReadableArrivedConflict("home-conflict-tap-choose-here")

        tapArrivedChapter(setup.workId, "Cap. 3")

        waitFor(app.getString(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(app.getString(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(app.getString(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.alternatives(setup.workId).none { it.reason == LibraryStore.CONFLICT } }
        waitUntilGone(app.getString(R.string.conflict_continue_here))
        assertEquals(setup.localChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.remoteChapterId && it.page == 19 })

        waitForDescription(app.getString(R.string.reader_page_label, 6, 20))
        val herePlace = app.getString(R.string.conflict_chapter_position, "Cap. 2", app.getString(R.string.position_page, 6, 20))
        val notice = app.getString(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        showReaderControls()
        waitFor("Gantz · Cap. 2", timeoutMs = 5_000)
    }
}
