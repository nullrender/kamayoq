package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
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
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.ReadingFont
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.core.reader.TextSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Slice 7, item 4: Settings › Reading opens each reader's own panel for all works, without work-only controls.
@RunWith(RobolectricTestRunner::class)
class SettingsReadingTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val source = "content://test/tree/primary%3AKamayoq"

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    private fun openSettings() {
        val matcher = hasText(text(R.string.nav_settings)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
        waitFor(text(R.string.settings_title))
    }

    private fun scrollTo(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            val lists = compose.onAllNodes(hasScrollToIndexAction())
            if (lists.fetchSemanticsNodes().isNotEmpty()) {
                lists[0].performScrollToNode(matcher)
            }
        }
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
    }

    private fun pressBack() = compose.runOnUiThread {
        // ModalBottomSheet runs inside its own ComponentDialog window, which receives Back before the Activity.
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
    }

    private fun importWorks(vararg paths: String) {
        app.store.importLocal(source, FolderConvention.read(paths.toList()), paths.associateWith { FileStamp(10, 1) })
    }

    private fun workId(title: String): String = app.store.works().single { it.title == title }.id

    // SettingsScreen: Reading group with both rows, current values, accessible targets and callbacks.

    @Test
    fun `dado Ajustes com padrões de leitura intocados, então mostra o grupo Leitura com Leitor de texto e Leitor de imagens, valores atuais, alvos acessíveis e retornos`() {
        var textOpened = false
        var imageOpened = false
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = false,
                    folderReadable = false,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    textLook = TextLookChoices.NONE,
                    imageMode = ImageModeChoice.AUTOMATIC,
                    onOpenTextSettings = { textOpened = true },
                    onOpenImageSettings = { imageOpened = true },
                )
            }
        }

        val heading = hasText(text(R.string.settings_reading))
        scrollTo(heading)
        compose.onNode(heading).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val expectedTextSummary = text(R.string.settings_text_reader_summary, "Literata", 18, text(R.string.reader_theme_automatic))
        val textRow = hasText(text(R.string.settings_text_reader)) and hasClickAction()
        scrollTo(textRow)
        compose.onNode(textRow).assertHeightIsAtLeast(44.dp).performClick()
        compose.onNodeWithText(expectedTextSummary).assertExists()
        assertTrue(textOpened)

        val expectedImageSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_automatic))
        val imageRow = hasText(text(R.string.settings_image_reader)) and hasClickAction()
        scrollTo(imageRow)
        compose.onNode(imageRow).assertHeightIsAtLeast(44.dp).performClick()
        compose.onNodeWithText(expectedImageSummary).assertExists()
        assertTrue(imageOpened)
    }

    @Test
    fun `dado Ajustes com padrões gerais mudados, então as linhas de Leitura mostram os valores atuais`() {
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = false,
                    folderReadable = false,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    textLook = TextLookChoices(font = ReadingFont.GARAMOND, size = 20, theme = PageTheme.SEPIA),
                    imageMode = ImageModeChoice.PAGES_RIGHT_TO_LEFT,
                )
            }
        }

        val expectedTextSummary = text(R.string.settings_text_reader_summary, "EB Garamond", 20, text(R.string.reader_theme_sepia))
        val expectedImageSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_rtl))
        scrollTo(hasText(expectedTextSummary))
        compose.onNodeWithText(expectedTextSummary).assertExists()
        scrollTo(hasText(expectedImageSummary))
        compose.onNodeWithText(expectedImageSummary).assertExists()
    }

    // Reader panels opened without an open work: general-only mode, no scope selector, no per-work Mode.

    @Test
    fun `dado o painel de texto aberto sem obra, então não mostra o seletor de alcance nem Modo na aba Aparência e edita só os padrões gerais`() {
        var settings by mutableStateOf(TextSettings.DEFAULT)
        compose.setContent {
            KamayoqTheme {
                TextSettingsContent(
                    settings = settings,
                    onSettings = { settings = it },
                    systemDark = true,
                    generalOnly = true,
                )
            }
        }

        compose.onNodeWithText(text(R.string.reader_panel_title)).assertExists()
        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_all), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_note_all)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_note_general_only)).assertExists()

        compose.onNodeWithContentDescription("EB Garamond").performClick()
        compose.onNodeWithContentDescription(text(R.string.reader_size_up)).performClick()

        assertEquals(ReadingFont.GARAMOND, settings.general.font)
        assertEquals(19, settings.general.size)
        assertNull(settings.own)

        compose.onNodeWithText(text(R.string.reader_tab_look)).performClick()
        compose.onNodeWithText(text(R.string.reader_mode)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_scroll), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_pages), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_default_books)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_default_novels)).assertDoesNotExist()

        scrollTo(hasContentDescription(text(R.string.reader_theme_sepia)))
        compose.onNodeWithContentDescription(text(R.string.reader_theme_sepia)).performClick()
        assertEquals(PageTheme.SEPIA, settings.general.theme)
        assertNull(settings.own)

        scrollTo(hasContentDescription(text(R.string.reader_restore_all_description)))
        compose.onNodeWithContentDescription(text(R.string.reader_restore_all_description)).performClick()
        assertEquals(TextLookChoices.NONE, settings.general)
        compose.onNodeWithText(text(R.string.reader_restored_general_only)).assertExists()
    }

    @Test
    fun `dado a folha de imagens aberta sem obra, então não mostra o seletor de alcance, edita o modo geral e Restaurar os padrões gerais volta ao Automático`() {
        var settings by mutableStateOf(ImageModeSettings(ImageModeChoice.AUTOMATIC, own = null, detected = ImageMode.STRIP))
        compose.setContent {
            KamayoqTheme {
                ImageSettingsContent(settings = settings, generalOnly = true) { settings = it }
            }
        }

        compose.onNodeWithText(text(R.string.reader_settings_description)).assertExists()
        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_scope_all), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_restore_work)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_note_all)).assertExists()
        compose.onNodeWithText(text(R.string.reader_mode)).assertExists()

        compose.onNodeWithText(text(R.string.reader_image_mode_rtl)).performClick()
        assertEquals(ImageModeChoice.PAGES_RIGHT_TO_LEFT, settings.general)
        assertNull(settings.own)

        compose.onNodeWithText(text(R.string.reader_restore_general_defaults)).performClick()
        assertEquals(ImageModeChoice.AUTOMATIC, settings.general)
        assertNull(settings.own)
    }

    // End-to-end through LibraryApp and the real SQLite store (text_look_general and image_look_general).

    @Test
    fun `dado Ajustes no app com uma obra de texto sem ajuste próprio e outra com ajuste próprio, quando mudo a letra no painel, então grava em text_look_general, a sem ajuste próprio abre com ela, a com ajuste próprio não muda e Voltar fecha mantendo Ajustes`() {
        importWorks("Books/Dom Casmurro/Vol. 1.epub", "Books/Memórias Póstumas/Vol. 1.epub")
        val withoutOwn = workId("Dom Casmurro")
        val withOwn = workId("Memórias Póstumas")
        app.store.saveTextSettings(
            withOwn,
            TextSettings(
                general = TextLookChoices.NONE,
                own = TextLookChoices(font = ReadingFont.ATKINSON, size = 22),
            ),
        )
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        val initialSummary = text(R.string.settings_text_reader_summary, "Literata", 18, text(R.string.reader_theme_automatic))
        waitFor(initialSummary)

        val textRow = hasText(text(R.string.settings_text_reader)) and hasClickAction()
        scrollTo(textRow)
        compose.onNode(textRow).performClick()

        waitFor(text(R.string.reader_panel_title))
        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("EB Garamond").performClick()
        compose.onNodeWithContentDescription(text(R.string.reader_size_up)).performClick()
        compose.onNodeWithText(text(R.string.reader_tab_look)).performClick()
        compose.onNodeWithText(text(R.string.reader_mode)).assertDoesNotExist()
        scrollTo(hasContentDescription(text(R.string.reader_theme_sepia)))
        compose.onNodeWithContentDescription(text(R.string.reader_theme_sepia)).performClick()

        compose.waitUntil(10_000) {
            val saved = app.store.textSettings(withoutOwn).general
            saved.font == ReadingFont.GARAMOND && saved.size == 19 && saved.theme == PageTheme.SEPIA
        }
        val general = app.store.generalTextLook()
        assertEquals(ReadingFont.GARAMOND, general.font)
        assertEquals(19, general.size)
        assertEquals(PageTheme.SEPIA, general.theme)

        val openedWithoutOwn = app.store.textSettings(withoutOwn)
        assertNull(openedWithoutOwn.own)
        assertEquals(ReadingFont.GARAMOND, openedWithoutOwn.effective().font)
        assertEquals(19, openedWithoutOwn.effective().size)
        assertEquals(PageTheme.SEPIA, openedWithoutOwn.effective().theme)

        val openedWithOwn = app.store.textSettings(withOwn)
        assertEquals(ReadingFont.ATKINSON, openedWithOwn.effective().font)
        assertEquals(22, openedWithOwn.effective().size)
        assertEquals(PageTheme.SEPIA, openedWithOwn.effective().theme)

        pressBack()
        waitUntilGone(text(R.string.reader_panel_title))
        // The tab below is also called Settings: the screen's own title is the heading.
        compose.onNode(hasText(text(R.string.settings_title)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        compose.onNode(hasText(text(R.string.nav_settings)) and isSelectable()).assertIsSelected()
        val updatedSummary = text(R.string.settings_text_reader_summary, "EB Garamond", 19, text(R.string.reader_theme_sepia))
        scrollTo(hasText(updatedSummary))
        compose.onNodeWithText(updatedSummary).assertExists()
    }

    @Test
    fun `dado padrões gerais de texto mudados no app, quando abro Leitor de texto em Ajustes e toco em Restaurar os padrões gerais, então text_look_general limpa, a obra sem ajuste próprio volta ao padrão e a com ajuste próprio mantém o seu`() {
        importWorks("Books/Dom Casmurro/Vol. 1.epub", "Books/Memórias Póstumas/Vol. 1.epub")
        val withoutOwn = workId("Dom Casmurro")
        val withOwn = workId("Memórias Póstumas")
        app.store.saveTextSettings(
            withOwn,
            TextSettings(
                general = TextLookChoices(font = ReadingFont.PLEX, size = 21, theme = PageTheme.DARK),
                own = TextLookChoices(font = ReadingFont.ATKINSON),
            ),
        )
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        val savedSummary = text(R.string.settings_text_reader_summary, "IBM Plex Serif", 21, text(R.string.reader_theme_dark))
        waitFor(savedSummary)

        val textRow = hasText(text(R.string.settings_text_reader)) and hasClickAction()
        scrollTo(textRow)
        compose.onNode(textRow).performClick()
        waitFor(text(R.string.reader_panel_title))

        compose.onNodeWithContentDescription(text(R.string.reader_restore_all_description)).performClick()

        compose.waitUntil(10_000) { app.store.textSettings(withoutOwn).general == TextLookChoices.NONE }
        assertEquals(TextLookChoices.NONE, app.store.generalTextLook())
        assertEquals(ReadingFont.LITERATA, app.store.textSettings(withoutOwn).effective().font)
        assertEquals(18, app.store.textSettings(withoutOwn).effective().size)
        assertEquals(PageTheme.AUTO, app.store.textSettings(withoutOwn).effective().theme)
        assertEquals(ReadingFont.ATKINSON, app.store.textSettings(withOwn).effective().font)

        pressBack()
        waitUntilGone(text(R.string.reader_panel_title))
        val defaultSummary = text(R.string.settings_text_reader_summary, "Literata", 18, text(R.string.reader_theme_automatic))
        scrollTo(hasText(defaultSummary))
        compose.onNodeWithText(defaultSummary).assertExists()
    }

    @Test
    fun `dado Ajustes no app com uma obra de imagem sem modo próprio e outra com modo próprio, quando mudo o modo no painel, então grava em image_look_general, a sem modo próprio abre com ele, a com modo próprio não muda e Voltar fecha mantendo Ajustes`() {
        importWorks("Comics/Sakamoto Days/Cap. 1.cbz", "Comics/Gantz/Cap. 1.cbz")
        val withoutOwn = workId("Sakamoto Days")
        val withOwn = workId("Gantz")
        app.store.saveImageMode(
            withOwn,
            ImageModeSettings(
                general = ImageModeChoice.AUTOMATIC,
                own = ImageModeChoice.STRIP,
                detected = ImageMode.PAGES_RIGHT_TO_LEFT,
            ),
        )
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        val initialSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_automatic))
        waitFor(initialSummary)

        val imageRow = hasText(text(R.string.settings_image_reader)) and hasClickAction()
        scrollTo(imageRow)
        compose.onNode(imageRow).performClick()

        waitFor(text(R.string.reader_image_note_all))
        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.reader_image_mode_ltr)).performClick()

        compose.waitUntil(10_000) {
            app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT).general == ImageModeChoice.PAGES_LEFT_TO_RIGHT
        }
        assertEquals(ImageModeChoice.PAGES_LEFT_TO_RIGHT, app.store.generalImageMode())

        val openedWithoutOwn = app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT)
        assertNull(openedWithoutOwn.own)
        assertEquals(ImageMode.PAGES_LEFT_TO_RIGHT, openedWithoutOwn.effective)

        val openedWithOwn = app.store.imageMode(withOwn, ImageMode.PAGES_RIGHT_TO_LEFT)
        assertEquals(ImageModeChoice.STRIP, openedWithOwn.own)
        assertEquals(ImageMode.STRIP, openedWithOwn.effective)

        pressBack()
        waitUntilGone(text(R.string.reader_image_note_all))
        // The tab below is also called Settings: the screen's own title is the heading.
        compose.onNode(hasText(text(R.string.settings_title)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        compose.onNode(hasText(text(R.string.nav_settings)) and isSelectable()).assertIsSelected()
        val updatedSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_ltr))
        scrollTo(hasText(updatedSummary))
        compose.onNodeWithText(updatedSummary).assertExists()
    }

    @Test
    fun `dado o modo geral de imagens mudado no app, quando abro Leitor de imagens em Ajustes e toco em Restaurar os padrões gerais, então image_look_general volta ao Automático e a obra com modo próprio mantém o seu`() {
        importWorks("Comics/Sakamoto Days/Cap. 1.cbz", "Comics/Gantz/Cap. 1.cbz")
        val withoutOwn = workId("Sakamoto Days")
        val withOwn = workId("Gantz")
        app.store.saveImageMode(
            withOwn,
            ImageModeSettings(
                general = ImageModeChoice.PAGES_LEFT_TO_RIGHT,
                own = ImageModeChoice.STRIP,
                detected = ImageMode.PAGES_RIGHT_TO_LEFT,
            ),
        )
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        val savedSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_ltr))
        waitFor(savedSummary)

        val imageRow = hasText(text(R.string.settings_image_reader)) and hasClickAction()
        scrollTo(imageRow)
        compose.onNode(imageRow).performClick()
        waitFor(text(R.string.reader_restore_general_defaults))

        compose.onNodeWithText(text(R.string.reader_restore_general_defaults)).performClick()

        compose.waitUntil(10_000) {
            app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT).general == ImageModeChoice.AUTOMATIC
        }
        assertEquals(ImageModeChoice.AUTOMATIC, app.store.generalImageMode())
        assertEquals(ImageMode.PAGES_RIGHT_TO_LEFT, app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT).effective)
        assertEquals(ImageMode.STRIP, app.store.imageMode(withOwn, ImageMode.PAGES_RIGHT_TO_LEFT).effective)

        pressBack()
        waitUntilGone(text(R.string.reader_image_note_all))
        val defaultSummary = text(R.string.settings_image_reader_summary, text(R.string.reader_image_mode_automatic))
        scrollTo(hasText(defaultSummary))
        compose.onNodeWithText(defaultSummary).assertExists()
    }

    @Test
    fun `dado o app vazio sem nenhuma obra, quando mudo os padrões de texto e de imagens em Ajustes, então ficam guardados para quando as obras chegarem`() {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        val textRow = hasText(text(R.string.settings_text_reader)) and hasClickAction()
        scrollTo(textRow)
        compose.onNode(textRow).performClick()
        waitFor(text(R.string.reader_panel_title))
        compose.onNodeWithContentDescription("Atkinson Hyperlegible").performClick()
        compose.waitUntil(10_000) { app.store.generalTextLook().font == ReadingFont.ATKINSON }
        pressBack()
        waitUntilGone(text(R.string.reader_panel_title))

        val imageRow = hasText(text(R.string.settings_image_reader)) and hasClickAction()
        scrollTo(imageRow)
        compose.onNode(imageRow).performClick()
        waitFor(text(R.string.reader_image_note_all))
        compose.onNodeWithText(text(R.string.reader_image_mode_strip)).performClick()
        compose.waitUntil(10_000) { app.store.generalImageMode() == ImageModeChoice.STRIP }
        pressBack()
        waitUntilGone(text(R.string.reader_image_note_all))

        importWorks("Books/Dom Casmurro/Vol. 1.epub", "Comics/Sakamoto Days/Cap. 1.cbz")
        assertEquals(ReadingFont.ATKINSON, app.store.textSettings(workId("Dom Casmurro")).effective().font)
        assertEquals(ImageMode.STRIP, app.store.imageMode(workId("Sakamoto Days"), ImageMode.PAGES_RIGHT_TO_LEFT).effective)
    }
}
