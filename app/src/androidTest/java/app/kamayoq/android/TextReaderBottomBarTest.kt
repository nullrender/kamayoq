package app.kamayoq.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Real font metrics in a 360 dp bottom bar: Robolectric does not measure glyphs like the device.
@RunWith(AndroidJUnit4::class)
class TextReaderBottomBarTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // Mirrors TextReader's private SettingsButton so the full bar takes the same width as in the reader.
    @Composable
    private fun SettingsSlot() {
        val description = stringResource(R.string.reader_settings_description)
        TextButton(
            onClick = {},
            colors = barTextColors(),
            contentPadding = BAR_TEXT_PADDING,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = description },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Aa", fontFamily = FontFamily.Serif, fontSize = 18.sp, color = LocalPalette.current.action,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(stringResource(R.string.reader_settings), fontSize = 10.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }

    /** Left and width, in px, of every node in the bar, to see which one takes the place's room. */
    private fun barLayout(): String = compose.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes().joinToString(" ") { node ->
            val name = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: "#${node.id}"
            "[$name ${node.boundsInRoot.left.toInt()}+${node.boundsInRoot.width.toInt()}]"
        }

    private fun assertPlaceFitsWithoutEllipsis(progress: TextProgress, fontScale: Float) {
        val contentsLabel = context.getString(R.string.reader_chapters)
        val settingsLabel = context.getString(R.string.reader_settings)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)) {
                KamayoqTheme {
                    // requiredWidth, not width: the CI emulator's screen is 320 dp wide (skin 320x640), and
                    // width(360.dp) was squeezed to it, so the bar measured 320 dp instead of a 360 dp phone's.
                    Box(Modifier.requiredWidth(360.dp)) {
                        // Without Go to: as a button, ProgressArea clears child semantics and hides the text layout.
                        TextReaderBottomBar(
                            enabled = true,
                            contentsLabel = contentsLabel,
                            progress = progress,
                            onPreviousChapter = {},
                            onContents = {},
                            onNextChapter = {},
                            end = { SettingsSlot() },
                        )
                    }
                }
            }
        }

        val excluded = setOf(contentsLabel, "Aa", settingsLabel)
        val placeNodes = compose.onAllNodes(
            SemanticsMatcher("place text in bottom bar") { node ->
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                texts.isNotEmpty() && texts.none { it in excluded } &&
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()

        assertTrue("expected the place text in the bottom bar", placeNodes.isNotEmpty())
        for (node in placeNodes) {
            val label = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
            assertTrue("place text should not be blank", label.isNotBlank())
            val layouts = mutableListOf<TextLayoutResult>()
            val measured = compose.runOnIdle {
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) ?: false
            }
            assertTrue("could not read text layout for '$label'", measured)
            assertTrue("no text layout returned for '$label'", layouts.isNotEmpty())
            val layout = layouts.first()
            assertTrue("'$label' laid out no lines", layout.lineCount > 0)
            // What the text got and what it needed, in px, so a failure says why instead of only that.
            val sizes = "maxWidth=${layout.layoutInput.constraints.maxWidth} maxHeight=${layout.layoutInput.constraints.maxHeight} " +
                "size=${layout.size} needs=${layout.multiParagraph.intrinsics.maxIntrinsicWidth} height=${layout.multiParagraph.height} " +
                "overflowWidth=${layout.didOverflowWidth} overflowHeight=${layout.didOverflowHeight} " +
                "density=${layout.layoutInput.density.density} fontScale=${layout.layoutInput.density.fontScale} bar=${barLayout()}"
            // Not hasVisualOverflow: with an ellipsis the paragraph takes the whole width it is given while
            // the text keeps its own, and Compose counts that gap as overflowing (TextLayoutResult.didOverflowWidth).
            assertTrue(
                "'$label' needs more than the 360 dp bar gives it (fontScale=$fontScale): $sizes",
                layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.layoutInput.constraints.maxWidth,
            )
            assertFalse("'$label' was ellipsized in 360 dp bar (fontScale=$fontScale): $sizes", layout.isLineEllipsized(0))
        }
    }

    @Test
    fun `dado uma novel longa na barra de baixo de 360 dp com letra normal então o lugar cabe sem reticências`() {
        assertPlaceFitsWithoutEllipsis(TextProgress(0.19f, ChapterPlace(928, 1430)), fontScale = 1f)
    }

    @Test
    fun `dado uma novel na barra de baixo de 360 dp com letra grande então o lugar cabe sem reticências`() {
        assertPlaceFitsWithoutEllipsis(TextProgress(0.05f, ChapterPlace(3, 122)), fontScale = 1.3f)
    }
}
