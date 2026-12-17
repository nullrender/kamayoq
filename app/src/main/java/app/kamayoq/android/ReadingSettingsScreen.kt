package app.kamayoq.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.ImageScope
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.PageThemes
import app.kamayoq.core.reader.TextEdit
import app.kamayoq.core.reader.TextLook
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.core.reader.TextScope
import app.kamayoq.core.reader.TextSettings

/**
 * Test tags for the Reading settings page, separating the live preview and each reader section so
 * tests can verify which section owns every control and how the preview reacts to text edits.
 */
internal object ReadingSettingsTags {
    const val TEXT_SECTION = "reading-settings-text-section"
    const val TEXT_PREVIEW = "reading-settings-text-preview"
    const val IMAGE_SECTION = "reading-settings-image-section"
}

/**
 * Page theme currently rendered by the live text preview, exposed in semantics so JVM UI tests can
 * verify theme changes directly without relying on pixel capture under Robolectric.
 */
internal val PreviewPageThemeKey = SemanticsPropertyKey<PageTheme>("PreviewPageTheme")
internal var SemanticsPropertyReceiver.previewPageTheme by PreviewPageThemeKey

/**
 * Full-screen Reading defaults page opened from Settings, with separate Text reader and Image
 * reader sections and a live text preview using the chosen page theme's colors.
 */
@Composable
internal fun ReadingSettingsScreen(
    textLook: TextLookChoices,
    onTextLookChange: (TextLookChoices) -> Unit,
    imageMode: ImageModeChoice,
    onImageModeChange: (ImageModeChoice) -> Unit,
    systemDark: Boolean,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val textSettings = TextSettings(general = textLook, own = null)
    val shownText = textSettings.shown(TextScope.ALL_TEXT_WORKS)
    val imageSettings = ImageModeSettings(general = imageMode, own = null, detected = ImageMode.STRIP)
    val fonts = readingFonts()
    var restoredTextBefore by remember { mutableStateOf<TextLookChoices?>(null) }
    var showTextRestored by remember { mutableStateOf(false) }
    // Kept in updated states so controls that skip recomposition still apply edits to the latest
    // textLook instead of an older snapshot captured by a local function reference.
    val currentTextSettings by rememberUpdatedState(textSettings)
    val currentOnTextLookChange by rememberUpdatedState(onTextLookChange)
    val editText: (TextEdit) -> Unit = remember {
        { change ->
            showTextRestored = false
            restoredTextBefore = null
            currentOnTextLookChange(currentTextSettings.change(TextScope.ALL_TEXT_WORKS, change).general)
        }
    }

    Screen(title = stringResource(R.string.settings_reading), onBack = onBack) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "text-section") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ReadingSettingsTags.TEXT_SECTION),
                ) {
                    Text(
                        stringResource(R.string.settings_text_reader),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Note(stringResource(R.string.reader_note_general_only))
                    ReadingTextPreview(
                        look = shownText,
                        fontFamily = fonts[shownText.font],
                        systemDark = systemDark,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    TextTypographyControls(
                        shown = shownText,
                        hyphenates = true,
                        fonts = fonts,
                        onEdit = editText,
                    )
                    TextAppearanceControls(
                        shown = shownText,
                        systemDark = systemDark,
                        onEdit = editText,
                    )
                    val restoreTextDescription = stringResource(R.string.reader_restore_all_description)
                    TextButton(
                        onClick = {
                            val before = textLook
                            val (after, _) = textSettings.restore(TextScope.ALL_TEXT_WORKS)
                            onTextLookChange(after.general)
                            restoredTextBefore = before.takeIf { it != TextLookChoices.NONE }
                            showTextRestored = true
                        },
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = restoreTextDescription },
                    ) {
                        // Its description is the fuller one; the short text would be read after it.
                        Text(
                            stringResource(R.string.reader_restore_general_defaults),
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    if (showTextRestored) {
                        TextRestoreNoticeBanner(
                            message = stringResource(R.string.reader_restored_general_only),
                            onUndo = restoredTextBefore?.let { before ->
                                {
                                    showTextRestored = false
                                    restoredTextBefore = null
                                    onTextLookChange(before)
                                }
                            },
                        )
                    }
                }
            }
            item(key = "divider") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "image-section") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ReadingSettingsTags.IMAGE_SECTION),
                ) {
                    Text(
                        stringResource(R.string.settings_image_reader),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Note(stringResource(R.string.reader_image_note_all))
                    ImageModeChoices(
                        chosen = imageSettings.chosen(ImageScope.ALL_IMAGE_WORKS),
                        onChoose = { choice ->
                            onImageModeChange(imageSettings.choose(ImageScope.ALL_IMAGE_WORKS, choice).general)
                        },
                    )
                    val restoreImageDescription = stringResource(R.string.reader_image_restore_all_description)
                    TextButton(
                        onClick = {
                            onImageModeChange(imageSettings.restore(ImageScope.ALL_IMAGE_WORKS).general)
                        },
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = restoreImageDescription },
                    ) {
                        // Its description is the fuller one; the short text would be read after it.
                        Text(
                            stringResource(R.string.reader_image_restore_all),
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingTextPreview(
    look: TextLook,
    fontFamily: FontFamily?,
    systemDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = PageThemes.colors(look.theme, systemDark)
    val previewLabel = stringResource(
        R.string.settings_reading_preview_label,
        readingFontFullName(look.font),
        look.size,
        pageThemeSummaryName(look.theme),
    )
    val paragraphGap = with(LocalDensity.current) { (look.size * (look.paragraphSpacing / 10f)).sp.toDp() }
    val bodyStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = look.size.sp,
        lineHeight = (look.size * (look.lineHeight / 10f)).sp,
        color = Color(colors.text),
        textAlign = if (look.justify) TextAlign.Justify else TextAlign.Start,
        hyphens = if (look.justify) Hyphens.Auto else Hyphens.None,
        textIndent = if (look.indent) TextIndent(firstLine = (look.size * 1.5f).sp) else TextIndent.None,
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ReadingSettingsTags.TEXT_PREVIEW)
            .semantics(mergeDescendants = true) {
                contentDescription = previewLabel
                previewPageTheme = look.theme
            },
        shape = RoundedCornerShape(12.dp),
        color = Color(colors.background),
        contentColor = Color(colors.text),
        border = BorderStroke(1.dp, LocalPalette.current.line),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = look.margin.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(paragraphGap),
        ) {
            Text(stringResource(R.string.settings_reading_preview_sample), style = bodyStyle)
            Text(stringResource(R.string.settings_reading_preview_sample_second), style = bodyStyle)
        }
    }
}
