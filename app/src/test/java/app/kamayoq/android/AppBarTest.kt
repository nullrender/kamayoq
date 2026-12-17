package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppBarTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    // Selectable items only accept focus outside touch mode, so keyboard mode lets the test reach
    // the focused state where Material's default indication draws its state layer.
    @OptIn(ExperimentalComposeUiApi::class)
    private val keyboardInputMode = object : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard
        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private fun Color.hex(): String = "%08X".format(toArgb())

    // WCAG 2 contrast ratio, from the relative luminance Compose computes the same way.
    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    private fun findSelectedPillVerticalRange(
        pixels: PixelMap,
        x: Int,
        topY: Int,
        bottomY: Int,
        pillColor: Color,
        minHeightPx: Int,
    ): IntRange {
        val targetArgb = pillColor.toArgb()
        var runStart: Int? = null
        for (y in topY..bottomY) {
            if (pixels[x, y].toArgb() == targetArgb) {
                if (runStart == null) runStart = y
            } else if (runStart != null) {
                if (y - runStart >= minHeightPx) return runStart until y
                runStart = null
            }
        }
        if (runStart != null && bottomY - runStart + 1 >= minHeightPx) {
            return runStart..bottomY
        }
        throw AssertionError(
            "Não encontrei a pílula selecionada (#${pillColor.hex()}) em x=$x entre y=$topY e y=$bottomY",
        )
    }

    private fun assertPillShowsFocusIndicator(dark: Boolean) {
        var barBackground = Color.Unspecified
        var selectedPill = Color.Unspecified

        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardInputMode) {
                KamayoqTheme(dark = dark) {
                    val colors = MaterialTheme.colorScheme
                    barBackground = colors.surfaceContainerHigh
                    selectedPill = colors.onSurface
                    Surface(
                        color = colors.background,
                        modifier = Modifier.testTag(BAR_CONTAINER_TAG),
                    ) {
                        AppBar(current = AppTab.SETTINGS, onSelect = {})
                    }
                }
            }
        }

        val settingsTab = compose.onNode(hasText(app.getString(R.string.nav_settings)) and isSelectable())
        val homeTab = compose.onNode(hasText(app.getString(R.string.nav_home)) and isSelectable())
        settingsTab.assertIsSelected()
        settingsTab.assertIsNotFocused()
        homeTab.assertIsNotFocused()

        val containerNode = compose.onNodeWithTag(BAR_CONTAINER_TAG)
        val containerBounds = containerNode.fetchSemanticsNode().boundsInRoot
        val settingsBounds = settingsTab.fetchSemanticsNode().boundsInRoot
        val homeBounds = homeTab.fetchSemanticsNode().boundsInRoot
        val originX = containerBounds.left.roundToInt()
        val originY = containerBounds.top.roundToInt()
        val (pillSampleOffsetPx, minPillHeightPx) = with(compose.density) {
            13.dp.toPx().roundToInt() to 20.dp.toPx().roundToInt()
        }

        // 13 dp left of a tab's horizontal centre sits on the flat span of the 56 dp pill (radius
        // 15 dp) and 3 dp outside the 20 dp icon, so a vertical scan crosses the full pill height.
        val selectedSampleX = settingsBounds.center.x.roundToInt() - originX - pillSampleOffsetPx
        val unselectedSampleX = homeBounds.center.x.roundToInt() - originX - pillSampleOffsetPx
        val unfocusedPixels = containerNode.captureToImage().toPixelMap()
        val tabTopY = (settingsBounds.top.roundToInt() - originY).coerceIn(0, unfocusedPixels.height - 1)
        val tabBottomY = (settingsBounds.bottom.roundToInt() - originY - 1).coerceIn(tabTopY, unfocusedPixels.height - 1)
        val pillRange = findSelectedPillVerticalRange(
            pixels = unfocusedPixels,
            x = selectedSampleX,
            topY = tabTopY,
            bottomY = tabBottomY,
            pillColor = selectedPill,
            minHeightPx = minPillHeightPx,
        )

        settingsTab.requestFocus()
        compose.waitForIdle()
        settingsTab.assertIsFocused()
        val selectedFocusedPixels = containerNode.captureToImage().toPixelMap()

        homeTab.requestFocus()
        compose.waitForIdle()
        homeTab.assertIsFocused()
        val unselectedFocusedPixels = containerNode.captureToImage().toPixelMap()

        val selectedChanged = pillRange.mapNotNull { y ->
            val after = selectedFocusedPixels[selectedSampleX, y]
            after.takeIf { it.toArgb() != unfocusedPixels[selectedSampleX, y].toArgb() }
        }
        val selectedBestContrast = selectedChanged.maxOfOrNull { contrast(it, selectedPill) } ?: 1.0

        val unselectedChanged = pillRange.mapNotNull { y ->
            val after = unselectedFocusedPixels[unselectedSampleX, y]
            after.takeIf { it.toArgb() != unfocusedPixels[unselectedSampleX, y].toArgb() }
        }
        val unselectedBestContrast = unselectedChanged.maxOfOrNull { contrast(it, barBackground) } ?: 1.0

        val themeName = if (dark) "escuro" else "claro"
        val failures = buildList {
            if (selectedChanged.isEmpty() || selectedBestContrast < 3.0) {
                add(
                    "$themeName: pílula selecionada em x=$selectedSampleX (${pillRange.first}..${pillRange.last}) " +
                        "teve ${selectedChanged.size} px alterados com foco e maior contraste %.2f:1 contra #${selectedPill.hex()} (mínimo 3,00:1)"
                            .format(selectedBestContrast),
                )
            }
            if (unselectedChanged.isEmpty() || unselectedBestContrast < 3.0) {
                add(
                    "$themeName: pílula não selecionada em x=$unselectedSampleX (${pillRange.first}..${pillRange.last}) " +
                        "teve ${unselectedChanged.size} px alterados com foco e maior contraste %.2f:1 contra #${barBackground.hex()} (mínimo 3,00:1)"
                            .format(unselectedBestContrast),
                )
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    // Found on the S24 with build r976: the selected Settings tab painted a rectangular highlight
    // across its whole column that stuck out past the bar's 24 dp rounded corner.
    @Test
    fun `dado a aba Ajustes selecionada e focada, então o realce não sai do arredondado da barra nem pinta a coluna fora da pílula`() {
        var screenBackground = Color.Unspecified
        var barBackground = Color.Unspecified

        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardInputMode) {
                KamayoqTheme(dark = true) {
                    val colors = MaterialTheme.colorScheme
                    screenBackground = colors.background
                    barBackground = colors.surfaceContainerHigh
                    Surface(
                        color = screenBackground,
                        modifier = Modifier.testTag(BAR_CONTAINER_TAG),
                    ) {
                        AppBar(current = AppTab.SETTINGS, onSelect = {})
                    }
                }
            }
        }

        val settingsTab = compose.onNode(hasText(app.getString(R.string.nav_settings)) and isSelectable())
        settingsTab.assertIsSelected()
        settingsTab.requestFocus()
        compose.waitForIdle()
        settingsTab.assertIsFocused()

        val containerNode = compose.onNodeWithTag(BAR_CONTAINER_TAG)
        val containerBounds = containerNode.fetchSemanticsNode().boundsInRoot
        val settingsBounds = settingsTab.fetchSemanticsNode().boundsInRoot
        val pixels = containerNode.captureToImage().toPixelMap()

        val (cornerInsetPx, columnInsetPx) = with(compose.density) {
            2.dp.toPx() to 8.dp.toPx()
        }
        val originX = containerBounds.left.roundToInt()
        val originY = containerBounds.top.roundToInt()

        // The Settings column ends 6 dp from the bar's right edge, well inside the 24 dp corner
        // radius, so a pixel 2 dp inside the column's bottom-right corner sits outside the rounded
        // bar (about 27.2 dp from the corner arc's centre).
        val cornerX = (settingsBounds.right - cornerInsetPx).roundToInt() - originX
        val cornerY = (settingsBounds.bottom - cornerInsetPx).roundToInt() - originY
        val cornerColor = pixels[cornerX, cornerY]

        // Inside the Settings column, 8 dp from its left edge at vertical centre: well away from
        // the 56 dp centred pill and from the label below it.
        val columnX = (settingsBounds.left + columnInsetPx).roundToInt() - originX
        val columnY = settingsBounds.center.y.roundToInt() - originY
        val columnColor = pixels[columnX, columnY]

        val failures = buildList {
            if (cornerColor.toArgb() != screenBackground.toArgb()) {
                add(
                    "canto inferior direito fora do arredondado ($cornerX, $cornerY): " +
                        "esperado fundo #${screenBackground.hex()}, veio #${cornerColor.hex()}",
                )
            }
            if (columnColor.toArgb() != barBackground.toArgb()) {
                add(
                    "coluna da aba fora da pílula ($columnX, $columnY): " +
                        "esperado cor da barra #${barBackground.hex()}, veio #${columnColor.hex()}",
                )
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `dado a barra no tema escuro, quando o foco chega na aba selecionada e na não selecionada, então cada pílula muda de aparência com contraste de ao menos 3 para 1`() {
        assertPillShowsFocusIndicator(dark = true)
    }

    @Test
    fun `dado a barra no tema claro, quando o foco chega na aba selecionada e na não selecionada, então cada pílula muda de aparência com contraste de ao menos 3 para 1`() {
        assertPillShowsFocusIndicator(dark = false)
    }

    private companion object {
        const val BAR_CONTAINER_TAG = "app-bar-container"
    }
}
