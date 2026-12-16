package app.kamayoq.android

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderChapters
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.SplitReading
import app.kamayoq.core.reader.TextReading
import app.kamayoq.data.SplitContents
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Reopening a saved place inside a large section (> 512 KiB) that foliate-js splits into chunks.
@RunWith(AndroidJUnit4::class)
class TextReaderChunkPlaceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val splitSaves = CopyOnWriteArrayList<SplitReading.Saved>()

    private fun openArchive(name: String, book: ByteArray): EpubArchive {
        file = File(compose.activity.cacheDir, name).apply { writeBytes(book) }
        return EpubArchive.open(checkNotNull(file)).also { archive = it }
    }

    @After
    fun closeBook() {
        // Release the screen before the archive: a WebView may still be reading an entry.
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
    }

    private fun detachReader() {
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        messages.clear()
        splitSaves.clear()
    }

    private fun showSplit(
        opened: EpubArchive,
        chapters: ReaderChapters,
        chapter: Int,
        savedAtOpened: ChapterProgress = ChapterProgress.NEVER_OPENED,
    ) {
        val reading = SplitReading(
            List(chapters.keys.size) { if (it == chapter) savedAtOpened else ChapterProgress.NEVER_OPENED },
            chapter,
            "emulator",
        )
        val session = SplitText(reading, chapters) { splitSaves += it }
        compose.runOnUiThread {
            compose.activity.setContent {
                TextReader(
                    opened,
                    "Novela desigual",
                    session,
                    onBack = {},
                    onMessage = messages::add,
                    type = WorkType.NOVELS,
                    end = TextEnd.Chapter(null) {},
                )
            }
        }
        awaitRestored()
    }

    private fun showWhole(opened: EpubArchive, saved: TextPosition?) {
        compose.runOnUiThread {
            compose.activity.setContent {
                TextReader(
                    opened,
                    "Novela de posições",
                    TextReading(saved, "emulator"),
                    onSave = {},
                    onBack = {},
                    onMessage = messages::add,
                )
            }
        }
        awaitRestored()
    }

    private fun awaitRestored() {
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

    private fun evaluateString(script: String): String =
        JSONTokener(evaluate(script)).nextValue() as String

    private fun evaluateInt(script: String): Int = evaluate(script).toInt()

    private fun visibleText(): String =
        evaluateString("document.querySelector('foliate-view').lastLocation?.range?.toString() ?? ''")

    private fun currentCfi(): String =
        evaluateString("document.querySelector('foliate-view').lastLocation?.cfi ?? ''")

    private fun unitOfLocation(): Int = evaluateInt(
        "(() => { const v = document.querySelector('foliate-view'); " +
            "const doc = v?.lastLocation?.range?.startContainer?.getRootNode?.(); " +
            "return doc ? v.renderer.unitIndexOf(doc) : -1 })()",
    )

    private fun waitForText(text: String, timeoutSeconds: Long = 5): String {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        var shown = visibleText()
        while (!shown.contains(text) && System.nanoTime() < deadline) {
            Thread.sleep(300)
            shown = visibleText()
        }
        return shown
    }

    @Test
    fun `dado um capítulo de romance compilado dividido entre pedaços com o lugar salvo no pedaço seguinte dentro de span quando reabro esse capítulo então a tela mostra o trecho salvo`() {
        val opened = openArchive("chunk-span.epub", EpubFixtures.unevenCompiled())
        val contents = SplitContents.of(opened)
        val chapters = ReaderChapters(contents.chapters.map { it.key }, contents.chapterOfItem)

        showSplit(opened, chapters, chapter = 0)

        // The last chapter whose heading sits in chunk 0; in unevenCompiled() chapters 1..20 wrap
        // every word in a <span>, so reading into chunk 1 saves a CFI inside a <span>.
        val last = evaluateInt(
            "Math.max(...[...document.querySelector('foliate-view').renderer.getContents()[0].doc.querySelectorAll('h2[id]')].map(heading => Number(heading.id.slice(4))))",
        )
        assertTrue("Expected a spanned chapter (<= 20) crossing the first chunk boundary, got $last", last in 2..20)
        val chapter = last - 1

        evaluate("document.querySelector('foliate-view').goTo('OEBPS/s1.xhtml#cap-$last'); null")
        val jumpDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (splitSaves.none { it.chapter == chapter } && System.nanoTime() < jumpDeadline) Thread.sleep(200)
        assertTrue("Did not land on chapter $last before turning pages", splitSaves.any { it.chapter == chapter })
        splitSaves.clear()

        var savedInNextChunk: SplitReading.Saved? = null
        for (step in 1..80) {
            val unit = unitOfLocation()
            val cfi = currentCfi()
            val latest = splitSaves.lastOrNull()
            val latestCfi = (latest?.progress?.position as? TextPosition)?.cfi
            if (unit > 0 && latest?.chapter == chapter && latestCfi == cfi && cfi.isNotEmpty()) {
                savedInNextChunk = latest
                break
            }
            val before = splitSaves.size
            compose.pageAction(R.string.reader_next_page)
            compose.waitForIdle()
            val waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (splitSaves.size == before && System.nanoTime() < waitUntil) Thread.sleep(100)
        }

        val saved = checkNotNull(savedInNextChunk) {
            "Did not reach a later chunk inside chapter $last; unit=${unitOfLocation()}, saves=${splitSaves.map { it.chapter }}"
        }
        val savedCfi = (saved.progress.position as TextPosition).cfi
        val savedUnit = unitOfLocation()
        val savedWord = checkNotNull(Regex("m1n\\d+").find(visibleText())?.value) {
            "No word on screen in chunk $savedUnit: ${visibleText().take(200)}"
        }

        detachReader()
        showSplit(opened, chapters, chapter = chapter, savedAtOpened = saved.progress)

        val shown = waitForText(savedWord)
        val unitAfterReopen = unitOfLocation()
        assertTrue(
            "Expected saved word $savedWord in chunk $savedUnit (cfi=$savedCfi), " +
                "but reopened in chunk $unitAfterReopen showing: ${shown.take(200)}",
            shown.contains(savedWord),
        )
    }

    @Test
    fun `dado uma seção grande dividida em pedaços com o lugar salvo no último parágrafo do primeiro pedaço quando reabro o livro então a tela mostra esse parágrafo`() {
        val opened = openArchive("chunk-boundary.epub", EpubFixtures.positionsCompiled())

        showWhole(opened, saved = null)

        val probe = JSONObject(
            evaluateString(
                "(() => { " +
                    "const view = document.querySelector('foliate-view'); " +
                    "const doc = view.renderer.getContents()[0].doc; " +
                    "const lastEl = [...doc.body.children].findLast(el => !el.hasAttribute('data-foliate-chunk') && el.firstChild?.nodeType === 3 && el.textContent.trim()); " +
                    "const textNode = lastEl.firstChild; " +
                    "const words = [...textNode.nodeValue.matchAll(/m1n\\d+/g)]; " +
                    "const chosen = words[Math.floor(words.length / 2)]; " +
                    "const range = doc.createRange(); " +
                    "range.setStart(textNode, chosen.index); " +
                    "range.setEnd(textNode, chosen.index + chosen[0].length); " +
                    "return JSON.stringify({ " +
                    "cfi: view.getCFI(0, range), " +
                    "word: chosen[0], " +
                    "nextChunk: lastEl.nextElementSibling?.getAttribute('data-foliate-chunk') ?? '', " +
                    "units: view.renderer.sections.length " +
                    "}); })()",
            ),
        )
        assertTrue("Expected the section to be split into chunks, got ${probe.getInt("units")}", probe.getInt("units") > 1)
        assertEquals("Expected the chosen paragraph to sit right before chunk 1", "1", probe.getString("nextChunk"))
        val savedCfi = probe.getString("cfi")
        val savedWord = probe.getString("word")
        val saved = TextPosition(
            section = 0,
            sections = 1,
            cfi = savedCfi,
            fraction = BasisPoints.fromStored(3_000),
            at = Instant.parse("2026-12-15T12:00:00Z"),
            device = "emulator",
        )

        detachReader()
        showWhole(opened, saved = saved)

        val shown = waitForText(savedWord)
        val unitAfterReopen = unitOfLocation()
        assertEquals(
            "Expected saved paragraph in chunk 0 (cfi=$savedCfi, word=$savedWord), " +
                "but reopened in chunk $unitAfterReopen showing: ${shown.take(200)}",
            0,
            unitAfterReopen,
        )
        assertTrue(
            "Expected saved word $savedWord in chunk 0 (cfi=$savedCfi), " +
                "but reopened in chunk $unitAfterReopen showing: ${shown.take(200)}",
            shown.contains(savedWord),
        )
    }
}
