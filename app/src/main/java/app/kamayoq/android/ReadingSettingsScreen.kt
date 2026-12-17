package app.kamayoq.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.TextLookChoices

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
 * reader sections and a live text preview. No-op until the reading page replaces the reader sheets.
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
}
