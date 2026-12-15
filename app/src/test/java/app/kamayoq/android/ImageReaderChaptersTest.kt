package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.reader.ImageMode
import java.io.ByteArrayInputStream
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Slice 6 of the v1 interface: the work's chapters in the image reader (FEATURES, part 5).
@RunWith(RobolectricTestRunner::class)
class ImageReaderChaptersTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    @Test
    fun `dado os controles, quando toco em Capítulos e escolho o capítulo 3, então ele é aberto sem sair do leitor`() {
        // Opened at image 2 of 3, a third of the way, as its row says.
        val atImage2 = ChapterProgress(readMark = null, position = StripPosition(1, 3, Instant.parse("2026-11-22T20:00:00Z"), "test-device"), completeReads = 0)
        val chapter = OpenedChapter("c2", List(3) { PageImage(100, 300) { ByteArrayInputStream(ByteArray(0)) } }, atImage2) {}
        val rows = listOf(
            ReaderChapterRow("c1", "Capítulo 1", read = true, percent = null),
            ReaderChapterRow("c2", "Capítulo 2", read = false, percent = 33),
            ReaderChapterRow("c3", "Capítulo 3", read = false, percent = null),
        )
        var opened: String? = null
        compose.setContent {
            ImageReader(
                app.store, chapter, OpeningTurns(), 0, "Teto x Egen · Capítulo 2", "Capítulo 3", "test-device", detectedAs(ImageMode.STRIP), {}, {},
                chapterRows = rows,
                onOpenChapter = { opened = it },
            )
        }
        compose.onRoot().performTouchInput { click(Offset(width / 2f, height / 2f)) }
        compose.waitForIdle()

        compose.onNodeWithText(app.getString(R.string.reader_chapters)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(app.getString(R.string.reader_chapter_reading, 33)).assertExists()
        compose.onNodeWithText("Capítulo 3").performClick()
        compose.waitForIdle()

        assertEquals("c3", opened)
    }

    // Gemini's review of slice 6, finding 10: the rows were read when the chapter opened, so the
    // chapter just read still said "not read".
    @Test
    fun `dado o capítulo lido até o bloco de fim, quando abro Capítulos, então ele aparece como lido`() {
        val chapter = OpenedChapter("c2", List(2) { PageImage(100, 150) { ByteArrayInputStream(ByteArray(0)) } }, ChapterProgress.NEVER_OPENED) {}
        val rows = listOf(
            ReaderChapterRow("c1", "Capítulo 1", read = true, percent = null),
            ReaderChapterRow("c2", "Capítulo 2", read = false, percent = null),
        )
        compose.setContent {
            ImageReader(
                app.store, chapter, OpeningTurns(), 0, "Teto x Egen · Capítulo 2", null, "test-device", detectedAs(ImageMode.PAGES_LEFT_TO_RIGHT), {}, {},
                chapterRows = rows,
            )
        }
        repeat(2) {
            compose.onRoot().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
            compose.waitForIdle()
        }

        compose.onNodeWithText(app.getString(R.string.reader_chapters)).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText(app.getString(R.string.reader_chapter_read)).assertCountEquals(2)
        compose.onNodeWithText(app.getString(R.string.reader_chapter_unread)).assertDoesNotExist()
    }
}
