package app.kamayoq.android

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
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
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStopWatchingFolderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val at = Instant.parse("2026-12-16T12:00:00Z")
    private val halfway = ChapterProgress(null, StripPosition(12, 40, at, "phone-a"), 0)

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    private fun openTab(label: Int) {
        val matcher = hasText(app.getString(label)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
    }

    private fun scrollTo(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
    }

    private fun addKavitaWork(title: String = "Kaiju No. 8") {
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita("server-1", listOf(ImportedWork("12", title, WorkType.COMICS, null, 2, listOf(chapter))))
    }

    @Test
    fun `dado uma pasta escolhida com permissão guardada, quando esqueço a pasta, então o app solta a permissão e não lembra mais dela`() {
        val folder = ChosenFolder(app)
        val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AKamayoq")
        folder.choose(tree)
        assertEquals(tree, folder.saved())
        assertTrue(folder.canRead(tree))
        assertTrue(app.contentResolver.persistedUriPermissions.any { it.uri == tree })

        folder.forget()

        assertNull(folder.saved())
        assertFalse(folder.canRead(tree))
        assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == tree })
    }

    @Test
    fun `dado Ajustes, então Deixar de acompanhar a pasta só aparece quando há pasta escolhida e com alvo de ao menos 48 dp`() {
        var hasFolder by mutableStateOf(false)
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = hasFolder,
                    folderReadable = hasFolder,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    folderName = "Kamayoq".takeIf { hasFolder },
                )
            }
        }

        compose.onNodeWithText(app.getString(R.string.settings_folder_none)).assertExists()
        compose.onNodeWithText(app.getString(R.string.folder_stop_watching)).assertDoesNotExist()

        hasFolder = true
        compose.waitForIdle()

        val action = hasText(app.getString(R.string.folder_stop_watching)) and hasClickAction()
        scrollTo(action)
        compose.onNode(action).assertExists().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `dado uma pasta escolhida com obras e progresso, quando confirmo deixar de acompanhar mantendo, então a confirmação mostra os números e a escolha desmarcada, as obras locais saem da Biblioteca e Ajustes mostra Nenhuma pasta escolhida`() {
        addKavitaWork("Kaiju No. 8")
        val folder = FolderInMemory(app, listOf("Sakamoto Days", "Gantz"))
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }
        openTab(R.string.nav_library)
        waitFor("Sakamoto Days")
        waitFor("Gantz")
        waitFor("Kaiju No. 8")
        waitUntilGone(app.getString(R.string.reading_folder))

        val sakamoto = app.store.works().single { it.title == "Sakamoto Days" }
        val sakamotoCap = app.store.chapters(sakamoto.id).single()
        app.store.saveProgress(sakamotoCap.id, halfway)
        app.store.setReadingState(sakamoto.id, ReadingState.READING)

        openTab(R.string.nav_settings)
        waitFor(app.getString(R.string.folder_stop_watching))
        val stopAction = hasText(app.getString(R.string.folder_stop_watching)) and hasClickAction()
        scrollTo(stopAction)
        compose.onNode(stopAction).assertHeightIsAtLeast(48.dp).performClick()

        waitFor(app.getString(R.string.folder_stop_watching_title))
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.folder_stop_watching_works, 2, 2), substring = true).assertExists()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.folder_stop_watching_keeps_progress_chapters, 1, 1), substring = true).assertExists()
        compose.onNodeWithText(app.getString(R.string.folder_stop_watching_files_stay), substring = true).assertExists()

        val deleteChoice = hasText(app.getString(R.string.folder_stop_watching_delete_choice)) and isToggleable()
        scrollTo(deleteChoice)
        compose.onNode(deleteChoice).assertIsOff().assertHeightIsAtLeast(48.dp)

        val confirm = hasText(app.getString(R.string.folder_stop_watching_confirm)) and hasClickAction()
        val cancel = hasText(app.getString(R.string.folder_stop_watching_cancel)) and hasClickAction()
        compose.onNode(cancel).assertHeightIsAtLeast(48.dp)
        compose.onNode(confirm).assertHeightIsAtLeast(48.dp).performClick()

        waitUntilGone(app.getString(R.string.folder_stop_watching_title))
        waitFor(app.getString(R.string.settings_folder_none))
        waitFor(app.getString(R.string.folder_stopped_watching_kept))
        compose.onNodeWithText(app.getString(R.string.undo)).assertDoesNotExist()
        waitUntilGone(app.getString(R.string.folder_stop_watching))
        assertNull(folder.saved())

        openTab(R.string.nav_library)
        waitFor("Kaiju No. 8")
        compose.onNodeWithText("Sakamoto Days").assertDoesNotExist()
        compose.onNodeWithText("Gantz").assertDoesNotExist()
        assertEquals(halfway, app.store.progress(sakamotoCap.id))
        assertEquals(ReadingState.READING, app.store.readingState(sakamoto.id).state)
    }

    @Test
    fun `dado uma pasta escolhida com obras e progresso e uma obra do Kavita, quando confirmo deixar de acompanhar marcando apagar, então o progresso local sai, a obra do Kavita fica e Ajustes mostra Nenhuma pasta escolhida`() {
        addKavitaWork("Kaiju No. 8")
        val folder = FolderInMemory(app, listOf("Sakamoto Days"))
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }
        openTab(R.string.nav_library)
        waitFor("Sakamoto Days")
        waitFor("Kaiju No. 8")
        waitUntilGone(app.getString(R.string.reading_folder))

        val sakamoto = app.store.works().single { it.title == "Sakamoto Days" }
        val sakamotoCap = app.store.chapters(sakamoto.id).single()
        app.store.saveProgress(sakamotoCap.id, halfway)
        app.store.setReadingState(sakamoto.id, ReadingState.READING)

        openTab(R.string.nav_settings)
        waitFor(app.getString(R.string.folder_stop_watching))
        val stopAction = hasText(app.getString(R.string.folder_stop_watching)) and hasClickAction()
        scrollTo(stopAction)
        compose.onNode(stopAction).performClick()

        waitFor(app.getString(R.string.folder_stop_watching_title))
        val deleteChoice = hasText(app.getString(R.string.folder_stop_watching_delete_choice)) and isToggleable()
        scrollTo(deleteChoice)
        compose.onNode(deleteChoice).performClick()
        compose.onNode(deleteChoice).assertIsOn()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.folder_stop_watching_deletes_progress_chapters, 1, 1), substring = true).assertExists()
        compose.onNodeWithText(app.getString(R.string.folder_stop_watching_files_stay), substring = true).assertExists()

        val confirmDelete = hasText(app.getString(R.string.folder_stop_watching_confirm_delete)) and hasClickAction()
        compose.onNode(confirmDelete).assertHeightIsAtLeast(48.dp).performClick()

        waitUntilGone(app.getString(R.string.folder_stop_watching_title))
        waitFor(app.getString(R.string.settings_folder_none))
        waitFor(app.getString(R.string.folder_stopped_watching_deleted))
        compose.onNodeWithText(app.getString(R.string.undo)).assertDoesNotExist()
        assertNull(folder.saved())

        openTab(R.string.nav_library)
        waitFor("Kaiju No. 8")
        compose.onNodeWithText("Sakamoto Days").assertDoesNotExist()
        assertEquals(ChapterProgress.NEVER_OPENED, app.store.progress(sakamotoCap.id))
        assertNull(app.store.readingState(sakamoto.id).state)
    }
}
