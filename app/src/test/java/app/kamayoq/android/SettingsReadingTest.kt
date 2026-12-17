package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.reader.FooterContent
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.ReadingFont
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.core.reader.TextSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Settings › Reading: one entry opening a full-screen page with separate Text reader and Image
// reader sections and a live text preview, instead of the readers' bottom sheets.
@RunWith(RobolectricTestRunner::class)
class SettingsReadingTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val source = "content://test/tree/primary%3AKamayoq"

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun isHeading(): SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun inTextSection(matcher: SemanticsMatcher): SemanticsMatcher =
        matcher and hasAnyAncestor(hasTestTag(ReadingSettingsTags.TEXT_SECTION))

    private fun inImageSection(matcher: SemanticsMatcher): SemanticsMatcher =
        matcher and hasAnyAncestor(hasTestTag(ReadingSettingsTags.IMAGE_SECTION))

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(matcher: SemanticsMatcher) =
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }

    private fun openSettings() {
        val matcher = hasText(text(R.string.nav_settings)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
        waitFor(text(R.string.settings_title))
    }

    private fun openReadingPage() {
        val readingRow = hasText(text(R.string.settings_reading)) and hasClickAction()
        scrollTo(readingRow)
        compose.onNode(readingRow).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag(ReadingSettingsTags.TEXT_SECTION)).fetchSemanticsNodes().isNotEmpty()
        }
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

    private fun tap(matcher: SemanticsMatcher) {
        scrollTo(matcher)
        compose.onNode(matcher).performClick()
    }

    private fun pressBack() =
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun assertNoSheetOpen() {
        val dialog = ShadowDialog.getLatestDialog()
        assertFalse("A página de Leitura não deve abrir como folha", dialog != null && dialog.isShowing)
        compose.onNodeWithText(text(R.string.reader_panel_title)).assertDoesNotExist()
        compose.onAllNodes(hasContentDescription(text(R.string.sheet_handle)), useUnmergedTree = true).assertCountEquals(0)
    }

    private fun previewTextLayout(): TextLayoutResult {
        scrollTo(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW))
        val sampleMatcher = hasText(text(R.string.settings_reading_preview_sample), substring = true) and
            hasAnyAncestor(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW))
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(sampleMatcher, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun assertRealControl(matcher: SemanticsMatcher, role: Role) {
        scrollTo(matcher)
        compose.onNode(matcher)
            .assert(hasRole(role))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val config = compose.onNode(matcher).fetchSemanticsNode().config
        val hasTextLabel = config.getOrNull(SemanticsProperties.Text)?.any { it.text.isNotBlank() } == true
        val hasDescription = config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.isNotBlank() } == true
        assertTrue("Controle sem rótulo acessível: ${matcher.description}", hasTextLabel || hasDescription)
    }

    private fun assertSliderControl(description: String) {
        val matcher = inTextSection(
            hasContentDescription(description) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        )
        scrollTo(matcher)
        compose.onNode(matcher)
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    private fun importWorks(vararg paths: String) {
        app.store.importLocal(source, FolderConvention.read(paths.toList()), paths.associateWith { FileStamp(10, 1) })
    }

    private fun workId(title: String): String = app.store.works().single { it.title == title }.id

    // SettingsScreen: a single Reading entry showing current defaults, 48 dp target and callback.

    @Test
    fun `dado Ajustes com padrões de leitura intocados, então mostra uma entrada Leitura com os valores atuais, alvo de ao menos 48 dp e retorno para abrir a página`() {
        var readingOpened = false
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
                    onOpenReadingSettings = { readingOpened = true },
                )
            }
        }

        val readingRow = hasText(text(R.string.settings_reading)) and hasClickAction()
        scrollTo(readingRow)
        compose.onNode(readingRow)
            .assert(hasRole(Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertTrue(readingOpened)

        val expectedSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_automatic),
        )
        compose.onNodeWithText(expectedSummary).assertExists()

        // The two reader sections now live inside the Reading page, not as separate entries in Settings.
        compose.onAllNodes(hasText(text(R.string.settings_text_reader)) and hasClickAction()).assertCountEquals(0)
        compose.onAllNodes(hasText(text(R.string.settings_image_reader)) and hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun `dado Ajustes com padrões gerais mudados, então a entrada Leitura mostra os valores atuais`() {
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

        val expectedSummary = text(
            R.string.settings_reading_summary,
            "EB Garamond",
            20,
            text(R.string.reader_theme_sepia),
            text(R.string.reader_image_mode_rtl),
        )
        scrollTo(hasText(expectedSummary))
        compose.onNodeWithText(expectedSummary).assertExists()
    }

    // ReadingSettingsScreen: page structure, all existing general options in their sections, live preview and accessibility.

    @Test
    fun `dado a página Leitura aberta, então mostra título e seções como cabeçalhos, cada opção de texto na seção Leitor de texto sem alcance nem Modo de texto e edita só os padrões gerais`() {
        var textLook by mutableStateOf(TextLookChoices.NONE)
        var imageMode by mutableStateOf(ImageModeChoice.STRIP)
        compose.setContent {
            KamayoqTheme {
                ReadingSettingsScreen(
                    textLook = textLook,
                    onTextLookChange = { textLook = it },
                    imageMode = imageMode,
                    onImageModeChange = { imageMode = it },
                    systemDark = true,
                    onBack = {},
                )
            }
        }

        compose.onNode(hasText(text(R.string.settings_reading)) and isHeading()).assertExists()
        compose.onNode(hasText(text(R.string.back)) and hasClickAction()).assertExists()
        compose.onNode(inTextSection(hasText(text(R.string.settings_text_reader)) and isHeading())).assertExists()
        compose.onNode(inTextSection(hasText(text(R.string.reader_note_general_only)))).assertExists()

        // No sheet chrome, no per-work scope selector, and no per-work text reading mode.
        assertNoSheetOpen()
        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_all), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_scope_all), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_scroll), substring = true).assertDoesNotExist()
        compose.onNode(inTextSection(hasText(text(R.string.reader_mode_pages), substring = true))).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_default_books)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_mode_default_novels)).assertDoesNotExist()

        // Every existing general text option lives inside the Text reader section and updates generalTextLook.
        tap(inTextSection(hasContentDescription("EB Garamond")))
        tap(inTextSection(hasContentDescription(text(R.string.reader_size_up))))
        tap(inTextSection(hasContentDescription(text(R.string.reader_line_height_up))))
        tap(inTextSection(hasContentDescription(text(R.string.reader_paragraphs_up))))
        assertEquals(2, textLook.paragraphSpacing)
        tap(inTextSection(hasContentDescription(text(R.string.reader_margins_up))))
        tap(inTextSection(hasText(text(R.string.reader_indent), substring = true) and isToggleable()))
        tap(inTextSection(hasText(text(R.string.reader_justify), substring = true) and isToggleable()))
        tap(inTextSection(hasContentDescription(text(R.string.reader_theme_sepia))))
        tap(inTextSection(hasText(text(R.string.reader_footer_nothing), substring = true) and isSelectable()))

        assertEquals(ReadingFont.GARAMOND, textLook.font)
        assertEquals(19, textLook.size)
        assertEquals(16, textLook.lineHeight)
        assertEquals(TextSettings.MIN_INDENTLESS_SPACING, textLook.paragraphSpacing)
        assertEquals(28, textLook.margin)
        assertEquals(false, textLook.indent)
        assertEquals(true, textLook.justify)
        assertEquals(PageTheme.SEPIA, textLook.theme)
        assertEquals(FooterContent.NOTHING, textLook.footer)
        assertEquals(ImageModeChoice.STRIP, imageMode)

        tap(inTextSection(hasContentDescription(text(R.string.reader_restore_all_description))))
        assertEquals(TextLookChoices.NONE, textLook)
        assertEquals(ImageModeChoice.STRIP, imageMode)
        scrollTo(inTextSection(hasText(text(R.string.reader_restored_general_only))))
        compose.onNode(inTextSection(hasText(text(R.string.reader_restored_general_only)))).assertExists()

        val imageHeading = inImageSection(hasText(text(R.string.settings_image_reader)) and isHeading())
        scrollTo(imageHeading)
        compose.onNode(imageHeading).assertExists()
    }

    @Test
    fun `dado a página Leitura aberta, então a seção Leitor de imagens mostra as opções de modo sem alcance, edita o modo geral e restaurar volta ao Automático sem mudar o texto`() {
        var textLook by mutableStateOf(TextLookChoices(font = ReadingFont.ATKINSON, size = 21))
        var imageMode by mutableStateOf(ImageModeChoice.AUTOMATIC)
        compose.setContent {
            KamayoqTheme {
                ReadingSettingsScreen(
                    textLook = textLook,
                    onTextLookChange = { textLook = it },
                    imageMode = imageMode,
                    onImageModeChange = { imageMode = it },
                    systemDark = true,
                    onBack = {},
                )
            }
        }

        val imageHeading = inImageSection(hasText(text(R.string.settings_image_reader)) and isHeading())
        scrollTo(imageHeading)
        compose.onNode(imageHeading).assertExists()
        compose.onNode(inImageSection(hasText(text(R.string.reader_image_note_all)))).assertExists()
        compose.onNode(inImageSection(hasText(text(R.string.reader_mode)))).assertExists()

        compose.onNodeWithText(text(R.string.reader_scope)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_scope_work), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_scope_all), substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_image_restore_work)).assertDoesNotExist()

        for (modeRes in listOf(
            R.string.reader_image_mode_automatic,
            R.string.reader_image_mode_strip,
            R.string.reader_image_mode_ltr,
            R.string.reader_image_mode_rtl,
        )) {
            val choice = inImageSection(hasText(text(modeRes), substring = true) and isSelectable())
            scrollTo(choice)
            compose.onNode(choice).assertExists()
        }

        tap(inImageSection(hasText(text(R.string.reader_image_mode_rtl), substring = true) and isSelectable()))
        assertEquals(ImageModeChoice.PAGES_RIGHT_TO_LEFT, imageMode)
        assertEquals(TextLookChoices(font = ReadingFont.ATKINSON, size = 21), textLook)

        tap(inImageSection(hasContentDescription(text(R.string.reader_image_restore_all_description))))
        assertEquals(ImageModeChoice.AUTOMATIC, imageMode)
        assertEquals(TextLookChoices(font = ReadingFont.ATKINSON, size = 21), textLook)
    }

    @Test
    fun `dado a página Leitura aberta, quando mudo tamanho, tema e letra na seção Leitor de texto, então a prévia no topo da seção reflete cada mudança sem sair da página`() {
        var textLook by mutableStateOf(TextLookChoices.NONE)
        var leftPage = false
        compose.setContent {
            KamayoqTheme {
                ReadingSettingsScreen(
                    textLook = textLook,
                    onTextLookChange = { textLook = it },
                    imageMode = ImageModeChoice.AUTOMATIC,
                    onImageModeChange = {},
                    systemDark = true,
                    onBack = { leftPage = true },
                )
            }
        }

        val preview = inTextSection(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW))
        compose.onNode(preview).assertExists()
        compose.onNode(preview).assert(SemanticsMatcher.expectValue(PreviewPageThemeKey, PageTheme.AUTO))

        // The live preview sits at the top of the Text reader section, above the text controls.
        val previewBounds = compose.onNode(preview).getUnclippedBoundsInRoot()
        val fontLabelBounds = compose.onNode(inTextSection(hasText(text(R.string.reader_font)))).getUnclippedBoundsInRoot()
        assertTrue("A prévia deve aparecer no topo da seção Leitor de texto", previewBounds.top < fontLabelBounds.top)

        val initialLayout = previewTextLayout()
        val initialSize = initialLayout.layoutInput.style.fontSize
        val initialFont = initialLayout.layoutInput.style.fontFamily

        tap(inTextSection(hasContentDescription(text(R.string.reader_size_up))))
        val enlargedLayout = previewTextLayout()
        assertTrue(
            "Aumentar o tamanho deve aumentar a letra na prévia ($initialSize -> ${enlargedLayout.layoutInput.style.fontSize})",
            enlargedLayout.layoutInput.style.fontSize.value > initialSize.value,
        )

        tap(inTextSection(hasContentDescription(text(R.string.reader_theme_sepia))))
        scrollTo(preview)
        compose.onNode(preview).assert(SemanticsMatcher.expectValue(PreviewPageThemeKey, PageTheme.SEPIA))

        tap(inTextSection(hasContentDescription("EB Garamond")))
        val changedFontLayout = previewTextLayout()
        assertNotEquals(
            "Mudar a letra deve mudar a fonte na prévia",
            initialFont,
            changedFontLayout.layoutInput.style.fontFamily,
        )

        val expectedLabel = text(R.string.settings_reading_preview_label, "EB Garamond", 19, text(R.string.reader_theme_sepia))
        compose.onNode(preview).assert(hasContentDescription(expectedLabel))
        assertFalse(leftPage)
        compose.onNode(hasText(text(R.string.settings_reading)) and isHeading()).assertExists()
    }

    @Test
    fun `dado a página Leitura aberta, então a página rola e cada opção é um controle real com rótulo acessível e alvo de ao menos 48 dp`() {
        var textLook by mutableStateOf(TextLookChoices.NONE)
        var imageMode by mutableStateOf(ImageModeChoice.AUTOMATIC)
        compose.setContent {
            KamayoqTheme {
                ReadingSettingsScreen(
                    textLook = textLook,
                    onTextLookChange = { textLook = it },
                    imageMode = imageMode,
                    onImageModeChange = { imageMode = it },
                    systemDark = true,
                    onBack = {},
                )
            }
        }

        assertTrue(
            "A página Leitura precisa rolar para alcançar todas as opções com teclado e acessibilidade",
            compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty(),
        )
        assertRealControl(hasText(text(R.string.back)) and hasClickAction(), Role.Button)

        for (fontName in listOf("Literata", "EB Garamond", "IBM Plex Serif", "Atkinson Hyperlegible")) {
            assertRealControl(inTextSection(hasContentDescription(fontName)), Role.RadioButton)
        }
        for (stepRes in listOf(
            R.string.reader_size_down,
            R.string.reader_size_up,
            R.string.reader_line_height_down,
            R.string.reader_line_height_up,
            R.string.reader_paragraphs_down,
            R.string.reader_paragraphs_up,
            R.string.reader_margins_down,
            R.string.reader_margins_up,
        )) {
            assertRealControl(inTextSection(hasContentDescription(text(stepRes))), Role.Button)
        }
        for (sliderRes in listOf(
            R.string.reader_size_slider,
            R.string.reader_line_height,
            R.string.reader_paragraphs_slider,
            R.string.reader_margins_slider,
        )) {
            assertSliderControl(text(sliderRes))
        }
        for (toggleRes in listOf(R.string.reader_indent, R.string.reader_justify)) {
            assertRealControl(inTextSection(hasText(text(toggleRes), substring = true) and isToggleable()), Role.Switch)
        }
        for (themeRes in listOf(
            R.string.reader_theme_auto_description,
            R.string.reader_theme_dark,
            R.string.reader_theme_black,
            R.string.reader_theme_sepia,
            R.string.reader_theme_light,
        )) {
            assertRealControl(inTextSection(hasContentDescription(text(themeRes))), Role.RadioButton)
        }
        for (footerRes in listOf(R.string.reader_footer_all, R.string.reader_footer_progress, R.string.reader_footer_nothing)) {
            assertRealControl(inTextSection(hasText(text(footerRes), substring = true) and isSelectable()), Role.RadioButton)
        }
        assertRealControl(inTextSection(hasContentDescription(text(R.string.reader_restore_all_description))), Role.Button)

        for (modeRes in listOf(
            R.string.reader_image_mode_automatic,
            R.string.reader_image_mode_strip,
            R.string.reader_image_mode_ltr,
            R.string.reader_image_mode_rtl,
        )) {
            assertRealControl(inImageSection(hasText(text(modeRes), substring = true) and isSelectable()), Role.RadioButton)
        }
        assertRealControl(inImageSection(hasContentDescription(text(R.string.reader_image_restore_all_description))), Role.Button)

        // Scrolling reaches all the way back to the preview at the top.
        scrollTo(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW))
        compose.onNode(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW)).assertExists()
    }

    // End-to-end through LibraryApp and the real SQLite store (text_look_general and image_look_general).

    @Test
    fun `dado o app em Ajustes, quando toco em Leitura, então abre a página em tela cheia com título e seções como cabeçalhos e sem folha`() {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        openReadingPage()

        assertNoSheetOpen()
        // Full-screen page: the bottom navigation bar is not shown while inside Reading settings.
        compose.onAllNodes(hasText(text(R.string.nav_settings)) and isSelectable()).assertCountEquals(0)
        compose.onNode(hasText(text(R.string.settings_reading)) and isHeading()).assertExists()
        compose.onNode(inTextSection(hasText(text(R.string.settings_text_reader)) and isHeading())).assertExists()
        val imageHeading = inImageSection(hasText(text(R.string.settings_image_reader)) and isHeading())
        scrollTo(imageHeading)
        compose.onNode(imageHeading).assertExists()

        // The top Back button closes the Reading page and returns to Settings.
        compose.onNode(hasText(text(R.string.back)) and hasClickAction()).performClick()
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))
        compose.onNode(hasText(text(R.string.settings_title)) and isHeading()).assertExists()
        compose.onNode(hasText(text(R.string.nav_settings)) and isSelectable()).assertIsSelected()
    }

    @Test
    fun `dado Ajustes no app com uma obra de texto sem ajuste próprio e outra com ajuste próprio, quando mudo opções de texto na página Leitura, então grava em text_look_general, a sem ajuste próprio abre com elas, a com ajuste próprio mantém os dela, Voltar volta a Ajustes e reabrir mostra os valores gravados`() {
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

        val initialSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_automatic),
        )
        waitFor(initialSummary)

        openReadingPage()
        assertNoSheetOpen()

        tap(inTextSection(hasContentDescription("EB Garamond")))
        tap(inTextSection(hasContentDescription(text(R.string.reader_size_up))))
        tap(inTextSection(hasContentDescription(text(R.string.reader_theme_sepia))))
        tap(inTextSection(hasText(text(R.string.reader_footer_nothing), substring = true) and isSelectable()))

        compose.waitUntil(10_000) {
            val saved = app.store.textSettings(withoutOwn).general
            saved.font == ReadingFont.GARAMOND &&
                saved.size == 19 &&
                saved.theme == PageTheme.SEPIA &&
                saved.footer == FooterContent.NOTHING
        }
        val general = app.store.generalTextLook()
        assertEquals(ReadingFont.GARAMOND, general.font)
        assertEquals(19, general.size)
        assertEquals(PageTheme.SEPIA, general.theme)
        assertEquals(FooterContent.NOTHING, general.footer)

        val openedWithoutOwn = app.store.textSettings(withoutOwn)
        assertNull(openedWithoutOwn.own)
        assertEquals(ReadingFont.GARAMOND, openedWithoutOwn.effective().font)
        assertEquals(19, openedWithoutOwn.effective().size)
        assertEquals(PageTheme.SEPIA, openedWithoutOwn.effective().theme)
        assertEquals(FooterContent.NOTHING, openedWithoutOwn.effective().footer)

        val openedWithOwn = app.store.textSettings(withOwn)
        assertEquals(ReadingFont.ATKINSON, openedWithOwn.effective().font)
        assertEquals(22, openedWithOwn.effective().size)
        assertEquals(PageTheme.SEPIA, openedWithOwn.effective().theme)
        assertEquals(FooterContent.NOTHING, openedWithOwn.effective().footer)

        pressBack()
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))
        // The tab below is also called Settings: the screen's own title is the heading.
        compose.onNode(hasText(text(R.string.settings_title)) and isHeading()).assertExists()
        compose.onNode(hasText(text(R.string.nav_settings)) and isSelectable()).assertIsSelected()
        val updatedSummary = text(
            R.string.settings_reading_summary,
            "EB Garamond",
            19,
            text(R.string.reader_theme_sepia),
            text(R.string.reader_image_mode_automatic),
        )
        scrollTo(hasText(updatedSummary))
        compose.onNodeWithText(updatedSummary).assertExists()

        // Reopening the page shows the saved text values already selected and reflected in the preview.
        openReadingPage()
        compose.onNode(hasTestTag(ReadingSettingsTags.TEXT_PREVIEW))
            .assert(SemanticsMatcher.expectValue(PreviewPageThemeKey, PageTheme.SEPIA))
        scrollTo(inTextSection(hasContentDescription("EB Garamond")))
        compose.onNode(inTextSection(hasContentDescription("EB Garamond"))).assertIsSelected()
        scrollTo(inTextSection(hasContentDescription(text(R.string.reader_theme_sepia))))
        compose.onNode(inTextSection(hasContentDescription(text(R.string.reader_theme_sepia)))).assertIsSelected()
        scrollTo(inTextSection(hasText(text(R.string.reader_footer_nothing), substring = true) and isSelectable()))
        compose.onNode(inTextSection(hasText(text(R.string.reader_footer_nothing), substring = true) and isSelectable()))
            .assertIsSelected()
    }

    @Test
    fun `dado padrões gerais de texto mudados no app, quando abro Leitura em Ajustes e restauro os padrões gerais de texto, então text_look_general limpa, a obra sem ajuste próprio volta ao padrão e a com ajuste próprio mantém o seu`() {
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

        val savedSummary = text(
            R.string.settings_reading_summary,
            "IBM Plex Serif",
            21,
            text(R.string.reader_theme_dark),
            text(R.string.reader_image_mode_automatic),
        )
        waitFor(savedSummary)

        openReadingPage()
        tap(inTextSection(hasContentDescription(text(R.string.reader_restore_all_description))))

        compose.waitUntil(10_000) { app.store.textSettings(withoutOwn).general == TextLookChoices.NONE }
        assertEquals(TextLookChoices.NONE, app.store.generalTextLook())
        assertEquals(ReadingFont.LITERATA, app.store.textSettings(withoutOwn).effective().font)
        assertEquals(18, app.store.textSettings(withoutOwn).effective().size)
        assertEquals(PageTheme.AUTO, app.store.textSettings(withoutOwn).effective().theme)
        assertEquals(ReadingFont.ATKINSON, app.store.textSettings(withOwn).effective().font)

        pressBack()
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))
        val defaultSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_automatic),
        )
        scrollTo(hasText(defaultSummary))
        compose.onNodeWithText(defaultSummary).assertExists()
    }

    @Test
    fun `dado Ajustes no app com uma obra de imagem sem modo próprio e outra com modo próprio, quando mudo o modo na seção Leitor de imagens da página Leitura, então grava em image_look_general, a sem modo próprio abre com ele, a com modo próprio não muda, Voltar volta a Ajustes e reabrir mostra o valor gravado`() {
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

        val initialSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_automatic),
        )
        waitFor(initialSummary)

        openReadingPage()
        assertNoSheetOpen()

        tap(inImageSection(hasText(text(R.string.reader_image_mode_ltr), substring = true) and isSelectable()))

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
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))
        // The tab below is also called Settings: the screen's own title is the heading.
        compose.onNode(hasText(text(R.string.settings_title)) and isHeading()).assertExists()
        compose.onNode(hasText(text(R.string.nav_settings)) and isSelectable()).assertIsSelected()
        val updatedSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_ltr),
        )
        scrollTo(hasText(updatedSummary))
        compose.onNodeWithText(updatedSummary).assertExists()

        // Reopening the page shows the saved image reading mode selected.
        openReadingPage()
        val ltrChoice = inImageSection(hasText(text(R.string.reader_image_mode_ltr), substring = true) and isSelectable())
        scrollTo(ltrChoice)
        compose.onNode(ltrChoice).assertIsSelected()
    }

    @Test
    fun `dado o modo geral de imagens mudado no app, quando abro Leitura em Ajustes e restauro o padrão geral de imagens, então image_look_general volta ao Automático e a obra com modo próprio mantém o seu`() {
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

        val savedSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_ltr),
        )
        waitFor(savedSummary)

        openReadingPage()
        tap(inImageSection(hasContentDescription(text(R.string.reader_image_restore_all_description))))

        compose.waitUntil(10_000) {
            app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT).general == ImageModeChoice.AUTOMATIC
        }
        assertEquals(ImageModeChoice.AUTOMATIC, app.store.generalImageMode())
        assertEquals(ImageMode.PAGES_RIGHT_TO_LEFT, app.store.imageMode(withoutOwn, ImageMode.PAGES_RIGHT_TO_LEFT).effective)
        assertEquals(ImageMode.STRIP, app.store.imageMode(withOwn, ImageMode.PAGES_RIGHT_TO_LEFT).effective)

        pressBack()
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))
        val defaultSummary = text(
            R.string.settings_reading_summary,
            "Literata",
            18,
            text(R.string.reader_theme_automatic),
            text(R.string.reader_image_mode_automatic),
        )
        scrollTo(hasText(defaultSummary))
        compose.onNodeWithText(defaultSummary).assertExists()
    }

    @Test
    fun `dado o app vazio sem nenhuma obra, quando mudo os padrões de texto e de imagens na página Leitura em Ajustes, então ficam guardados para quando as obras chegarem`() {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        openSettings()

        openReadingPage()
        tap(inTextSection(hasContentDescription("Atkinson Hyperlegible")))
        compose.waitUntil(10_000) { app.store.generalTextLook().font == ReadingFont.ATKINSON }

        tap(inImageSection(hasText(text(R.string.reader_image_mode_strip), substring = true) and isSelectable()))
        compose.waitUntil(10_000) { app.store.generalImageMode() == ImageModeChoice.STRIP }

        pressBack()
        waitUntilGone(hasTestTag(ReadingSettingsTags.TEXT_SECTION))

        importWorks("Books/Dom Casmurro/Vol. 1.epub", "Comics/Sakamoto Days/Cap. 1.cbz")
        assertEquals(ReadingFont.ATKINSON, app.store.textSettings(workId("Dom Casmurro")).effective().font)
        assertEquals(ImageMode.STRIP, app.store.imageMode(workId("Sakamoto Days"), ImageMode.PAGES_RIGHT_TO_LEFT).effective)
    }
}
