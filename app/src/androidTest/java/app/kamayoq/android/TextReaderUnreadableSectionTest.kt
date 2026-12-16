package app.kamayoq.android

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.TextReading
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// A spine section that cannot be read after opening must surface a non-blocking notice while
// keeping the previous page usable and letting Next chapter step past it; an unreadable initial
// section before restore still surfaces the fatal reader error.
@RunWith(AndroidJUnit4::class)
class TextReaderUnreadableSectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val seen = CopyOnWriteArrayList<ReaderMessage>()

    private fun mountBook(
        epub: ByteArray,
        fileName: String = "unreadable-section.epub",
        saved: TextPosition? = null,
    ) {
        messages.clear()
        seen.clear()
        val written = File(compose.activity.cacheDir, fileName).apply {
            writeBytes(epub)
        }
        file = written
        val opened = EpubArchive.open(written)
        archive = opened
        compose.setContent {
            TextReader(
                opened,
                "Capítulo ilegível",
                TextReading(saved = saved, "emulator"),
                onSave = {},
                onBack = {},
                onMessage = { message ->
                    seen += message
                    messages += message
                },
            )
        }
    }

    private fun openBook(epub: ByteArray, fileName: String = "unreadable-section.epub") {
        mountBook(epub, fileName)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> return
                is ReaderMessage.Failed -> throw AssertionError("Reader failed on opening section 1: $message")
                else -> Unit
            }
        }
        throw AssertionError("Reader did not restore; messages seen: $seen")
    }

    @After
    fun closeBook() {
        // Release the screen before the archive: a WebView may still be reading an entry.
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private fun visibleText(): String {
        val answer = CompletableFuture<String>()
        compose.runOnUiThread {
            val webView = checkNotNull(compose.activity.window.decorView.findWebView()) { "No WebView on screen" }
            assertEquals("Expected WebView to remain visible", View.VISIBLE, webView.visibility)
            webView.evaluateJavascript(
                "document.querySelector('foliate-view').renderer.getContents().map(c => c.doc.body.textContent).join(' ')",
                answer::complete,
            )
        }
        return JSONTokener(answer.get(30, TimeUnit.SECONDS)).nextValue() as? String ?: ""
    }

    private fun openFromContents(title: String) {
        compose.onNodeWithText(compose.activity.getString(R.string.reader_contents)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(title).performClick()
    }

    private fun awaitMessage(seconds: Long = 15, predicate: (ReaderMessage) -> Boolean): ReaderMessage? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < deadline) {
            val message = messages.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (predicate(message)) return message
        }
        return null
    }

    @Test
    fun `dado um livro com capítulo ilegível quando abro esse capítulo pelo sumário então o aviso aparece e a leitura continua`() {
        openBook(EpubFixtures.unreadableSection())
        messages.clear()

        openFromContents("Seção 2")

        val failed = awaitMessage { it is ReaderMessage.Failed }
        assertEquals(
            "Expected section-failed message when opening unreadable chapter; messages seen: $seen",
            ReaderMessage.Failed("section-failed"),
            failed,
        )
        val noticeText = compose.activity.getString(R.string.reader_section_failed)
        val fatalText = compose.activity.getString(R.string.reader_failed)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(noticeText).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText(fatalText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(fatalText).assertDoesNotExist()
        compose.onNodeWithText(noticeText).assertExists()

        val noticeNode = compose.onNodeWithText(noticeText).fetchSemanticsNode()
        val liveRegion = generateSequence(noticeNode) { it.parent }
            .mapNotNull { it.config.getOrNull(SemanticsProperties.LiveRegion) }
            .firstOrNull()
        assertNotNull("Expected TalkBack live region on non-blocking notice", liveRegion)

        val keptText = visibleText()
        assertTrue("Expected previous section to remain on screen, got: ${keptText.take(200)}", "Seção 1" in keptText)
    }

    @Test
    fun `dado um livro cujo capítulo inicial é ilegível quando abre então a tela de erro aparece`() {
        val unreadableStart = TextPosition(
            section = 1,
            sections = 3,
            cfi = "epubcfi(/6/4!/4/2)",
            fraction = BasisPoints.fromStored(0),
            at = Instant.EPOCH,
            device = "emulator",
        )
        mountBook(EpubFixtures.unreadableSection(), "unreadable-opening.epub", saved = unreadableStart)

        val failed = awaitMessage(seconds = 60) { it is ReaderMessage.Failed }
        assertEquals(
            "Expected section-failed message before restore; messages seen: $seen",
            ReaderMessage.Failed("section-failed"),
            failed,
        )
        assertFalse("Expected no restored message when opening section failed; messages seen: $seen", ReaderMessage.Restored in seen)

        val fatalText = compose.activity.getString(R.string.reader_failed)
        val noticeText = compose.activity.getString(R.string.reader_section_failed)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(fatalText).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText(noticeText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(fatalText).assertExists()
        compose.onNodeWithText(noticeText).assertDoesNotExist()
    }

    @Test
    fun `dado um livro com capítulo ilegível no meio quando pulo para o capítulo seguinte pelo sumário então ele abre sem erro`() {
        openBook(EpubFixtures.unreadableSection())
        messages.clear()

        openFromContents("Seção 3")

        val relocated = awaitMessage { message ->
            if (message is ReaderMessage.Failed) throw AssertionError("Unexpected failure on readable chapter: $message")
            message is ReaderMessage.Relocated && message.section == 2
        }
        assertNotNull("Expected relocate to section 3; messages seen: $seen", relocated)
    }

    @Test
    fun `dado um livro sem o capítulo do meio quando tento abri-lo pelo sumário então a página anterior continua utilizável o aviso aparece e próximo capítulo vai ao seguinte`() {
        openBook(EpubFixtures.missingSection(), "missing-section.epub")
        messages.clear()

        openFromContents("Seção 2")

        val noticeText = compose.activity.getString(R.string.reader_section_failed)
        val fatalText = compose.activity.getString(R.string.reader_failed)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(noticeText).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText(fatalText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(fatalText).assertDoesNotExist()
        compose.onNodeWithText(noticeText).assertExists()

        val noticeNode = compose.onNodeWithText(noticeText).fetchSemanticsNode()
        val liveRegion = generateSequence(noticeNode) { it.parent }
            .mapNotNull { it.config.getOrNull(SemanticsProperties.LiveRegion) }
            .firstOrNull()
        assertNotNull("Expected TalkBack live region on non-blocking notice", liveRegion)

        val keptText = visibleText()
        assertTrue("Expected previous section to remain on screen, got: ${keptText.take(200)}", "Seção 1" in keptText)

        messages.clear()
        val nextChapter = compose.activity.getString(R.string.reader_next_chapter)
        compose.onNodeWithContentDescription(nextChapter).assertIsEnabled().performClick()

        val relocated = awaitMessage { message ->
            if (message is ReaderMessage.Failed) {
                throw AssertionError("Unexpected fatal failure when stepping past unreadable chapter: $message; messages seen: $seen")
            }
            message is ReaderMessage.Relocated && message.section == 2
        }
        assertNotNull("Expected Next chapter to land on section 3 after the missing chapter; messages seen: $seen", relocated)
        val nextText = visibleText()
        assertTrue("Expected section 3 text on screen, got: ${nextText.take(200)}", "Seção 3" in nextText)
    }
}
