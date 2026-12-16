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
import app.kamayoq.core.reader.TextNumber
import app.kamayoq.core.reader.TextScope
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.Locale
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

    private fun open(
        file: File,
        position: String? = null,
        initialSettings: TextSettings = TextSettings.DEFAULT,
        withBottomSlack: Boolean = false,
    ) {
        messages.clear()
        console.clear()
        val opened = EpubArchive.open(file).also { archive = it }
        scenario = ActivityScenario.launch(ComponentActivity::class.java).apply {
            onActivity { activity ->
                webView = WebView(activity)
                val density = activity.resources.displayMetrics.density
                val width = (S24_WIDTH_DP * density).toInt()
                val height = if (withBottomSlack) {
                    (s24SlackHeightDp(activity) * density).toInt()
                } else {
                    ViewGroup.LayoutParams.MATCH_PARENT
                }
                activity.setContentView(
                    FrameLayout(activity).apply {
                        addView(webView, FrameLayout.LayoutParams(width, height))
                    },
                )
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        console += "${message.messageLevel()}: ${message.message()}"
                        return true
                    }
                }
                val look = shown(initialSettings)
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

    private fun turnBack() {
        evaluate("document.querySelector('foliate-view').prev(); null")
        SystemClock.sleep(500)
    }

    private fun section() = evaluate("String(document.querySelector('foliate-view').renderer.primaryIndex)")

    private fun elementVisible(sectionIndex: Int, selector: String): String = evaluate(
        "(() => { " +
            "const view = document.querySelector('foliate-view'); " +
            "const doc = view.renderer.getContents().find(c => c.index === $sectionIndex)?.doc; " +
            "const el = doc?.querySelector('$selector'); " +
            "if (!el) return 'missing'; " +
            "const r = el.getBoundingClientRect(); " +
            "const ok = r.width > 0 && r.height > 0 && r.left >= view.renderer.start - 1 && r.right <= view.renderer.end + 1; " +
            "return ok + '|' + Math.round(r.left) + '|' + Math.round(r.right) + '|' + Math.round(r.width) + 'x' + Math.round(r.height) + " +
                "'|' + Math.round(view.renderer.start) + '..' + Math.round(view.renderer.end); " +
        "})()",
    )

    private fun applyLook(settings: TextSettings) {
        instrumentation.runOnMainSync { webView.applyLook(PageLook.command(shown(settings))) }
        awaitFontsAndSettle()
    }

    // Picks a WebView height that preserves 17 px of bottom slack at 18 px / 1.5
    // (27 px line-height, 48 px vertical margins): 767 dp when the emulator fits
    // it, or the tallest 48 + 27*k + 17 dp that still keeps 4 lines + slack
    // inside 25 % of the usable column height.
    private fun s24SlackHeightDp(activity: ComponentActivity): Int {
        val metrics = activity.resources.displayMetrics
        val screenHeightDp = (metrics.heightPixels / metrics.density).toInt()
        val usableBudget = minOf(S24_HEIGHT_DP, screenHeightDp - 96) - PAGE_VERTICAL_MARGINS_DP - S24_BOTTOM_SLACK_DP
        val lines = maxOf(MIN_SLACK_LINES, usableBudget / DEFAULT_LINE_HEIGHT_DP)
        return PAGE_VERTICAL_MARGINS_DP + lines * DEFAULT_LINE_HEIGHT_DP + S24_BOTTOM_SLACK_DP
    }

    private fun book(firstChapter: Int = 40): File {
        val font = instrumentation.context.assets.open("fonts/SourceSerif4-Regular.otf").use { it.readBytes() }
        return File(instrumentation.targetContext.cacheDir, "reflow-anchor-$firstChapter.epub")
            .apply { writeBytes(EpubFixtures.ownFont(font, openType = true, firstChapter = firstChapter)) }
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

    // Finds a page in the first chapter whose start lands on the exact 4th line
    // from the bottom with bottom slack pushing remainingHeight strictly above
    // 4 * lineHeight while still fitting only 4 lines (< 5 * lineHeight) and
    // staying inside 25 % of column height.
    private fun calibrateExactFourLineCase(file: File): ReflowAnchorProbe.LookCalibration {
        val candidateLooks = buildList {
            for (font in ReflowAnchorProbe.CANDIDATE_FONTS) {
                add(TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(font)))
            }
            // Fallback side margins keep line-height (27 px) and bottom slack
            // unchanged while shifting line wraps if plain font switches miss.
            for (margin in listOf(20, 28, 16, 32)) {
                for (font in ReflowAnchorProbe.CANDIDATE_FONTS) {
                    add(
                        TextSettings.DEFAULT
                            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(font))
                            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.MARGIN, margin)),
                    )
                }
            }
        }
        open(file, withBottomSlack = true)
        try {
            evaluate("globalThis.samples = []; null")
            for (pageIndex in 1..24) {
                turn()
                if (section() != "0") break
                evaluate(
                    "globalThis.samples.push({ pageIndex: $pageIndex, " +
                        "range: document.querySelector('foliate-view').lastLocation.range.cloneRange() }); null",
                )
            }
            for (chosen in candidateLooks) {
                applyLook(chosen)
                val found = evaluate(ReflowAnchorProbe.FIND_FOUR_LINE_FOOTER_CASE_SCRIPT)
                if (found.isNotEmpty()) {
                    val parts = found.split('|')
                    return ReflowAnchorProbe.LookCalibration(chosen, parts[0].toInt(), found)
                }
            }
            throw AssertionError("Could not calibrate an exact 4-line footer page in 24 pages; console: $console")
        } finally {
            closeBook()
        }
    }

    @Test
    fun `dado uma página cujo começo cai exatamente na quarta linha de baixo para cima com folga na área útil quando troco a letra então a guarda avança e mantém a maior parte do texto antigo na tela`() {
        val file = book(firstChapter = 60)
        val calibration = calibrateExactFourLineCase(file)

        open(file, withBottomSlack = true)
        repeat(calibration.pageIndex) { turn() }
        evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")
        val beforeSection = section()
        val beforeCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")

        applyLook(calibration.settings)

        val afterSection = section()
        val afterCfi = evaluate("document.querySelector('foliate-view').lastLocation.cfi")
        val overlap = evaluate(ReflowAnchorProbe.OVERLAP_RATIO_SCRIPT).toDouble()
        val startStillOnScreen = evaluate(ReflowAnchorProbe.START_ON_SCREEN_SCRIPT)
        val look = calibration.settings.effective()
        Log.i(
            "KamayoqMeasure",
            "Reflow exact 4-line footer guard (${look.font}, margin=${look.margin}, cal ${calibration.details}): " +
                "section $beforeSection->$afterSection, overlap=$overlap, startOnScreen=$startStillOnScreen, " +
                "before=$beforeCfi, after=$afterCfi",
        )
        assertEquals("Section changed after font reflow", beforeSection, afterSection)
        assertTrue(
            "Expected at least 50 % of the previous page to stay on screen, got $overlap " +
                "(font ${look.font}, margin ${look.margin}, calibration ${calibration.details}, before $beforeCfi, after $afterCfi)",
            overlap >= 0.5,
        )
        assertEquals(
            "Expected the footer guard to advance past the 4th-from-bottom start line (calibration ${calibration.details})",
            "false",
            startStillOnScreen,
        )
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

    @Test
    fun `dado uma página em tamanho pequeno quando a letra quase dobra de tamanho então nenhum texto do começo é pulado além do rodapé`() {
        val file = File(instrumentation.targetContext.cacheDir, "reflow-doubled.epub")
            .apply { writeBytes(EpubFixtures.short()) }
        val small = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 14))
        val large = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 26))
        open(file, initialSettings = small)

        var sawStartOnScreen = false
        for (pageIndex in 1..4) {
            turn()
            if (section() != "0") break
            evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")
            applyLook(large)

            assertEquals("Section changed after enlarging font on page $pageIndex", "0", section())
            val place = ReflowAnchorProbe.parseKeptPlace(evaluate(ReflowAnchorProbe.CHECK_KEPT_PLACE_SCRIPT))
            Log.i("KamayoqMeasure", "Reflow 14->26 px (page $pageIndex): ${place.summary}")
            if (place.mode == "start") {
                sawStartOnScreen = true
            } else {
                // At 14 -> 26 px one new screen holds ~25-30% of the old page, so a
                // legitimate footer advance keeps the new screen filled with the old
                // passage while advancing at most one page from inside the footer guard.
                assertTrue(
                    "Enlarging 14->26 px skipped past the footer on page $pageIndex: ${place.summary}",
                    place.isValidFooterStep && place.screenOverlap >= 0.5,
                )
            }

            // Restore 14 px to advance cleanly to the next small-font page.
            applyLook(small)
        }
        assertTrue(
            "Expected at least one page to keep its exact start on screen when enlarging 14->26 px",
            sawStartOnScreen,
        )
    }

    @Test
    fun `dado a última página curta de um capítulo quando a letra diminui então o fim do capítulo continua na tela sem mudar de seção`() {
        val file = File(instrumentation.targetContext.cacheDir, "reflow-chapter-end.epub")
            .apply { writeBytes(EpubFixtures.short()) }
        val large = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 26))
        val small = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 14))
        open(file, initialSettings = large)

        // Advance into section 1 and step back once to land on the last page of section 0.
        var turns = 0
        while (section() == "0") {
            if (++turns > 80) throw AssertionError("Never reached the second section; console: $console")
            turn()
        }
        turnBack()
        assertEquals("Expected to be back on the last page of section 0", "0", section())
        val beforeText = evaluate("document.querySelector('foliate-view').lastLocation.range.toString()")
        assertTrue("Expected end of chapter 1 before shrinking, got: $beforeText", beforeText.contains("Tipo do livro."))
        evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")

        applyLook(small)

        assertEquals("Shrinking the font at the end of chapter 1 must not move to chapter 2", "0", section())
        val place = ReflowAnchorProbe.parseKeptPlace(evaluate(ReflowAnchorProbe.CHECK_KEPT_PLACE_SCRIPT))
        val afterText = evaluate("document.querySelector('foliate-view').lastLocation.range.toString()")
        Log.i("KamayoqMeasure", "Reflow chapter end 26->14 px: section=${section()}, ${place.summary}")
        assertTrue("End of chapter lost its place: ${place.summary}", place.kept)
        assertTrue(
            "Expected either the start kept or the chapter ending still visible, got: ${place.summary}, text=$afterText",
            place.mode == "start" || afterText.contains("Tipo do livro."),
        )
    }

    @Test
    fun `dado uma página com título ou imagem quando troco a letra e o tamanho então o título ou a imagem continua visível sem erro`() {
        val file = File(instrumentation.targetContext.cacheDir, "reflow-illustrated.epub")
            .apply { writeBytes(EpubFixtures.illustrated()) }
        open(file)

        // Part 1: heading page (also includes superscript line-height:0, empty span and hidden footnote).
        val titleBefore = elementVisible(0, "h1")
        assertTrue("Expected chapter heading visible before reflow, got $titleBefore", titleBefore.startsWith("true|"))
        val bigGaramond = TextSettings.DEFAULT
            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(ReadingFont.GARAMOND))
            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 24))
        applyLook(bigGaramond)
        val titleAfter = elementVisible(0, "h1")
        Log.i("KamayoqMeasure", "Reflow heading page: before=$titleBefore, after=$titleAfter")
        assertEquals("Heading page changed section after reflow", "0", section())
        assertTrue("Expected chapter heading still visible after reflow, got $titleAfter", titleAfter.startsWith("true|"))
        assertTrue(
            "Expected non-empty visible range on heading page",
            evaluate("document.querySelector('foliate-view').lastLocation.range.toString().trim().length").toInt() > 0,
        )

        // Part 2: page with an inline image.
        applyLook(TextSettings.DEFAULT)
        evaluate("document.querySelector('foliate-view').goTo('OEBPS/s2.xhtml'); null")
        var waited = 0
        while (section() != "1") {
            if (++waited > 20) throw AssertionError("Never reached the image section; console: $console")
            SystemClock.sleep(500)
        }
        awaitFontsAndSettle()

        val imageBefore = elementVisible(1, "#fig")
        assertTrue("Expected image visible before reflow, got $imageBefore", imageBefore.startsWith("true|"))
        val bigAtkinson = TextSettings.DEFAULT
            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(ReadingFont.ATKINSON))
            .change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 26))
        applyLook(bigAtkinson)
        val imageAfterBig = elementVisible(1, "#fig")
        assertEquals("Image page changed section after enlarging", "1", section())
        assertTrue("Expected image still visible after enlarging, got $imageAfterBig", imageAfterBig.startsWith("true|"))

        val small = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Number(TextNumber.SIZE, 14))
        applyLook(small)
        val imageAfterSmall = elementVisible(1, "#fig")
        Log.i("KamayoqMeasure", "Reflow image page: before=$imageBefore, big=$imageAfterBig, small=$imageAfterSmall")
        assertEquals("Image page changed section after shrinking", "1", section())
        assertTrue("Expected image still visible after shrinking, got $imageAfterSmall", imageAfterSmall.startsWith("true|"))

        val errors = console.filter { it.startsWith("ERROR:") }
        assertEquals("Unexpected JS errors on heading/image reflow: $errors", emptyList<String>(), errors)
    }

    private companion object {
        const val S24_WIDTH_DP = 384
        const val S24_HEIGHT_DP = 767
        const val PAGE_VERTICAL_MARGINS_DP = 48
        const val DEFAULT_LINE_HEIGHT_DP = 27
        const val S24_BOTTOM_SLACK_DP = 17
        const val MIN_SLACK_LINES = 19
    }
}

internal object ReflowAnchorProbe {
    // Non-default panel fonts with distinct widths (narrow serif, wide sans, medium serif).
    val CANDIDATE_FONTS = listOf(ReadingFont.GARAMOND, ReadingFont.ATKINSON, ReadingFont.PLEX)

    data class Calibration(val font: ReadingFont, val pageIndex: Int, val details: String)

    data class LookCalibration(val settings: TextSettings, val pageIndex: Int, val details: String)

    data class KeptPlace(
        val kept: Boolean,
        val mode: String,
        val overlap: Double,
        val screenOverlap: Double,
        val remainingHeight: Double,
        val lineHeight: Double,
        val footerLimit: Double,
        val startPage: Int,
        val visiblePage: Int,
    ) {
        val isValidFooterStep: Boolean
            get() = footerLimit > 0.0 && remainingHeight <= footerLimit + 1.0 && startPage >= 0 && visiblePage == startPage + 1

        val summary: String
            get() = "$mode (overlap=${String.format(Locale.ROOT, "%.3f", overlap)}, " +
                "screen=${String.format(Locale.ROOT, "%.3f", screenOverlap)}, " +
                "rem=${remainingHeight.toInt()}px/${footerLimit.toInt()}px, " +
                "lh=${lineHeight.toInt()}px, page $startPage->$visiblePage)"
    }

    fun parseKeptPlace(raw: String): KeptPlace {
        val parts = raw.trim('"').split('|')
        check(parts.size == 9) { "Unexpected kept-place probe output: $raw" }
        return KeptPlace(
            kept = parts[0] == "true",
            mode = parts[1],
            overlap = parts[2].toDouble(),
            screenOverlap = parts[3].toDouble(),
            remainingHeight = parts[4].toDouble(),
            lineHeight = parts[5].toDouble(),
            footerLimit = parts[6].toDouble(),
            startPage = parts[7].toInt(),
            visiblePage = parts[8].toInt(),
        )
    }

    const val AWAIT_FONTS_SCRIPT =
        "(() => { globalThis.fontsSettled = false; " +
            "const contents = document.querySelector('foliate-view')?.renderer?.getContents() || []; " +
            "Promise.all(contents.map(c => c.doc?.fonts?.ready ?? Promise.resolve())).then(() => { globalThis.fontsSettled = true; }); return null; })()"

    // Checks the approved reflow criterion against globalThis.anchor: either the
    // old page's start is still on screen, or (in paginated mode only) the footer
    // guard advanced by one page from within the last 4 lines / 25% of the column
    // and at least half of the old passage remains on screen.
    const val CHECK_KEPT_PLACE_SCRIPT =
        "(() => { " +
            "const view = document.querySelector('foliate-view'); " +
            "const visible = view?.lastLocation?.range; " +
            "const anchor = globalThis.anchor; " +
            "if (!visible || !anchor) return 'false|missing|0|0|0|0|0|-1|-1'; " +
            "const doc = anchor.startContainer.ownerDocument; " +
            "if (!anchor.startContainer.isConnected || visible.startContainer.ownerDocument !== doc) " +
                "return 'false|other-doc|0|0|0|0|0|-1|-1'; " +
            "const cleanLen = r => r.toString().replace(/\\s+/g, ' ').trim().length; " +
            "let overlap = 0, screenOverlap = 0; " +
            "if (visible.compareBoundaryPoints(Range.START_TO_END, anchor) > 0 " +
                "&& visible.compareBoundaryPoints(Range.END_TO_START, anchor) < 0) { " +
                "const inter = doc.createRange(); " +
                "if (visible.compareBoundaryPoints(Range.START_TO_START, anchor) >= 0) " +
                    "inter.setStart(visible.startContainer, visible.startOffset); " +
                "else inter.setStart(anchor.startContainer, anchor.startOffset); " +
                "if (visible.compareBoundaryPoints(Range.END_TO_END, anchor) <= 0) " +
                    "inter.setEnd(visible.endContainer, visible.endOffset); " +
                "else inter.setEnd(anchor.endContainer, anchor.endOffset); " +
                "const shown = cleanLen(inter); " +
                "const anchorLen = cleanLen(anchor); " +
                "const visibleLen = cleanLen(visible); " +
                "overlap = anchorLen > 0 ? shown / anchorLen : 0; " +
                "screenOverlap = visibleLen > 0 ? shown / visibleLen : 0; " +
            "} " +
            "const startOnScreen = visible.comparePoint(anchor.startContainer, anchor.startOffset) === 0; " +
            "const firstRect = rects => { for (const r of rects) if (r.width > 0 && r.height > 0) return r; return null; }; " +
            "const firstPoint = range => { " +
                "const root = range.commonAncestorContainer; " +
                "const win = doc.defaultView; " +
                "const skipped = el => { " +
                    "if (el.nodeType !== 1) return false; " +
                    "const tag = el.localName?.toLowerCase(); " +
                    "return tag === 'script' || tag === 'style' || el.hidden " +
                        "|| el.hasAttribute?.('cfi-inert') || el.hasAttribute?.('data-foliate-chunk') " +
                        "|| win?.getComputedStyle(el).display === 'none'; " +
                "}; " +
                "const nodes = []; " +
                "if (root.nodeType === 3 || root.nodeType === 4) { nodes.push(root); } " +
                "else if (!skipped(root)) { " +
                    "const w = doc.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT | NodeFilter.SHOW_CDATA_SECTION, { " +
                        "acceptNode: n => { " +
                            "if (n.nodeType === 1) { " +
                                "if (skipped(n) || !range.intersectsNode(n)) return NodeFilter.FILTER_REJECT; " +
                                "return NodeFilter.FILTER_SKIP; " +
                            "} " +
                            "return range.intersectsNode(n) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP; " +
                        "} " +
                    "}); " +
                    "for (let n = w.nextNode(); n; n = w.nextNode()) nodes.push(n); " +
                "} " +
                "for (const n of nodes) { " +
                    "const s = n === range.startContainer ? range.startOffset : 0; " +
                    "const e = n === range.endContainer ? range.endOffset : n.length; " +
                    "if (e <= s) continue; " +
                    "const idx = n.nodeValue.slice(s, e).search(/\\S/); " +
                    "if (idx < 0) continue; " +
                    "const r = doc.createRange(); r.setStart(n, s + idx); r.setEnd(n, Math.min(e, s + idx + 1)); " +
                    "const rect = firstRect(r.getClientRects()); " +
                    "if (rect) return { node: n, rect }; " +
                "} " +
                "const fallback = firstRect(range.getClientRects()); " +
                "return fallback ? { node: range.startContainer, rect: fallback } : null; " +
            "}; " +
            "const pageSize = view.renderer.size || 0; " +
            "const startInfo = firstPoint(anchor); " +
            "const startRect = startInfo?.rect ?? null; " +
            "const visibleRect = firstRect(visible.getClientRects()); " +
            "const startPage = pageSize > 0 && startRect ? Math.floor(startRect.left / pageSize + 0.01) : -1; " +
            "const visiblePage = pageSize > 0 && visibleRect ? Math.floor(visibleRect.left / pageSize + 0.01) : -1; " +
            "const rootRect = doc.documentElement.getBoundingClientRect(); " +
            "const rootStyle = doc.defaultView.getComputedStyle(doc.documentElement); " +
            "const marginTop = parseFloat(rootStyle.getPropertyValue('--page-margin-top')) || 0; " +
            "const marginBottom = parseFloat(rootStyle.getPropertyValue('--page-margin-bottom')) || 0; " +
            "const availableHeight = rootRect.height - marginTop - marginBottom; " +
            "const pageBottom = rootRect.bottom - marginBottom; " +
            "const remainingHeight = startRect ? pageBottom - startRect.top : 0; " +
            "let el = (startInfo?.node ?? anchor.startContainer); " +
            "el = el.nodeType === 1 ? el : el.parentElement; " +
            "while (el && el !== doc.body) { " +
                "const disp = doc.defaultView.getComputedStyle(el).display; " +
                "if (disp === 'block' || disp === 'list-item' || disp === 'table-cell' || disp === 'flex' || disp === 'grid' || disp === 'flow-root') break; " +
                "el = el.parentElement; " +
            "} " +
            "const st = doc.defaultView.getComputedStyle(el || doc.body); " +
            "const lh = parseFloat(st.lineHeight); " +
            "const fs = parseFloat(st.fontSize); " +
            "const lineHeight = Number.isFinite(lh) && lh > 0 ? lh : (Number.isFinite(fs) && fs > 0 ? fs * 1.4 : 0); " +
            "const footerLimit = availableHeight > 0 && lineHeight > 0 ? Math.min(4 * lineHeight, availableHeight * 0.25) : 0; " +
            "if (startOnScreen) { " +
                "return ['true', 'start', overlap, screenOverlap, remainingHeight, lineHeight, footerLimit, startPage, visiblePage].join('|'); " +
            "} " +
            "const footerAdvance = !view.renderer.scrolled " +
                "&& footerLimit > 0 " +
                "&& remainingHeight <= footerLimit + 1 " +
                "&& startPage >= 0 " +
                "&& visiblePage === startPage + 1; " +
            "const kept = footerAdvance && overlap >= 0.5; " +
            "return [String(kept), kept ? 'footer' : 'lost', overlap, screenOverlap, remainingHeight, lineHeight, footerLimit, startPage, visiblePage].join('|'); " +
        "})()"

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

    // Calibrates the exact 4th-line-from-bottom case with bottom slack:
    // 4 rendered lines remain on startPage and remainingHeight exceeds 4 * lineHeight
    // (failing a raw-pixel threshold), yet fewer than 5 full lines fit from the start
    // line box to pageBottom and the remaining span stays within 25 % of column height.
    const val FIND_FOUR_LINE_FOOTER_CASE_SCRIPT =
        "(() => { " +
            "const view = document.querySelector('foliate-view'); " +
            "const pageSize = view.renderer.size; " +
            "const doc = view.renderer.getContents().find(c => c.index === 0)?.doc; " +
            "if (!doc || !pageSize) return ''; " +
            "const win = doc.defaultView; " +
            "const rootStyle = win.getComputedStyle(doc.documentElement); " +
            "const rootRect = doc.documentElement.getBoundingClientRect(); " +
            "const marginTop = parseFloat(rootStyle.getPropertyValue('--page-margin-top')) || 0; " +
            "const marginBottom = parseFloat(rootStyle.getPropertyValue('--page-margin-bottom')) || 0; " +
            "const availableHeight = rootRect.height - marginTop - marginBottom; " +
            "const pageBottom = rootRect.bottom - marginBottom; " +
            "const firstRect = rects => { for (const r of rects) if (r.width > 0 && r.height > 0) return r; return null; }; " +
            "const skipped = el => { " +
                "if (el.nodeType !== 1) return false; " +
                "const tag = el.localName?.toLowerCase(); " +
                "return tag === 'script' || tag === 'style' || el.hidden " +
                    "|| el.hasAttribute?.('cfi-inert') || el.hasAttribute?.('data-foliate-chunk') " +
                    "|| win.getComputedStyle(el).display === 'none'; " +
            "}; " +
            "const textNodesOf = range => { " +
                "const root = range.commonAncestorContainer; " +
                "const nodes = []; " +
                "if (root.nodeType === 3 || root.nodeType === 4) { nodes.push(root); return nodes; } " +
                "if (skipped(root)) return nodes; " +
                "const w = doc.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT | NodeFilter.SHOW_CDATA_SECTION, { " +
                    "acceptNode: n => { " +
                        "if (n.nodeType === 1) { " +
                            "if (skipped(n) || !range.intersectsNode(n)) return NodeFilter.FILTER_REJECT; " +
                            "return NodeFilter.FILTER_SKIP; " +
                        "} " +
                        "return range.intersectsNode(n) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP; " +
                    "} " +
                "}); " +
                "for (let n = w.nextNode(); n; n = w.nextNode()) nodes.push(n); " +
                "return nodes; " +
            "}; " +
            "const firstPoint = (range, nodes) => { " +
                "for (const n of nodes) { " +
                    "const s = n === range.startContainer ? range.startOffset : 0; " +
                    "const e = n === range.endContainer ? range.endOffset : n.length; " +
                    "if (e <= s) continue; " +
                    "const idx = n.nodeValue.slice(s, e).search(/\\S/); " +
                    "if (idx < 0) continue; " +
                    "const r = doc.createRange(); r.setStart(n, s + idx); r.setEnd(n, Math.min(e, s + idx + 1)); " +
                    "const rect = firstRect(r.getClientRects()); " +
                    "if (rect) return { node: n, rect }; " +
                "} " +
                "const fallback = firstRect(range.getClientRects()); " +
                "return fallback ? { node: range.startContainer, rect: fallback } : null; " +
            "}; " +
            "const lineHeightOf = node => { " +
                "let el = node.nodeType === 1 ? node : node.parentElement; " +
                "while (el && el !== doc.body) { " +
                    "const disp = win.getComputedStyle(el).display; " +
                    "if (disp === 'block' || disp === 'list-item' || disp === 'table-cell' || disp === 'flex' || disp === 'grid' || disp === 'flow-root') break; " +
                    "el = el.parentElement; " +
                "} " +
                "const st = win.getComputedStyle(el || doc.body); " +
                "const lh = parseFloat(st.lineHeight); " +
                "if (Number.isFinite(lh) && lh > 0) return lh; " +
                "const fs = parseFloat(st.fontSize); " +
                "return Number.isFinite(fs) && fs > 0 ? fs * 1.4 : 0; " +
            "}; " +
            "const midpointRect = (range, nodes) => { " +
                "const parts = []; let total = 0; " +
                "for (const n of nodes) { " +
                    "const s = n === range.startContainer ? range.startOffset : 0; " +
                    "const e = n === range.endContainer ? range.endOffset : n.length; " +
                    "if (e <= s || !/\\S/.test(n.nodeValue.slice(s, e))) continue; " +
                    "parts.push({ node: n, start: s, end: e, len: e - s }); total += e - s; " +
                "} " +
                "if (!total) return null; " +
                "let target = Math.floor(total / 2); " +
                "for (const p of parts) { " +
                    "if (target < p.len) { " +
                        "const text = p.node.nodeValue; " +
                        "let idx = p.start + target; " +
                        "while (idx < p.end && !/\\S/.test(text[idx])) idx++; " +
                        "if (idx >= p.end) { " +
                            "idx = p.start + target - 1; " +
                            "while (idx >= p.start && !/\\S/.test(text[idx])) idx--; " +
                        "} " +
                        "if (idx >= p.start) { " +
                            "const r = doc.createRange(); r.setStart(p.node, idx); r.setEnd(p.node, Math.min(p.end, idx + 1)); " +
                            "const rect = firstRect(r.getClientRects()); " +
                            "if (rect) return rect; " +
                        "} " +
                    "} " +
                    "target -= p.len; " +
                "} " +
                "return null; " +
            "}; " +
            "const linesOnPage = (range, nodes, targetPage, startTop, lineHeight) => { " +
                "const tops = []; " +
                "for (const n of nodes) { " +
                    "const s = n === range.startContainer ? range.startOffset : 0; " +
                    "const e = n === range.endContainer ? range.endOffset : n.length; " +
                    "if (e <= s || !/\\S/.test(n.nodeValue.slice(s, e))) continue; " +
                    "const r = doc.createRange(); r.setStart(n, s); r.setEnd(n, e); " +
                    "for (const rect of r.getClientRects()) { " +
                        "if (!(rect.width > 0 && rect.height > 0)) continue; " +
                        "if (Math.floor(rect.left / pageSize + 0.01) !== targetPage) continue; " +
                        "if (rect.top < startTop - lineHeight * 0.5) continue; " +
                        "tops.push(rect.top); " +
                    "} " +
                "} " +
                "tops.sort((a, b) => a - b); " +
                "let count = 0, lastTop = -Infinity; " +
                "for (const t of tops) { " +
                    "if (t - lastTop > lineHeight * 0.5) { count++; lastTop = t; } " +
                "} " +
                "return count; " +
            "}; " +
            "for (const s of globalThis.samples || []) { " +
                "const nodes = textNodesOf(s.range); " +
                "const startInfo = firstPoint(s.range, nodes); " +
                "const startRect = startInfo?.rect ?? null; " +
                "const midRect = midpointRect(s.range, nodes); " +
                "if (!startRect || !midRect) continue; " +
                "const startPage = Math.floor(startRect.left / pageSize + 0.01); " +
                "const midPage = Math.floor(midRect.left / pageSize + 0.01); " +
                "if (midPage <= startPage) continue; " +
                "const lineHeight = lineHeightOf(startInfo.node); " +
                "if (!(lineHeight > 0) || !(availableHeight > 0)) continue; " +
                "const remainingHeight = pageBottom - startRect.top; " +
                "const halfLeading = Math.max(0, (lineHeight - startRect.height) / 2); " +
                "const remainingFromLineTop = remainingHeight + halfLeading; " +
                "const visibleLines = linesOnPage(s.range, nodes, startPage, startRect.top, lineHeight); " +
                "if (visibleLines === 4 " +
                    "&& remainingHeight > 4 * lineHeight + 1 " +
                    "&& remainingFromLineTop < 5 * lineHeight - 1 " +
                    "&& remainingFromLineTop <= availableHeight * 0.25 - 1) { " +
                    "return [s.pageIndex, Math.round(remainingHeight), Math.round(lineHeight), " +
                        "Math.round(availableHeight), startPage, midPage, visibleLines].join('|'); " +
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
