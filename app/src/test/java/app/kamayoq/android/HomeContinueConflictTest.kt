package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.data.LibraryStore
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Slice 8, step 5: Home's Continue card shows "Where to continue?" on a cross-chapter conflict and opens the Work screen with the conflict sheet open.
@RunWith(RobolectricTestRunner::class)
class HomeContinueConflictTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val now = Instant.now()
    private val localAt = now.minus(Duration.ofHours(2))
    private val remoteAt = now.minus(Duration.ofDays(2))

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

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

    private fun pressBack() = compose.runOnUiThread {
        // ModalBottomSheet runs inside its own ComponentDialog window, which receives Back before the Activity.
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
    }

    /**
     * Imports a Kavita work with a cross-chapter conflict (Cap. 3 read here more recently, Cap. 1430
     * further ahead on Kavita) and optional extra works imported in the same batch so none is marked absent.
     */
    private fun seedCrossChapterConflict(extraWorks: List<ImportedWork> = emptyList()): Triple<String, String, String> {
        val chapters = listOf(
            ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 3.cbz", 7),
            ImportedChapter("94", "Cap. 1430", UnitKind.CHAPTER, 1430.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1430.cbz", 7),
        )
        val conflictWork = ImportedWork("12", "Release That Witch", WorkType.COMICS, null, 2, chapters)
        app.store.importKavita("server-1", listOf(conflictWork) + extraWorks, at = now.minus(Duration.ofDays(30)))
        val work = app.store.works().single { it.title == "Release That Witch" }
        val (ch3, ch1430) = app.store.chapters(work.id)
        app.store.saveProgress(ch3.id, ChapterProgress(null, StripPosition(4, 20, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(ch3.id)
        app.store.adoptRemote(ch1430.id, 19, 40, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(ch1430.id, localMoved = true, before = before)
        return Triple(work.id, ch3.id, ch1430.id)
    }

    private fun showHome() {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        waitFor(text(R.string.home_continue_title))
    }

    private fun assertConflictSheetOpen() {
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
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
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.conflict_decide_later)).assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun `dado uma obra com conflito entre capítulos no Continuar lendo, quando abro o Início, então o botão do cartão diz Onde continuar em vez de Continuar`() {
        seedCrossChapterConflict()
        showHome()
        waitFor("Release That Witch")

        val whereToContinue = text(R.string.conflict_where_to_continue)
        compose.onNode(hasText(whereToContinue) and hasClickAction())
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText(text(R.string.home_continue, "Cap. 3")).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.home_continue, "Cap. 1430")).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.start_reading)).assertDoesNotExist()
    }

    @Test
    fun `dado o cartão do Continuar com conflito entre capítulos, quando toco em Onde continuar, então abre a Obra com a folha do conflito já aberta`() {
        val (workId, ch3Id, ch1430Id) = seedCrossChapterConflict()
        showHome()
        waitFor("Release That Witch")

        tap(hasText(text(R.string.conflict_where_to_continue)) and hasClickAction())

        assertConflictSheetOpen()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        compose.onNodeWithText(text(R.string.back)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(ch3Id, app.store.resumeChapter(workId)?.id)
        assertTrue(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id })

        pressBack()
        waitFor(text(R.string.home_continue_title))
        compose.onNode(hasText(text(R.string.conflict_where_to_continue)) and hasClickAction()).assertIsDisplayed()
    }

    @Test
    fun `dado a folha do conflito aberta pelo cartão do Início, quando escolho a posição do Kavita e volto ao Início, então o cartão volta a dizer Continuar no capítulo escolhido`() {
        val (workId, _, ch1430Id) = seedCrossChapterConflict()
        showHome()
        waitFor("Release That Witch")

        tap(hasText(text(R.string.conflict_where_to_continue)) and hasClickAction())
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)

        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(workId)?.id == ch1430Id }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertFalse(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT })

        pressBack()
        waitFor(text(R.string.home_continue_title))
        waitFor(text(R.string.home_continue, "Cap. 1430"))
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
    }

    @Test
    fun `dado uma obra com conflito entre capítulos no cartão do Início, quando toco no título da obra, então abre a Obra sem abrir a folha do conflito`() {
        seedCrossChapterConflict()
        showHome()
        waitFor("Release That Witch")
        compose.onNode(hasText(text(R.string.conflict_where_to_continue)) and hasClickAction()).assertIsDisplayed()

        compose.onNodeWithText("Release That Witch").performClick()

        waitFor(text(R.string.back))
        waitFor(text(R.string.conflict_where_to_continue))
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
    }

    @Test
    fun `dado uma obra com conflito entre capítulos na faixa horizontal do Continuar, quando toco nela, então abre a Obra com a folha do conflito já aberta`() {
        val recentChapter = ImportedChapter("201", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 1.cbz", 8)
        val recentWork = ImportedWork("20", "Sakamoto Days", WorkType.COMICS, null, 2, listOf(recentChapter))
        seedCrossChapterConflict(extraWorks = listOf(recentWork))
        val sakamoto = app.store.works().single { it.title == "Sakamoto Days" }
        val sakamotoCap1 = app.store.chapters(sakamoto.id).single()
        // More recent than the conflicted work so Sakamoto Days takes the card and the conflicted work goes to the horizontal strip.
        app.store.saveProgress(sakamotoCap1.id, ChapterProgress(null, StripPosition(5, 20, now.minus(Duration.ofMinutes(30)), "phone-a"), 0))
        showHome()
        waitFor(text(R.string.home_continue, "Cap. 1"))
        waitFor("Release That Witch")
        // The horizontal strip has no button label of its own, only cover, title and chapter.
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.home_continue, "Cap. 3")).assertDoesNotExist()

        tap(hasText("Release That Witch") and hasClickAction())

        assertConflictSheetOpen()
    }

    @Test
    fun `dado a folha do conflito aberta pelo cartão do Início e fechada com Decidir depois, quando a tela é recriada, então a folha continua fechada na Obra`() {
        seedCrossChapterConflict()
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        waitFor(text(R.string.home_continue_title))
        waitFor("Release That Witch")

        tap(hasText(text(R.string.conflict_where_to_continue)) and hasClickAction())
        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))

        restoration.emulateSavedInstanceStateRestore()

        waitFor(text(R.string.back))
        waitFor(text(R.string.conflict_where_to_continue))
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
    }
}
