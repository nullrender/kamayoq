package app.kamayoq.android

import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderFlow
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.RelocateReason
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Large sections (> 512 KiB) split into chunks must release their paginator caches and EPUB Loader
// entries once none of their chunk views remain mounted, and still reopen cleanly when visited again.
@RunWith(AndroidJUnit4::class)
class ReaderChunkRetentionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class ChunkRetention(
        val cachedSpines: List<Int>,
        val splitSpines: List<Int>,
        val mountedSpines: List<Int>,
        val mountedUnits: List<Int>,
        val raw: String,
    )

    private class LoaderRetention(
        val cachedHrefs: List<String>,
        val xhtmlHrefs: List<String>,
        val refCounts: Map<String, Int>,
        val raw: String,
    )

    private class Session(
        val webView: WebView,
        val messages: LinkedBlockingQueue<ReaderMessage>,
        val log: CopyOnWriteArrayList<ReaderMessage>,
        val console: CopyOnWriteArrayList<String>,
    )

    private fun withBook(
        name: String,
        epub: ByteArray,
        flow: ReaderFlow = ReaderFlow.PAGES,
        section: Int? = null,
        check: (Session) -> Unit,
    ) {
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, name).apply { writeBytes(epub) }
        val messages = LinkedBlockingQueue<ReaderMessage>()
        val log = CopyOnWriteArrayList<ReaderMessage>()
        try {
            EpubArchive.open(file).use { archive ->
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    lateinit var session: Session
                    scenario.onActivity { activity ->
                        val client = ReaderClient(
                            activity.assets,
                            ReaderBook(archive, token = "retention1", position = null, flow = flow, section = section),
                        )
                        val webView = WebView(activity)
                        val console = CopyOnWriteArrayList<String>()
                        activity.setContentView(webView)
                        webView.webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                console += "${message.messageLevel()}: ${message.message()}"
                                return true
                            }
                        }
                        webView.loadReaderPage(client) { message ->
                            log += message
                            messages += message
                        }
                        session = Session(webView, messages, log, console)
                    }
                    try {
                        check(session)
                    } finally {
                        scenario.onActivity { activity ->
                            activity.setContentView(FrameLayout(activity))
                            session.webView.destroy()
                        }
                    }
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun Session.evaluate(script: String): String {
        val answer = CompletableFuture<String>()
        instrumentation.runOnMainSync { webView.evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS)
    }

    private fun Session.evaluateString(script: String): String =
        JSONTokener(evaluate(script)).nextValue() as String

    private fun Session.awaitRestored() {
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < deadline) {
            val message = messages.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (message is ReaderMessage.Failed || message is ReaderMessage.Refused) {
                throw AssertionError("Reader failed on open: $message; console: $console")
            }
            if (message == ReaderMessage.Restored) return
        }
        throw AssertionError("No restore arrived in 60 s; console: $console")
    }

    private fun Session.settle() {
        val deadline = SystemClock.uptimeMillis() + 15_000
        var seen = log.size
        while (SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(500)
            if (log.size == seen) return
            seen = log.size
        }
    }

    private fun Session.move(script: String, reason: RelocateReason, section: Int? = null): ReaderMessage.Relocated {
        repeat(12) {
            evaluate("$script; null")
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < deadline) {
                val message = messages.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (message is ReaderMessage.Failed || message is ReaderMessage.Refused) {
                    throw AssertionError("Reader said: $message; console: $console")
                }
                if (message is ReaderMessage.Relocated && message.reason == reason && (section == null || message.section == section)) {
                    return message
                }
            }
        }
        throw AssertionError("No ${reason.wire} move (section=$section) after 12 tries; console: $console")
    }

    private fun Session.awaitUnitRendered(unit: Int, seconds: Long = 20) {
        val deadline = SystemClock.uptimeMillis() + seconds * 1_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (evaluate("document.querySelector('foliate-view').renderer.unitSpan($unit) !== null") == "true") return
            Thread.sleep(200)
        }
        throw AssertionError("Unit $unit did not render in $seconds s; chunks=${chunkRetention().raw}; console: $console")
    }

    private fun Session.primaryUnitIndex(): Int =
        evaluate("document.querySelector('foliate-view').renderer.primaryUnitIndex").toInt()

    private fun Session.visibleText(): String =
        evaluateString("document.querySelector('foliate-view').lastLocation?.range?.toString() ?? ''")

    private fun Session.chunkRetention(): ChunkRetention {
        val raw = evaluateString("JSON.stringify(document.querySelector('foliate-view').renderer.chunkRetention())")
        val json = JSONObject(raw)
        return ChunkRetention(
            cachedSpines = json.getJSONArray("cachedSpines").toIntList(),
            splitSpines = json.getJSONArray("splitSpines").toIntList(),
            mountedSpines = json.getJSONArray("mountedSpines").toIntList(),
            mountedUnits = json.getJSONArray("mountedUnits").toIntList(),
            raw = raw,
        )
    }

    private fun Session.loaderRetention(): LoaderRetention {
        val raw = evaluateString("JSON.stringify(document.querySelector('foliate-view').book.loaderRetention())")
        val json = JSONObject(raw)
        return LoaderRetention(
            cachedHrefs = json.getJSONArray("cachedHrefs").toStringList(),
            xhtmlHrefs = json.getJSONArray("xhtmlHrefs").toStringList(),
            refCounts = json.getJSONObject("refCounts").toIntMap(),
            raw = raw,
        )
    }

    private fun JSONArray.toIntList(): List<Int> = List(length()) { getInt(it) }

    private fun JSONArray.toStringList(): List<String> = List(length()) { getString(it) }

    private fun JSONObject.toIntMap(): Map<String, Int> = buildMap {
        val names = keys()
        while (names.hasNext()) {
            val key = names.next()
            put(key, getInt(key))
        }
    }

    private fun assertSectionReleased(spine: Int, chunks: ChunkRetention, loader: LoaderRetention, context: String) {
        val number = spine + 1
        val href = "OEBPS/s$number.xhtml"
        val css = "OEBPS/styles/s$number.css"
        assertFalse(
            "Expected #chunkCache to release section $spine ($context); chunks=${chunks.raw}",
            spine in chunks.cachedSpines,
        )
        assertFalse(
            "Expected #splits to release section $spine ($context); chunks=${chunks.raw}",
            spine in chunks.splitSpines,
        )
        assertFalse(
            "Expected Loader to revoke $href ($context); loader=${loader.raw}",
            href in loader.cachedHrefs,
        )
        assertFalse(
            "Expected Loader to revoke child stylesheet $css ($context); loader=${loader.raw}",
            css in loader.cachedHrefs,
        )
        assertFalse(
            "Expected Loader to drop cached XHTML for $href ($context); loader=${loader.raw}",
            href in loader.xhtmlHrefs,
        )
        assertFalse(
            "Expected Loader to drop refCount for $href ($context); loader=${loader.raw}",
            href in loader.refCounts,
        )
    }

    @Test
    fun `dado um livro com várias seções grandes quando pulo de uma seção grande para outras adiante então as seções deixadas para trás soltam seus caches no paginator e no loader`() {
        withBook("large-sections-jump.epub", EpubFixtures.largeSections()) { session ->
            session.awaitRestored()
            session.settle()

            val initialChunks = session.chunkRetention()
            val initialLoader = session.loaderRetention()
            assertTrue("Expected section 0 mounted on open; chunks=${initialChunks.raw}", 0 in initialChunks.mountedSpines)
            assertTrue("Expected section 0 in #chunkCache; chunks=${initialChunks.raw}", 0 in initialChunks.cachedSpines)
            assertTrue("Expected section 0 in #splits; chunks=${initialChunks.raw}", 0 in initialChunks.splitSpines)
            assertTrue("Expected OEBPS/s1.xhtml in Loader cache; loader=${initialLoader.raw}", "OEBPS/s1.xhtml" in initialLoader.cachedHrefs)
            assertTrue("Expected OEBPS/styles/s1.css in Loader cache; loader=${initialLoader.raw}", "OEBPS/styles/s1.css" in initialLoader.cachedHrefs)
            assertTrue("Expected OEBPS/s1.xhtml in Loader XHTML cache; loader=${initialLoader.raw}", "OEBPS/s1.xhtml" in initialLoader.xhtmlHrefs)
            assertNotNull("Expected OEBPS/s1.xhtml refCount; loader=${initialLoader.raw}", initialLoader.refCounts["OEBPS/s1.xhtml"])

            // Jump to an anchored chapter inside section 1 (splits before load()) and then to section 2.
            session.messages.clear()
            session.move("document.querySelector('foliate-view').goTo('OEBPS/s2.xhtml#cap-2-15')", RelocateReason.NAVIGATION, section = 1)
            session.settle()

            val middleChunks = session.chunkRetention()
            val middleLoader = session.loaderRetention()
            assertTrue("Expected section 1 mounted after jump; chunks=${middleChunks.raw}", 1 in middleChunks.mountedSpines)
            assertTrue("Expected OEBPS/s2.xhtml in Loader cache; loader=${middleLoader.raw}", "OEBPS/s2.xhtml" in middleLoader.cachedHrefs)

            session.messages.clear()
            session.move("document.querySelector('foliate-view').goTo('OEBPS/s3.xhtml#cap-3-15')", RelocateReason.NAVIGATION, section = 2)
            session.settle()

            val farChunks = session.chunkRetention()
            val farLoader = session.loaderRetention()
            assertEquals("Expected only section 2 mounted after jumping far ahead; chunks=${farChunks.raw}", listOf(2), farChunks.mountedSpines)
            assertSectionReleased(0, farChunks, farLoader, "after jumping to section 2")
            assertSectionReleased(1, farChunks, farLoader, "after jumping to section 2")

            // Reopening a released section must still locate and display the requested chapter.
            session.messages.clear()
            session.move("document.querySelector('foliate-view').goTo('OEBPS/s1.xhtml#cap-1-25')", RelocateReason.NAVIGATION, section = 0)
            session.settle()
            val shown = session.visibleText()
            assertTrue("Expected reopened chapter 25 of section 1 on screen, got: ${shown.take(200)}", "Capítulo 25" in shown)
        }
    }

    @Test
    fun `dado um livro com várias seções grandes quando avanço além da janela de descarga para a seção seguinte então a seção deixada para trás solta seus caches no paginator e no loader`() {
        withBook("large-sections-trim.epub", EpubFixtures.largeSections()) { session ->
            session.awaitRestored()
            session.settle()

            val s0LastUnit = session.evaluate(
                "document.querySelector('foliate-view').renderer.sections.findLastIndex(s => s.id === 'OEBPS/s1.xhtml')",
            ).toInt()
            val s1FirstUnit = s0LastUnit + 1
            val s1SecondUnit = s1FirstUnit + 1
            assertTrue("Expected section 0 to be split into chunks, got last unit $s0LastUnit", s0LastUnit >= 2)
            assertEquals(
                "OEBPS/s2.xhtml",
                session.evaluateString("document.querySelector('foliate-view').renderer.sections[$s1FirstUnit]?.id ?? ''"),
            )
            assertEquals(
                "OEBPS/s2.xhtml",
                session.evaluateString("document.querySelector('foliate-view').renderer.sections[$s1SecondUnit]?.id ?? ''"),
            )

            // Land at the end of section 0 so #fillVisibleArea preloads section 1 chunk 0 right behind it.
            session.messages.clear()
            session.move("document.querySelector('foliate-view').renderer.goTo({ index: 0, anchor: 1 })", RelocateReason.NAVIGATION, section = 0)
            session.awaitUnitRendered(s1FirstUnit)

            // Turn forward into section 1 chunk 0 while section 0's trailing chunk stays mounted behind.
            var entered = 0
            while (entered < 5 && session.primaryUnitIndex() != s1FirstUnit) {
                entered++
                session.messages.clear()
                session.move("kamayoqReader.next()", RelocateReason.PAGE)
            }
            assertEquals("Expected to enter first chunk of section 1", s1FirstUnit, session.primaryUnitIndex())
            assertTrue(
                "Expected section 0 trailing chunk to stay mounted right behind section 1; chunks=${session.chunkRetention().raw}",
                s0LastUnit in session.chunkRetention().mountedUnits,
            )

            // Move to the end of section 1 chunk 0 inside the already-mounted view so #fillVisibleArea
            // preloads section 1 chunk 1 while keeping section 0's trailing chunk mounted until the trim.
            val lastParagraph = session.evaluate(
                "(() => { const doc = document.querySelector('foliate-view').renderer.getContents().find(c => c.index === 1).doc; " +
                    "return [...doc.querySelectorAll('p')].findLastIndex(p => !p.hasAttribute('data-foliate-chunk') && p.textContent.trim()) })()",
            ).toInt()
            assertTrue("Expected a real paragraph in section 1 chunk 0, got $lastParagraph", lastParagraph >= 0)
            session.messages.clear()
            session.move(
                "document.querySelector('foliate-view').renderer.goTo({ index: 1, anchor: doc => doc.querySelectorAll('p')[$lastParagraph] })",
                RelocateReason.NAVIGATION,
                section = 1,
            )
            session.awaitUnitRendered(s1SecondUnit)
            assertTrue(
                "Expected section 0 trailing chunk to remain mounted before crossing into chunk 1; chunks=${session.chunkRetention().raw}",
                s0LastUnit in session.chunkRetention().mountedUnits,
            )

            // Crossing into section 1 chunk 1 runs #detectPrimaryView -> #trimDistantViews over section 0.
            var crossed = 0
            while (crossed < 8 && session.primaryUnitIndex() != s1SecondUnit) {
                crossed++
                session.messages.clear()
                session.move("kamayoqReader.next()", RelocateReason.PAGE)
            }
            assertEquals("Expected to enter second chunk of section 1", s1SecondUnit, session.primaryUnitIndex())
            session.settle()

            val chunks = session.chunkRetention()
            val loader = session.loaderRetention()
            assertFalse(
                "Expected #trimDistantViews to unmount section 0 after moving across chunk 0 of section 1; chunks=${chunks.raw}",
                0 in chunks.mountedSpines,
            )
            assertTrue("Expected section 1 to stay mounted; chunks=${chunks.raw}", 1 in chunks.mountedSpines)
            assertSectionReleased(0, chunks, loader, "after #trimDistantViews dropped section 0")
        }
    }

    @Test
    fun `dado uma seção grande com pedaços finais vazios aberta em Rolar no começo da seção seguinte quando rolo perto do topo e para cima então o fim da seção grande aparece sem dividir de novo a cada rolagem`() {
        withBook(
            name = "wrapped-large-section-scroll.epub",
            epub = EpubFixtures.wrappedLargeSection(),
            flow = ReaderFlow.SCROLL,
            section = 1,
        ) { session ->
            session.awaitRestored()
            session.settle()

            assertEquals(
                "scrolled",
                session.evaluateString("document.querySelector('foliate-view').renderer.getAttribute('flow') ?? ''"),
            )
            val s0Units = session.evaluate(
                "document.querySelector('foliate-view').renderer.sections.filter(s => s.id === 'OEBPS/s1.xhtml').length",
            ).toInt()
            assertTrue("Expected section 0 to be split into multiple chunks, got $s0Units", s0Units >= 2)
            assertEquals(
                1,
                session.evaluate("document.querySelector('foliate-view').lastLocation?.section?.current ?? -1").toInt(),
            )

            // Count every new split of section 0 while scrolling near the top of section 1.
            // #splitSection reads book.sections[0].load and loadContent directly, whereas mounting a
            // chunk view calls the spread copy stored in renderer.sections.
            assertEquals(
                "true",
                session.evaluate(
                    "(() => {" +
                        "const view = document.querySelector('foliate-view');" +
                        "const section = view.book.sections[0];" +
                        "const originalLoad = section.load;" +
                        "const originalContent = section.loadContent;" +
                        "window.__splitStats = { count: 0, inFlight: 0, stabilized: 0 };" +
                        "view.renderer.addEventListener('stabilized', () => { window.__splitStats.stabilized++ });" +
                        "section.load = (...args) => {" +
                        "window.__splitStats.count++;" +
                        "window.__splitStats.inFlight++;" +
                        "return Promise.resolve(originalLoad.apply(section, args)).finally(() => { window.__splitStats.inFlight-- });" +
                        "};" +
                        "section.loadContent = (...args) => {" +
                        "window.__splitStats.inFlight++;" +
                        "return Promise.resolve(originalContent.apply(section, args)).finally(() => { window.__splitStats.inFlight-- });" +
                        "};" +
                        "return true;" +
                        "})()",
                ),
            )

            fun scrollByAndWait(deltaPx: Int) {
                val stabilizedBefore = session.evaluate("window.__splitStats.stabilized").toInt()
                val countBefore = session.evaluate("window.__splitStats.count").toInt()
                session.evaluate(
                    "(() => {" +
                        "const c = document.querySelector('foliate-view').renderer.shadowRoot.getElementById('container');" +
                        "c.scrollTop = Math.max(0, c.scrollTop + ($deltaPx));" +
                        "return c.scrollTop;" +
                        "})()",
                )
                Thread.sleep(400)
                val deadline = SystemClock.uptimeMillis() + 15_000
                while (SystemClock.uptimeMillis() < deadline) {
                    val inFlight = session.evaluate("window.__splitStats.inFlight").toInt()
                    val countNow = session.evaluate("window.__splitStats.count").toInt()
                    val stabilizedNow = session.evaluate("window.__splitStats.stabilized").toInt()
                    if (inFlight == 0 && (countNow == countBefore || stabilizedNow > stabilizedBefore)) break
                    Thread.sleep(100)
                }
            }

            // Four small scroll steps near the top of section 1: when empty trailing chunks lose
            // their non-linear state after #releaseSplit, each scroll re-splits section 0 and drops it.
            for (delta in listOf(60, 60, -60, -60)) {
                scrollByAndWait(delta)
            }
            session.settle()

            val reSplits = session.evaluate("window.__splitStats.count").toInt()
            val afterScrollChunks = session.chunkRetention()

            // Scroll up from the start of section 1 into the end of section 0.
            session.evaluate(
                "(() => {" +
                    "const r = document.querySelector('foliate-view').renderer;" +
                    "const c = r.shadowRoot.getElementById('container');" +
                    "c.scrollTop = Math.max(0, c.scrollTop - Math.round(r.size * 0.8));" +
                    "return c.scrollTop;" +
                    "})()",
            )
            session.settle()
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < deadline) {
                if ("Fim da seção grande." in session.visibleText()) break
                Thread.sleep(200)
            }

            val shown = session.visibleText()
            val finalSection = session.evaluate("document.querySelector('foliate-view').lastLocation?.section?.current ?? -1").toInt()
            val finalChunks = session.chunkRetention()

            assertTrue(
                "Expected section 0 not to re-split on every scroll near the top, got $reSplits re-splits; chunks=${afterScrollChunks.raw}",
                reSplits <= 1,
            )
            assertTrue(
                "Expected section 0 chunk 0 mounted above section 1; chunks=${afterScrollChunks.raw}",
                0 in afterScrollChunks.mountedSpines && 0 in afterScrollChunks.mountedUnits,
            )
            assertTrue(
                "Expected the end of the large section on screen after scrolling up, got: ${shown.take(200)}; reSplits=$reSplits; chunks=${finalChunks.raw}",
                "Fim da seção grande." in shown,
            )
            assertEquals(
                "Expected relocated section 0 after scrolling up; reSplits=$reSplits; chunks=${finalChunks.raw}",
                0,
                finalSection,
            )
        }
    }
}
