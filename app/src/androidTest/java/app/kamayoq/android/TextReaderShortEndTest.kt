package app.kamayoq.android

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadMarkSource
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// When a short last section shares the final spread (two-column Pages) or the final viewport
// (Scroll) with the penultimate section, the paginator reports atEnd while primaryUnitIndex stays
// on the penultimate unit. Pressing Next page must still emit end and show the end block.
@RunWith(AndroidJUnit4::class)
class TextReaderShortEndTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val saves = CopyOnWriteArrayList<ChapterProgress>()

    @After
    fun closeBook() {
        // Release the screen before the archive: a WebView may still be reading an entry.
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
    }

    private fun openBook(
        name: String,
        book: ByteArray,
        title: String,
        type: WorkType,
        flow: ReaderFlow,
        widthDp: Int? = null,
        heightDp: Int? = null,
    ) {
        messages.clear()
        saves.clear()
        val written = File(compose.activity.cacheDir, name).apply { writeBytes(book) }
        file = written
        val opened = EpubArchive.open(written)
        archive = opened
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = if (widthDp != null && heightDp != null) {
                        Modifier.requiredSize(width = widthDp.dp, height = heightDp.dp)
                    } else {
                        Modifier.fillMaxSize()
                    },
                ) {
                    TextReader(
                        opened,
                        title,
                        TextReading(saved = null as TextPosition?, "emulator"),
                        onSave = { saves += it },
                        onBack = {},
                        onMessage = messages::add,
                        type = type,
                        chosenFlow = flow,
                    )
                }
            }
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

    private fun paginatorState(): JSONObject = JSONObject(
        JSONTokener(
            evaluate(
                "(() => { const v = document.querySelector('foliate-view'); const r = v?.renderer; " +
                    "if (!r) return JSON.stringify({ ready: false }); " +
                    "const contents = r.getContents(); " +
                    "const last = contents.at(-1); " +
                    "const lastRect = last?.doc?.defaultView?.frameElement?.getBoundingClientRect?.(); " +
                    "return JSON.stringify({ " +
                    "ready: true, " +
                    "scrolled: r.scrolled, " +
                    "columnCount: r.columnCount ?? 1, " +
                    "units: r.sections?.length ?? 0, " +
                    "unit: r.primaryUnitIndex, " +
                    "primary: r.primaryIndex, " +
                    "loaded: contents.length, " +
                    "lastContentPages: last?.contentPages ?? 0, " +
                    "allSingleColumn: contents.length > 0 && contents.every(c => c.contentPages === 1), " +
                    "lastTextLength: (last?.doc?.body?.textContent ?? '').trim().length, " +
                    "size: r.size, " +
                    "lastViewSize: lastRect ? lastRect.height : -1, " +
                    "atEnd: r.atEnd " +
                    "}) })()",
            ),
        ).nextValue() as String,
    )

    private fun awaitState(description: String, timeoutSeconds: Long = 15, check: (JSONObject) -> Boolean): JSONObject {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        var latest = paginatorState()
        while (System.nanoTime() < deadline) {
            if (check(latest)) return latest
            Thread.sleep(200)
            latest = paginatorState()
        }
        throw AssertionError("$description; last state: $latest")
    }

    private fun endOfBook(): String = compose.activity.getString(R.string.end_of_book)

    private fun endBlockShows(): Boolean = compose.onAllNodesWithText(endOfBook()).fetchSemanticsNodes().isNotEmpty()

    private fun awaitEndMessage(timeoutSeconds: Long = 5): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(200, TimeUnit.MILLISECONDS)) {
                ReaderMessage.End -> return true
                is ReaderMessage.Failed -> throw AssertionError("Reader said: $message")
                else -> Unit
            }
        }
        return false
    }

    @Test
    fun `dado páginas em duas colunas com a última seção de uma página quando avanço na última folha então o bloco de fim aparece`() {
        // 900 dp exceeds paginator's 720 px max-inline-size, giving a two-column tablet spread
        // regardless of the emulator's physical screen width.
        openBook(
            name = "short-end-pages.epub",
            book = EpubFixtures.shortSections(),
            title = "Seções curtas",
            type = WorkType.BOOKS,
            flow = ReaderFlow.PAGES,
            widthDp = 900,
            heightDp = 560,
        )

        val initial = awaitState("Expected all 4 single-column sections to load in two-column Pages") { state ->
            state.optBoolean("ready") &&
                !state.getBoolean("scrolled") &&
                state.getInt("columnCount") == 2 &&
                state.getInt("units") == 4 &&
                state.getInt("loaded") == 4 &&
                state.getInt("lastTextLength") > 0 &&
                state.getBoolean("allSingleColumn")
        }
        assertFalse("Expected book to open before the final spread, got $initial", initial.getBoolean("atEnd"))

        var steps = 0
        while (steps < 6 && !paginatorState().getBoolean("atEnd")) {
            steps++
            val beforeSaves = saves.size
            compose.pageAction(R.string.reader_next_page)
            compose.waitForIdle()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (saves.size == beforeSaves && !paginatorState().getBoolean("atEnd") && System.nanoTime() < deadline) {
                Thread.sleep(100)
            }
        }
        // Let the paginator's 100 ms turn lock and 250 ms debounced scroll relocate settle.
        Thread.sleep(500)

        val atLastSpread = paginatorState()
        assertEquals("Expected two-column spread, got $atLastSpread", 2, atLastSpread.getInt("columnCount"))
        assertEquals("Expected last section to fit on one column, got $atLastSpread", 1, atLastSpread.getInt("lastContentPages"))
        assertTrue("Expected paginator to reach the final spread, got $atLastSpread", atLastSpread.getBoolean("atEnd"))
        assertTrue(
            "Expected primary unit to stay on the penultimate section while sharing the final spread, got $atLastSpread",
            atLastSpread.getInt("unit") < atLastSpread.getInt("units") - 1,
        )
        assertFalse("End block should not show before pressing Next page on the last spread", endBlockShows())

        messages.clear()
        compose.pageAction(R.string.reader_next_page)
        compose.waitForIdle()

        assertTrue(
            "Expected ReaderMessage.End past the final two-column spread; state=$atLastSpread, after=${paginatorState()}",
            awaitEndMessage(),
        )
        compose.waitUntil(15_000) { endBlockShows() }
        compose.onNodeWithText(endOfBook()).assertExists()
        compose.waitUntil(15_000) { saves.lastOrNull()?.readMark != null }
        val read = saves.last()
        assertEquals(ReadMarkSource.READ_TO_END, read.readMark?.source)
        assertEquals(1, read.completeReads)
    }

    @Test
    fun `dado o modo Rolar com a última seção menor que a tela quando chego ao fim pela ação próxima página então o bloco de fim aparece`() {
        openBook(
            name = "short-end-scroll.epub",
            book = EpubFixtures.shortLastSection(),
            title = "Última seção curta",
            type = WorkType.NOVELS,
            flow = ReaderFlow.SCROLL,
        )

        val initial = awaitState("Expected both sections to load in Scroll with last section shorter than screen") { state ->
            state.optBoolean("ready") &&
                state.getBoolean("scrolled") &&
                state.getInt("units") == 2 &&
                state.getInt("loaded") == 2 &&
                state.getInt("lastTextLength") > 0 &&
                state.getDouble("lastViewSize") > 0.0 &&
                state.getDouble("lastViewSize") < state.getDouble("size")
        }
        assertFalse("Expected book to open above the bottom in Scroll mode, got $initial", initial.getBoolean("atEnd"))

        var steps = 0
        while (steps < 12 && !paginatorState().getBoolean("atEnd")) {
            steps++
            val beforeSaves = saves.size
            compose.pageAction(R.string.reader_next_page)
            compose.waitForIdle()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (saves.size == beforeSaves && !paginatorState().getBoolean("atEnd") && System.nanoTime() < deadline) {
                Thread.sleep(100)
            }
        }
        // Let the paginator's 100 ms turn lock and 250 ms debounced scroll relocate settle.
        Thread.sleep(500)

        val atBottom = paginatorState()
        assertTrue("Expected Scroll mode to reach the bottom, got $atBottom", atBottom.getBoolean("atEnd"))
        assertTrue(
            "Expected last section shorter than the viewport, got $atBottom",
            atBottom.getDouble("lastViewSize") > 0.0 && atBottom.getDouble("lastViewSize") < atBottom.getDouble("size"),
        )
        assertTrue(
            "Expected primary unit to stay on the penultimate section at the bottom, got $atBottom",
            atBottom.getInt("unit") < atBottom.getInt("units") - 1,
        )
        assertFalse("End block should not show before pressing Next page at the bottom", endBlockShows())

        messages.clear()
        compose.pageAction(R.string.reader_next_page)
        compose.waitForIdle()

        assertTrue(
            "Expected ReaderMessage.End after Next page at the bottom of Scroll; state=$atBottom, after=${paginatorState()}",
            awaitEndMessage(),
        )
        compose.waitUntil(15_000) { endBlockShows() }
        compose.onNodeWithText(endOfBook()).assertExists()
        compose.waitUntil(15_000) { saves.lastOrNull()?.readMark != null }
        val read = saves.last()
        assertEquals(ReadMarkSource.READ_TO_END, read.readMark?.source)
        assertEquals(1, read.completeReads)
    }
}
