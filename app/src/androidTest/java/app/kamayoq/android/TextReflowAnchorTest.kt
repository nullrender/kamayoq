package app.kamayoq.android

import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.PageLook
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.PageThemes
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.ReadingFont
import app.kamayoq.core.reader.ShownLook
import app.kamayoq.core.reader.TextEdit
import app.kamayoq.core.reader.TextScope
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Paginated reflow anchor: when a font change pushes the old page's start into
// the last four lines (or last quarter) of a column while most of the passage
// moves to the next page, the reader advances one page and keeps the anchor
// frozen across subsequent look changes so returning to the original look lands
// back on the original page.
@RunWith(AndroidJUnit4::class)
class TextReflowAnchorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val console = CopyOnWriteArrayList<String>()
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var archive: EpubArchive? = null
    private lateinit var webView: WebView

    private fun shown(settings: TextSettings) =
        ShownLook(settings.effective(), PageThemes.colors(PageTheme.DARK, systemDark = true))

    private fun open(file: File, position: String? = null) {
        messages.clear()
        val opened = EpubArchive.open(file).also { archive = it }
        scenario = ActivityScenario.launch(ComponentActivity::class.java).apply {
            onActivity { activity ->
                webView = WebView(activity)
                val width = (S24_WIDTH_DP * activity.resources.displayMetrics.density).toInt()
                activity.setContentView(
                    FrameLayout(activity).apply {
                        addView(webView, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT))
                    },
                )
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        console += "${message.messageLevel()}: ${message.message()}"
                        return true
                    }
                }
                val look = shown(TextSettings.DEFAULT)
                webView.loadReaderPage(
                    ReaderClient(activity.assets, ReaderBook(opened, token = "reflow1", position = position, look = look)),
                    messages::add,
                )
            }
        }
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> {
                    awaitFontsAndSettle()
                    return
                }
                is ReaderMessage.Failed, is ReaderMessage.Refused ->
                    throw AssertionError("Reader said: $message; console: $console")
                else -> Unit
            }
        }
        throw AssertionError("No restore arrived; console: $console")
    }

    private fun closeBook() {
        scenario?.onActivity { webView.destroy() }
        scenario?.close()
        scenario = null
        archive?.close()
        archive = null
    }

    @After
    fun close() = closeBook()

    private fun evaluate(script: String): String {
        val answer = CompletableFuture<String>()
        instrumentation.runOnMainSync { webView.evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS).trim('"')
    }

    private fun awaitFontsAndSettle() {
        evaluate(ReflowAnchorProbe.AWAIT_FONTS_SCRIPT)
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline && evaluate("String(globalThis.fontsSettled === true)") != "true") {
            SystemClock.sleep(150)
        }
        SystemClock.sleep(2_500)
    }

    private fun turn() {
        evaluate("document.querySelector('foliate-view').next(); null")
        SystemClock.sleep(500)
    }

    private fun section() = evaluate("String(document.querySelector('foliate-view').renderer.primaryIndex)")

    private fun applyLook(settings: TextSettings) {
        instrumentation.runOnMainSync { webView.applyLook(PageLook.command(shown(settings))) }
        awaitFontsAndSettle()
    }

    private fun book(): File {
        val font = instrumentation.context.assets.open("fonts/SourceSerif4-Regular.otf").use { it.readBytes() }
        return File(instrumentation.targetContext.cacheDir, "reflow-anchor.epub")
            .apply { writeBytes(EpubFixtures.ownFont(font, openType = true, firstChapter = 40)) }
    }

    // Finds a page in the first chapter whose start falls cleanly inside the
    // footer guard (<= 3.5 lines and <= 22 % of column height) with its midpoint
    // on the next page once one of the panel's fonts is applied, so the test
    // does not depend on a fixed screen height.
    private fun calibrateFooterCase(file: File): ReflowAnchorProbe.Calibration {
        open(file)
        try {
            evaluate("globalThis.samples = []; null")
            for (pageIndex in 1..16) {
                turn()
                if (section() != "0") break
                evaluate(
                    "globalThis.samples.push({ pageIndex: $pageIndex, " +
                        "range: document.querySelector('foliate-view').lastLocation.range.cloneRange() }); null",
                )
            }
            for (font in ReflowAnchorProbe.CANDIDATE_FONTS) {
                val chosen = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(font))
                applyLook(chosen)
                val found = evaluate(ReflowAnchorProbe.FIND_FOOTER_CASE_SCRIPT)
                if (found.isNotEmpty()) {
                    val parts = found.split('|')
                    return ReflowAnchorProbe.Calibration(font, parts[0].toInt(), found)
                }
            }
            throw AssertionError("Could not calibrate a footer page in 16 pages; console: $console")
        } finally {
            closeBook()
        }
    }

    @Test
    fun `dado uma página cujo começo cai nas últimas quatro linhas após trocar a letra quando a letra muda então a maior parte do texto antigo continua na tela`() {
        val file = book()
        val calibration = calibrateFooterCase(file)

        open(file)
        repeat(calibration.pageIndex) { turn() }
        evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")
        val beforeSection = section()
        val beforeCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")

        val chosen = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(calibration.font))
        applyLook(chosen)

        val afterSection = section()
        val afterCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")
        val overlap = evaluate(ReflowAnchorProbe.OVERLAP_RATIO_SCRIPT).toDouble()
        Log.i(
            "KamayoqMeasure",
            "Reflow footer guard (${calibration.font}, cal ${calibration.details}): " +
                "section $beforeSection->$afterSection, overlap=$overlap, before=$beforeCfi, after=$afterCfi",
        )
        assertEquals("Section changed after font reflow", beforeSection, afterSection)
        assertTrue(
            "Expected at least 50 % of the previous page to stay on screen, got $overlap " +
                "(font ${calibration.font}, calibration ${calibration.details}, before $beforeCfi, after $afterCfi)",
            overlap >= 0.5,
        )
    }

    @Test
    fun `dado uma página que avançou do rodapé ao trocar a letra quando testo várias letras e volto para a inicial então volto exatamente para a página original`() {
        val file = book()
        val calibration = calibrateFooterCase(file)

        open(file)
        repeat(calibration.pageIndex) { turn() }
        evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")
        val originalCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")

        // First change triggers the footer guard and waits long enough for the
        // 250 ms debounced container-scroll listener to run.
        applyLook(TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(calibration.font)))
        val overlapAfterFirst = evaluate(ReflowAnchorProbe.OVERLAP_RATIO_SCRIPT).toDouble()
        val startStillOnScreen = evaluate(ReflowAnchorProbe.START_ON_SCREEN_SCRIPT)
        assertTrue(
            "Expected the footer guard to keep at least 50 % of the old page on screen, got $overlapAfterFirst " +
                "(calibration ${calibration.details})",
            overlapAfterFirst >= 0.5,
        )
        assertEquals("Expected the footer guard to advance past the start line", "false", startStillOnScreen)

        // Second change exercises another debounced scroll before returning.
        val otherFont = if (calibration.font == ReadingFont.ATKINSON) ReadingFont.PLEX else ReadingFont.ATKINSON
        applyLook(TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(otherFont)))

        // Returning to the initial look must restore the exact original page without drift.
        applyLook(TextSettings.DEFAULT)
        val returnedCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")
        assertEquals("Returning to the initial font drifted away from the original page", originalCfi, returnedCfi)
    }

    private companion object {
        const val S24_WIDTH_DP = 384
    }
}

internal object ReflowAnchorProbe {
    // Non-default panel fonts with distinct widths (narrow serif, wide sans, medium serif).
    val CANDIDATE_FONTS = listOf(ReadingFont.GARAMOND, ReadingFont.ATKINSON, ReadingFont.PLEX)

    data class Calibration(val font: ReadingFont, val pageIndex: Int, val details: String)

    const val AWAIT_FONTS_SCRIPT =
        "(() => { globalThis.fontsSettled = false; " +
            "const doc = document.querySelector('foliate-view')?.renderer?.getContents()?.find(c => c.index === 0)?.doc; " +
            "if (!doc) { globalThis.fontsSettled = true; return null; } " +
            "doc.fonts.ready.then(() => { globalThis.fontsSettled = true; }); return null; })()"

    const val FIND_FOOTER_CASE_SCRIPT =
        "(() => { " +
            "const view = document.querySelector('foliate-view'); " +
            "const pageSize = view.renderer.size; " +
            "const doc = view.renderer.getContents().find(c => c.index === 0)?.doc; " +
            "if (!doc || !pageSize) return ''; " +
            "const rootStyle = doc.defaultView.getComputedStyle(doc.documentElement); " +
            "const rootRect = doc.documentElement.getBoundingClientRect(); " +
            "const marginTop = parseFloat(rootStyle.getPropertyValue('--page-margin-top')) || 0; " +
            "const marginBottom = parseFloat(rootStyle.getPropertyValue('--page-margin-bottom')) || 0; " +
            "const availableHeight = parseFloat(rootStyle.getPropertyValue('--available-height')) || (rootRect.height - marginTop - marginBottom); " +
            "const pageBottom = rootRect.bottom - marginBottom; " +
            "const lineHeightOf = node => { " +
                "let el = node.nodeType === 1 ? node : node.parentElement; " +
                "while (el && el !== doc.body) { " +
                    "const disp = doc.defaultView.getComputedStyle(el).display; " +
                    "if (disp === 'block' || disp === 'list-item' || disp === 'table-cell' || disp === 'flex' || disp === 'grid') break; " +
                    "el = el.parentElement; " +
                "} " +
                "const st = doc.defaultView.getComputedStyle(el || doc.body); " +
                "const lh = parseFloat(st.lineHeight); " +
                "if (Number.isFinite(lh) && lh > 0) return lh; " +
                "const fs = parseFloat(st.fontSize); " +
                "return Number.isFinite(fs) && fs > 0 ? fs * 1.4 : 0; " +
            "}; " +
            "const midpointRect = range => { " +
                "const root = range.commonAncestorContainer; " +
                "const nodes = []; " +
                "if (root.nodeType === 3) { nodes.push(root); } else { " +
                    "const w = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT); " +
                    "for (let n = w.nextNode(); n; n = w.nextNode()) nodes.push(n); " +
                "} " +
                "const parts = []; let total = 0; " +
                "for (const n of nodes) { " +
                    "if (!range.intersectsNode(n)) continue; " +
                    "const s = n === range.startContainer ? range.startOffset : 0; " +
                    "const e = n === range.endContainer ? range.endOffset : n.length; " +
                    "if (e <= s) continue; " +
                    "parts.push({ node: n, start: s, len: e - s }); total += e - s; " +
                "} " +
                "if (!total) return null; " +
                "let target = Math.floor(total / 2); " +
                "for (const p of parts) { " +
                    "if (target < p.len) { " +
                        "const r = doc.createRange(); " +
                        "r.setStart(p.node, p.start + target); r.setEnd(p.node, p.start + target + 1); " +
                        "const rect = Array.from(r.getClientRects()).find(x => x.width > 0 && x.height > 0); " +
                        "if (rect) return rect; " +
                    "} " +
                    "target -= p.len; " +
                "} " +
                "return null; " +
            "}; " +
            "for (const s of globalThis.samples || []) { " +
                "const startRect = Array.from(s.range.getClientRects()).find(r => r.width > 0 && r.height > 0); " +
                "const midRect = midpointRect(s.range); " +
                "if (!startRect || !midRect) continue; " +
                "const startPage = Math.floor(startRect.left / pageSize + 0.01); " +
                "const midPage = Math.floor(midRect.left / pageSize + 0.01); " +
                "const remainingHeight = pageBottom - startRect.top; " +
                "const lineHeight = lineHeightOf(s.range.startContainer); " +
                "const safeLimit = Math.min(3.5 * lineHeight, availableHeight * 0.22); " +
                "if (midPage > startPage && remainingHeight > 0 && remainingHeight <= safeLimit) { " +
                    "return s.pageIndex + '|' + Math.round(remainingHeight) + '|' + Math.round(lineHeight) + '|' + " +
                        "Math.round(availableHeight) + '|' + startPage + '|' + midPage; " +
                "} " +
            "} " +
            "return ''; " +
        "})()"

    const val OVERLAP_RATIO_SCRIPT =
        "(() => { " +
            "const visible = document.querySelector('foliate-view')?.lastLocation?.range; " +
            "const anchor = globalThis.anchor; " +
            "if (!visible || !anchor) return '0'; " +
            "const doc = anchor.startContainer.ownerDocument; " +
            "if (visible.startContainer.ownerDocument !== doc) return '0'; " +
            "if (visible.compareBoundaryPoints(Range.START_TO_END, anchor) <= 0 " +
                "|| visible.compareBoundaryPoints(Range.END_TO_START, anchor) >= 0) return '0'; " +
            "const inter = doc.createRange(); " +
            "if (visible.compareBoundaryPoints(Range.START_TO_START, anchor) >= 0) " +
                "inter.setStart(visible.startContainer, visible.startOffset); " +
            "else inter.setStart(anchor.startContainer, anchor.startOffset); " +
            "if (visible.compareBoundaryPoints(Range.END_TO_END, anchor) <= 0) " +
                "inter.setEnd(visible.endContainer, visible.endOffset); " +
            "else inter.setEnd(anchor.endContainer, anchor.endOffset); " +
            "const total = anchor.toString().replace(/\\s+/g, ' ').trim().length; " +
            "const shown = inter.toString().replace(/\\s+/g, ' ').trim().length; " +
            "return String(total > 0 ? shown / total : 0); " +
        "})()"

    const val START_ON_SCREEN_SCRIPT =
        "(() => { const range = document.querySelector('foliate-view').lastLocation.range; " +
            "return String(range.comparePoint(anchor.startContainer, anchor.startOffset) === 0) })()"
}
