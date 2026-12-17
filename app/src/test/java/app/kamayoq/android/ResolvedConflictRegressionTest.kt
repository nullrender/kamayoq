package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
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
import app.kamayoq.data.SyncItem
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Regression: a same-chapter conflict settled as "This device" in the reader must not become an
// open cross-chapter conflict on Work or Home after reading another chapter.
@RunWith(RobolectricTestRunner::class)
class ResolvedConflictRegressionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val remoteServerAt = "2026-10-08T15:00:00"
    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localAt = Instant.parse("2026-10-10T23:14:00Z")

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(description: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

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
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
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

    private data class SameChapterWorkSetup(
        val workId: String,
        val ch1Id: String,
        val ch2Id: String,
    )

    private fun setupWorkForSameChapterConflict(cacheName: String, openWork: Boolean): SameChapterWorkSetup {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val serverPages = ConcurrentHashMap(mapOf(90 to 0, 91 to 12, 92 to 0))
        val pagesByRemoteId = mapOf("90" to 20, "91" to 40, "92" to 30)
        val client = object : KavitaClient() {
            // Failing the library listing leaves the pre-imported work and its arrivals untouched.
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                RemoteProgress(serverPages[chapterId] ?: 0, if (chapterId == 91) remoteServerAt else null)

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                serverPages[item.remoteId] = page
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 30)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val cap0 = ImportedChapter("90", "Cap. 0", UnitKind.CHAPTER, 0.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 0.cbz", 7)
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 2.cbz", 7)
        val now = Instant.now()
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(cap0))),
            at = now.minus(Duration.ofDays(3)),
        )
        val workId = app.store.works().single { it.title == "Obra dividida" }.id
        app.store.setReadingState(workId, ReadingState.READING)
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(cap0, cap1, cap2))),
            at = now.minus(Duration.ofHours(2)),
        )
        val (_, ch1, ch2) = app.store.chapters(workId)
        app.store.saveProgress(ch1.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        if (openWork) {
            compose.goToLibrary(app)
            waitFor(text(R.string.section_comics))
            compose.onNode(
                hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            ).performScrollToNode(hasText("Obra dividida"))
            compose.onNodeWithText("Obra dividida").performClick()
            waitFor("Cap. 1")
        } else {
            waitFor(text(R.string.nav_home))
            compose.onNode(hasText(text(R.string.nav_home)) and isSelectable()).performClick()
            waitFor("Obra dividida")
        }
        return SameChapterWorkSetup(workId, ch1.id, ch2.id)
    }

    private fun waitForList(timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }

    private fun tapWorkChapter(chapterName: String) {
        waitForList()
        val chapterRow = hasText(chapterName) and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()
    }

    /**
     * Resolves the same-chapter conflict on Cap. 1 for "This device" in the reader, closes it,
     * then opens Cap. 2, reads to page 6 and returns to WorkScreen.
     */
    private fun resolveCap1HereThenReadCap2FromWork(setup: SameChapterWorkSetup) {
        tapWorkChapter("Cap. 1")
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        waitForDescription(text(R.string.reader_page_label, 4, 40))
        pressBack()
        waitFor(text(R.string.back), timeoutMs = 5_000)
        compose.waitUntil(10_000) { app.store.syncItem(setup.ch1Id)?.agreedPage == 3 }

        tapWorkChapter("Cap. 2")
        waitForDescription(text(R.string.reader_page_label, 1, 30))
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.waitUntil(10_000) {
            app.store.progress(setup.ch2Id).position?.strip()?.page == 5 &&
                app.store.resumeChapter(setup.workId)?.id == setup.ch2Id
        }
        pressBack()
        waitFor(text(R.string.back), timeoutMs = 5_000)
        compose.waitUntil(10_000) { app.store.syncItem(setup.ch2Id)?.agreedPage == 5 }
    }

    @Test
    fun `dado um conflito no mesmo capítulo resolvido Neste aparelho pelo leitor e depois leitura de outro capítulo, então a Obra não mostra Onde continuar, mantém a posição do Kavita só em Outra posição com Usar e abre os capítulos direto no leitor`() {
        val setup = setupWorkForSameChapterConflict("regression-resolved-work", openWork = true)

        resolveCap1HereThenReadCap2FromWork(setup)

        // Wait until WorkScreen finishes loading alternatives: either the bogus conflict button or
        // the settled "Other position · Use" row must appear once alternatives are loaded.
        waitForList()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text(R.string.conflict_where_to_continue))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text(R.string.other_position_use))).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.continue_reading, "Cap. 2")).assertIsDisplayed()
        val rejectedLine = text(
            R.string.other_position_dated,
            "Cap. 1",
            text(R.string.position_page, 13, 40),
            conflictDateText(remoteAt),
        )
        compose.onNodeWithText(rejectedLine).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.other_position_use)) and hasClickAction()).assertIsDisplayed()

        tapWorkChapter("Cap. 1")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.reader_page_label, 4, 40))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text(R.string.conflict_title))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 4, 40)).assertExists()
        pressBack()
        waitFor(text(R.string.back), timeoutMs = 5_000)

        tapWorkChapter("Cap. 2")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.reader_page_label, 6, 30))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text(R.string.conflict_title))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 6, 30)).assertExists()
    }

    @Test
    fun `dado um conflito no mesmo capítulo resolvido Neste aparelho pelo leitor e depois leitura de outro capítulo, então o cartão do Início não mostra Onde continuar e abre o leitor direto`() {
        val setup = setupWorkForSameChapterConflict("regression-resolved-home-card", openWork = true)

        resolveCap1HereThenReadCap2FromWork(setup)

        pressBack()
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)
        compose.onNode(hasText(text(R.string.nav_home)) and isSelectable()).performClick()
        val homeContinueCap2 = text(R.string.home_continue, "Cap. 2")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text(R.string.conflict_where_to_continue))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(homeContinueCap2)).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
        compose.onNode(hasText(homeContinueCap2) and hasClickAction()).assertIsDisplayed()

        compose.onNode(hasText(homeContinueCap2) and hasClickAction()).performClick()
        waitForDescription(text(R.string.reader_page_label, 6, 30))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
    }

    @Test
    fun `dado um conflito no mesmo capítulo resolvido Neste aparelho pelo leitor a partir de Chegou e depois leitura de outro capítulo, então o Início não mostra Onde continuar e tocar nos capítulos em Chegou abre o leitor direto`() {
        val setup = setupWorkForSameChapterConflict("regression-resolved-home-arrived", openWork = false)

        compose.onNode(hasScrollToIndexAction()).performScrollToKey("arrived-${setup.workId}")
        compose.onNode(hasContentDescription(text(R.string.home_arrived_show, "Obra dividida"))).performClick()
        waitForDescription(text(R.string.home_arrived_hide, "Obra dividida"))

        val cap1Row = hasText("Cap. 1") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(cap1Row)
        compose.onNode(cap1Row).performClick()
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))
        waitForDescription(text(R.string.reader_page_label, 4, 40))
        pressBack()
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)
        compose.waitUntil(10_000) { app.store.syncItem(setup.ch1Id)?.agreedPage == 3 }

        waitForList()
        val cap2Row = hasText("Cap. 2") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(cap2Row)
        compose.onNode(cap2Row).performClick()
        waitForDescription(text(R.string.reader_page_label, 1, 30))
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.waitUntil(10_000) {
            app.store.progress(setup.ch2Id).position?.strip()?.page == 5 &&
                app.store.resumeChapter(setup.workId)?.id == setup.ch2Id
        }
        pressBack()
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)
        compose.waitUntil(10_000) { app.store.syncItem(setup.ch2Id)?.agreedPage == 5 }

        waitForList()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("continue")
        val homeContinueCap2 = text(R.string.home_continue, "Cap. 2")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text(R.string.conflict_where_to_continue))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(homeContinueCap2)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
        compose.onNode(hasText(homeContinueCap2) and hasClickAction()).assertIsDisplayed()

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(cap1Row)
        compose.onNode(cap1Row).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.reader_page_label, 4, 40))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text(R.string.conflict_title))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 4, 40)).assertExists()
        pressBack()
        waitFor(text(R.string.nav_home), timeoutMs = 5_000)

        waitForList()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(cap2Row)
        compose.onNode(cap2Row).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(text(R.string.reader_page_label, 6, 30))).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text(R.string.conflict_title))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.reader_page_label, 6, 30)).assertExists()
    }
}
