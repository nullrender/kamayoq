package app.kamayoq.android

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.TextReading
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// In an ordinary book with a section above 512 KiB, the paginator renders one chunk at a time, so
// TOCProgress misses later headings and reports the section's last item. Next and Previous chapter
// must still step from the chapter actually on screen.
@RunWith(AndroidJUnit4::class)
class TextReaderChapterStepTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var archive: EpubArchive
    private lateinit var file: File
    private val messages = LinkedBlockingQueue<ReaderMessage>()

    @Before
    fun openBook() {
        file = File(compose.activity.cacheDir, "chapter-step.epub").apply { writeBytes(EpubFixtures.positionsCompiled()) }
        archive = EpubArchive.open(file)
        compose.setContent {
            TextReader(
                archive,
                "Livro grande",
                TextReading(saved = null as TextPosition?, "emulator"),
                onSave = {},
                onBack = {},
                onMessage = messages::add,
            )
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        var restored = false
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> {
                    restored = true
                    break
                }
                is ReaderMessage.Failed -> throw AssertionError("Reader said: $message")
                else -> Unit
            }
        }
        if (!restored) throw AssertionError("Reader did not restore")
        // Chapter buttons enable only after the WebView's table of contents arrives.
        val nextChapter = compose.activity.getString(R.string.reader_next_chapter)
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithContentDescription(nextChapter).assertIsEnabled() }.isSuccess
        }
    }

    @After
    fun closeBook() {
        compose.runOnUiThread { compose.activity.setContentView(android.widget.FrameLayout(compose.activity)) }
        archive.close()
        file.delete()
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private fun evaluate(script: String): String {
        val answer = CompletableFuture<String>()
        compose.runOnUiThread {
            checkNotNull(compose.activity.window.decorView.findWebView()).evaluateJavascript(script, answer::complete)
        }
        return answer.get(30, TimeUnit.SECONDS)
    }

    private fun visibleText(): String =
        JSONTokener(evaluate("document.querySelector('foliate-view').lastLocation?.range?.toString() ?? ''")).nextValue() as String

    private fun assertShowsChapter(number: Int) {
        val pattern = Regex("""Capítulo $number(?!\d)""")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        var shown = visibleText()
        while (!pattern.containsMatchIn(shown) && System.nanoTime() < deadline) {
            Thread.sleep(500)
            shown = visibleText()
        }
        assertTrue("Expected Capítulo $number; the screen shows: ${shown.take(200)}", pattern.containsMatchIn(shown))
    }

    /** Moves to the last chapter whose heading lives in the first chunk, and returns its 1-based number. */
    private fun goToLastChapterOfFirstChunk(): Int {
        val last = evaluate(
            "Math.max(...[...document.querySelector('foliate-view').renderer.getContents()[0].doc.querySelectorAll('h2[id]')].map(heading => Number(heading.id.slice(4))))",
        ).toInt()
        assertTrue("Chapters in the first piece: $last of 40", last in 2 until 40)
        evaluate("document.querySelector('foliate-view').goTo('OEBPS/s1.xhtml#cap-$last'); null")
        assertShowsChapter(last)
        Thread.sleep(300)
        return last
    }

    @Test
    fun `dado um livro comum numa seção em pedaços no último capítulo do primeiro pedaço quando toco Próximo capítulo então vai para o capítulo seguinte`() {
        val last = goToLastChapterOfFirstChunk()

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.reader_next_chapter)).performClick()

        assertShowsChapter(last + 1)
    }

    @Test
    fun `dado um livro comum numa seção em pedaços no último capítulo do primeiro pedaço quando toco Anterior capítulo então vai para o capítulo anterior`() {
        val last = goToLastChapterOfFirstChunk()

        compose.onNodeWithContentDescription(compose.activity.getString(R.string.reader_previous_chapter)).performClick()

        assertShowsChapter(last - 1)
    }
}
