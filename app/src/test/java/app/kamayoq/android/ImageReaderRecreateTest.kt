package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.reader.ImageMode
import java.io.ByteArrayInputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Gemini's review of slice 6, finding 9: turning the phone makes the reader again.
@RunWith(RobolectricTestRunner::class)
class ImageReaderRecreateTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    @Test
    fun `dado o bloco de fim com os controles à mostra, quando a tela é refeita, então continua no bloco de fim com os controles`() {
        val chapter = OpenedChapter("chapter", List(2) { PageImage(100, 150) { ByteArrayInputStream(ByteArray(0)) } }, ChapterProgress.NEVER_OPENED) {}
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            ImageReader(app.store, chapter, OpeningTurns(), 0, "Obra · Cap. 1", null, "test-device", detectedAs(ImageMode.PAGES_LEFT_TO_RIGHT), {}, {})
        }
        repeat(2) {
            compose.onRoot().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
            compose.waitForIdle()
        }
        compose.onRoot().performTouchInput { click(Offset(width / 2f, height / 2f)) }
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText(app.getString(R.string.reader_image_last_available)).assertIsDisplayed()
        compose.onNodeWithContentDescription(app.getString(R.string.reader_back_to_work)).assertIsDisplayed()
    }
}
