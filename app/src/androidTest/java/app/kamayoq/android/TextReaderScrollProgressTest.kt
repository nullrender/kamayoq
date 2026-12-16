package app.kamayoq.android

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderFlow
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.TextReading
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// In Scroll mode, foliate-js reports only the top of the viewport, so scrolling a short section to
// the bottom left progress far below 100 % instead of matching Paginated's end-of-screen fraction.
@RunWith(AndroidJUnit4::class)
class TextReaderScrollProgressTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val saves = CopyOnWriteArrayList<ChapterProgress>()

    @Before
    fun openBook() {
        val written = File(compose.activity.cacheDir, "scroll-progress.epub").apply { writeBytes(EpubFixtures.twoScreens()) }
        file = written
        val opened = EpubArchive.open(written)
        archive = opened
        compose.setContent {
            TextReader(
                opened,
                "Seção curta",
                TextReading(saved = null as TextPosition?, "emulator"),
                onSave = { saves += it },
                onBack = {},
                onMessage = messages::add,
                type = WorkType.NOVELS,
                chosenFlow = ReaderFlow.SCROLL,
            )
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> return
                is ReaderMessage.Failed -> throw AssertionError("Reader said: $message")
                else -> Unit
            }
        }
        throw AssertionError("Reader did not restore")
    }

    @After
    fun closeBook() {
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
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

    private fun geometry(): JSONObject = JSONObject(
        JSONTokener(
            evaluate(
                "(() => { const v = document.querySelector('foliate-view'); const r = v.renderer; " +
                    "return JSON.stringify({ scrolled: r.scrolled, size: r.size, viewSize: r.viewSize, " +
                    "start: r.start, end: r.end, atEnd: r.atEnd, fraction: v.lastLocation?.fraction }) })()",
            ),
        ).nextValue() as String,
    )

    @Test
    fun `dado uma seção curta de cerca de duas telas em Rolar quando rolo até o fundo então a fração relatada chega a 100 por cento`() {
        val before = geometry()
        assertTrue("Expected scrolled flow, got $before", before.getBoolean("scrolled"))
        val viewSize = before.getDouble("viewSize")
        val size = before.getDouble("size")
        assertTrue(
            "Expected a short section taller than one screen (about two screens), got $before",
            viewSize > size && viewSize < size * 4,
        )
        assertFalse("Expected section to start before the bottom, got $before", before.getBoolean("atEnd"))

        var steps = 0
        while (steps < 10 && !geometry().getBoolean("atEnd")) {
            steps++
            val count = saves.size
            compose.pageAction(R.string.reader_next_page)
            compose.waitForIdle()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (saves.size == count && System.nanoTime() < deadline) Thread.sleep(100)
        }
        // Let the paginator's 250 ms debounced scroll relocate settle as well.
        Thread.sleep(500)

        val after = geometry()
        assertTrue("Expected scrolled section to reach the bottom, got $after", after.getBoolean("atEnd"))
        val saved = checkNotNull(saves.lastOrNull()?.position as? TextPosition) {
            "Expected a saved TextPosition after scrolling to the bottom; geometry=$after"
        }
        assertEquals(
            "At the bottom of a short scrolled section the reported progress must be 100 % (10000 bp); geometry=$after",
            BasisPoints.END,
            saved.fraction.value,
        )
    }
}
