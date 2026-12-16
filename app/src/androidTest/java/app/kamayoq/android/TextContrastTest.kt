package app.kamayoq.android

import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.PageLook
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.PageThemes
import app.kamayoq.core.reader.ReaderFlow
import app.kamayoq.core.reader.ReaderMessage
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
import kotlin.math.pow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// A book's own text color stays while it reaches WCAG AA contrast (4.5:1) against the background
// actually behind it (the theme's background, or a box painted by the book such as a code block or
// callout); intentionally hidden text (transparent or alpha zero) stays hidden.
@RunWith(AndroidJUnit4::class)
class TextContrastTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val console = CopyOnWriteArrayList<String>()
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var archive: EpubArchive? = null
    private var file: File? = null
    private var webView: WebView? = null

    private fun shown(theme: PageTheme): ShownLook {
        val settings = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Theme(theme))
        val dark = theme == PageTheme.DARK || theme == PageTheme.BLACK
        return ShownLook(settings.effective(), PageThemes.colors(theme, systemDark = dark))
    }

    private fun open(
        theme: PageTheme,
        epubBytes: ByteArray = EpubFixtures.fixedColors(),
        fileName: String = "fixed-colors.epub",
    ) {
        val epub = File(instrumentation.targetContext.cacheDir, fileName)
            .apply { writeBytes(epubBytes) }
            .also { file = it }
        val opened = EpubArchive.open(epub).also { archive = it }
        val look = shown(theme)
        scenario = ActivityScenario.launch(ComponentActivity::class.java).apply {
            onActivity { activity ->
                val view = WebView(activity).also { webView = it }
                activity.setContentView(view)
                view.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        console += "${message.messageLevel()}: ${message.message()}"
                        return true
                    }
                }
                val book = ReaderBook(opened, token = "contrast1", position = null, flow = ReaderFlow.PAGES, look = look)
                view.loadReaderPage(ReaderClient(activity.assets, book), messages::add)
            }
        }
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> return
                is ReaderMessage.Failed, is ReaderMessage.Refused ->
                    throw AssertionError("Reader said: $message; console: $console")
                else -> Unit
            }
        }
        throw AssertionError("No restore arrived; console: $console")
    }

    @After
    fun close() {
        scenario?.onActivity { webView?.destroy() }
        scenario?.close()
        archive?.close()
        file?.delete()
    }

    private fun evaluate(script: String): String {
        val answer = CompletableFuture<String>()
        instrumentation.runOnMainSync { checkNotNull(webView).evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS).trim('"')
    }

    private class PageSample(
        val background: String,
        val body: String,
        val paragraph: String,
        val darkLink: String,
        val brightLink: String,
    )

    private fun readColors(): PageSample {
        val answer = evaluate(
            "(() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc; " +
                "const cs = el => doc.defaultView.getComputedStyle(el); " +
                "return [cs(doc.body).backgroundColor, cs(doc.body).color, " +
                "cs(doc.querySelector('#prose')).color, cs(doc.querySelector('#dark-link')).color, " +
                "cs(doc.querySelector('#bright-link')).color].join('|') })()",
        )
        val parts = answer.split('|')
        assertEquals("Unexpected colors: $answer; console: $console", 5, parts.size)
        return PageSample(parts[0], parts[1], parts[2], parts[3], parts[4])
    }

    private fun applyTheme(theme: PageTheme, expectedBackground: String): PageSample {
        instrumentation.runOnMainSync { checkNotNull(webView).applyLook(PageLook.command(shown(theme))) }
        val deadline = SystemClock.uptimeMillis() + 10_000
        var sample = readColors()
        while (SystemClock.uptimeMillis() < deadline && sample.background != expectedBackground) {
            SystemClock.sleep(200)
            sample = readColors()
        }
        assertEquals(expectedBackground, sample.background)
        return sample
    }

    private class BoxSample(
        val background: String,
        val prose: String,
        val codeBackground: String,
        val codeText: String,
        val codeKeyword: String,
        val calloutBackground: String,
        val calloutText: String,
        val hiddenCss: String,
        val hiddenInline: String,
    )

    private fun readBoxColors(): BoxSample {
        val answer = evaluate(
            "(() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc; " +
                "const cs = el => doc.defaultView.getComputedStyle(el); " +
                "return [cs(doc.body).backgroundColor, cs(doc.querySelector('#prose')).color, " +
                "cs(doc.querySelector('#code-box')).backgroundColor, cs(doc.querySelector('#code-box')).color, " +
                "cs(doc.querySelector('#code-keyword')).color, cs(doc.querySelector('#callout')).backgroundColor, " +
                "cs(doc.querySelector('#callout-text')).color, cs(doc.querySelector('#hidden-css')).color, " +
                "cs(doc.querySelector('#hidden-inline')).color].join('|') })()",
        )
        val parts = answer.split('|')
        assertEquals("Unexpected box colors: $answer; console: $console", 9, parts.size)
        return BoxSample(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5], parts[6], parts[7], parts[8])
    }

    private fun applyBoxTheme(theme: PageTheme, expectedBackground: String): BoxSample {
        instrumentation.runOnMainSync { checkNotNull(webView).applyLook(PageLook.command(shown(theme))) }
        val deadline = SystemClock.uptimeMillis() + 10_000
        var sample = readBoxColors()
        while (SystemClock.uptimeMillis() < deadline && sample.background != expectedBackground) {
            SystemClock.sleep(200)
            sample = readBoxColors()
        }
        assertEquals(expectedBackground, sample.background)
        return sample
    }

    private class PseudoElementSample(
        val background: String,
        val prose: String,
        val beforeBackground: String,
        val beforeText: String,
        val firstLetterBackground: String,
        val firstLetterText: String,
    )

    private fun readPseudoElementColors(): PseudoElementSample {
        val answer = evaluate(
            "(() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc; " +
                "const cs = (el, pseudo = null) => doc.defaultView.getComputedStyle(el, pseudo); " +
                "const before = cs(doc.querySelector('#tag'), '::before'); " +
                "const firstLetter = cs(doc.querySelector('#dropcap'), '::first-letter'); " +
                "return [cs(doc.body).backgroundColor, cs(doc.querySelector('#prose')).color, " +
                "before.backgroundColor, before.color, " +
                "firstLetter.backgroundColor, firstLetter.color].join('|') })()",
        )
        val parts = answer.split('|')
        assertEquals("Unexpected pseudo-element colors: $answer; console: $console", 6, parts.size)
        return PseudoElementSample(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5])
    }

    private fun applyPseudoElementTheme(theme: PageTheme, expectedBackground: String): PseudoElementSample {
        instrumentation.runOnMainSync { checkNotNull(webView).applyLook(PageLook.command(shown(theme))) }
        val deadline = SystemClock.uptimeMillis() + 10_000
        var sample = readPseudoElementColors()
        while (SystemClock.uptimeMillis() < deadline && sample.background != expectedBackground) {
            SystemClock.sleep(200)
            sample = readPseudoElementColors()
        }
        assertEquals(expectedBackground, sample.background)
        return sample
    }

    private class InheritedBoxSample(
        val background: String,
        val quoteText: String,
        val quotedBoxBackground: String,
        val quotedBoxText: String,
        val plainBoxBackground: String,
        val plainBoxText: String,
    )

    private fun readInheritedBoxColors(): InheritedBoxSample {
        val answer = evaluate(
            "(() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc; " +
                "const cs = el => doc.defaultView.getComputedStyle(el); " +
                "return [cs(doc.body).backgroundColor, cs(doc.querySelector('#quote-text')).color, " +
                "cs(doc.querySelector('#quoted-box')).backgroundColor, cs(doc.querySelector('#quoted-box')).color, " +
                "cs(doc.querySelector('#plain-box')).backgroundColor, cs(doc.querySelector('#plain-box')).color].join('|') })()",
        )
        val parts = answer.split('|')
        assertEquals("Unexpected inherited box colors: $answer; console: $console", 6, parts.size)
        return InheritedBoxSample(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5])
    }

    private class VarBoxSample(
        val background: String,
        val quoteText: String,
        val quotedBoxBackground: String,
        val quotedBoxText: String,
    )

    private fun readVarBoxColors(): VarBoxSample {
        val answer = evaluate(
            "(() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc; " +
                "const cs = el => doc.defaultView.getComputedStyle(el); " +
                "return [cs(doc.body).backgroundColor, cs(doc.querySelector('#quote-text')).color, " +
                "cs(doc.querySelector('#quoted-box')).backgroundColor, cs(doc.querySelector('#quoted-box')).color].join('|') })()",
        )
        val parts = answer.split('|')
        assertEquals("Unexpected var box colors: $answer; console: $console", 4, parts.size)
        return VarBoxSample(parts[0], parts[1], parts[2], parts[3])
    }

    private fun applyVarBoxTheme(theme: PageTheme, expectedBackground: String): VarBoxSample {
        instrumentation.runOnMainSync { checkNotNull(webView).applyLook(PageLook.command(shown(theme))) }
        val deadline = SystemClock.uptimeMillis() + 10_000
        var sample = readVarBoxColors()
        while (SystemClock.uptimeMillis() < deadline && sample.background != expectedBackground) {
            SystemClock.sleep(200)
            sample = readVarBoxColors()
        }
        assertEquals(expectedBackground, sample.background)
        return sample
    }

    private fun parseRgb(css: String): Triple<Int, Int, Int> {
        val match = Regex("""rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)""").find(css)
            ?: throw AssertionError("Unexpected CSS color: $css")
        return Triple(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
    }

    private fun relativeLuminance(rgb: Triple<Int, Int, Int>): Double {
        fun channel(value: Int): Double {
            val s = value / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(rgb.first) + 0.7152 * channel(rgb.second) + 0.0722 * channel(rgb.third)
    }

    private fun contrastRatio(first: String, second: String): Double {
        val l1 = relativeLuminance(parseRgb(first))
        val l2 = relativeLuminance(parseRgb(second))
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    private fun assertReadable(label: String, foreground: String, background: String) {
        val ratio = contrastRatio(foreground, background)
        assertTrue("$label contrast $ratio < 4.5 ($foreground on $background); console: $console", ratio >= 4.5)
    }

    @Test
    fun `dado um livro com cor escura fixa quando abre no tema Escuro então o texto e o link escuro alcançam contraste de pelo menos 4 e meio`() {
        open(PageTheme.DARK)
        val sample = readColors()

        assertEquals("rgb(17, 16, 14)", sample.background)
        assertReadable("body", sample.body, sample.background)
        assertReadable("p", sample.paragraph, sample.background)
        assertReadable("dark link", sample.darkLink, sample.background)
        assertEquals("rgb(125, 180, 255)", sample.brightLink)
    }

    @Test
    fun `dado um livro com cor escura fixa quando abre no tema Preto então o texto e o link escuro alcançam contraste de pelo menos 4 e meio`() {
        open(PageTheme.BLACK)
        val sample = readColors()

        assertEquals("rgb(0, 0, 0)", sample.background)
        assertReadable("body", sample.body, sample.background)
        assertReadable("p", sample.paragraph, sample.background)
        assertReadable("dark link", sample.darkLink, sample.background)
        assertEquals("rgb(125, 180, 255)", sample.brightLink)
    }

    @Test
    fun `dado um livro com cor escura fixa quando abre no tema Claro então a cor do livro continua no corpo nos parágrafos e no link escuro`() {
        open(PageTheme.LIGHT)
        val sample = readColors()

        assertEquals("rgb(247, 246, 243)", sample.background)
        assertEquals("rgb(34, 34, 34)", sample.body)
        assertEquals("rgb(0, 0, 0)", sample.paragraph)
        assertEquals("rgb(0, 0, 238)", sample.darkLink)
    }

    @Test
    fun `dado um livro com cor escura fixa aberto no tema Claro quando troco para o tema Escuro e volto ao Claro então o contraste acompanha o tema`() {
        open(PageTheme.LIGHT)
        val light = readColors()
        assertEquals("rgb(34, 34, 34)", light.body)
        assertEquals("rgb(0, 0, 0)", light.paragraph)

        val dark = applyTheme(PageTheme.DARK, "rgb(17, 16, 14)")
        assertReadable("body", dark.body, dark.background)
        assertReadable("p", dark.paragraph, dark.background)
        assertReadable("dark link", dark.darkLink, dark.background)
        assertEquals("rgb(125, 180, 255)", dark.brightLink)

        val backToLight = applyTheme(PageTheme.LIGHT, "rgb(247, 246, 243)")
        assertEquals("rgb(34, 34, 34)", backToLight.body)
        assertEquals("rgb(0, 0, 0)", backToLight.paragraph)
        assertEquals("rgb(0, 0, 238)", backToLight.darkLink)
    }

    @Test
    fun `dado um bloco de código com texto claro sobre caixa escura do livro quando abre no tema Claro então a cor do livro fica`() {
        open(PageTheme.LIGHT, EpubFixtures.boxedColors(), "boxed-colors.epub")
        val light = readBoxColors()

        assertEquals("rgb(247, 246, 243)", light.background)
        assertEquals("rgb(39, 40, 34)", light.codeBackground)
        assertEquals("rgb(248, 248, 242)", light.codeText)
        assertEquals("rgb(102, 217, 239)", light.codeKeyword)
        assertReadable("code box", light.codeText, light.codeBackground)
        assertReadable("code keyword", light.codeKeyword, light.codeBackground)
        assertEquals("rgb(34, 34, 34)", light.prose)

        val sepia = applyBoxTheme(PageTheme.SEPIA, "rgb(239, 228, 204)")
        assertEquals("rgb(39, 40, 34)", sepia.codeBackground)
        assertEquals("rgb(248, 248, 242)", sepia.codeText)
        assertEquals("rgb(102, 217, 239)", sepia.codeKeyword)
        assertReadable("code box", sepia.codeText, sepia.codeBackground)
        assertReadable("code keyword", sepia.codeKeyword, sepia.codeBackground)
    }

    @Test
    fun `dado um bloco de código com texto claro sobre caixa escura do livro quando abre no tema Escuro então continua legível`() {
        open(PageTheme.DARK, EpubFixtures.boxedColors(), "boxed-colors.epub")
        val dark = readBoxColors()

        assertEquals("rgb(17, 16, 14)", dark.background)
        assertEquals("rgb(39, 40, 34)", dark.codeBackground)
        assertEquals("rgb(248, 248, 242)", dark.codeText)
        assertEquals("rgb(102, 217, 239)", dark.codeKeyword)
        assertReadable("code box", dark.codeText, dark.codeBackground)
        assertReadable("code keyword", dark.codeKeyword, dark.codeBackground)
    }

    @Test
    fun `dado um quadro de destaque com texto escuro sobre caixa clara do livro quando abre no tema Escuro ou Preto então a cor do livro fica`() {
        open(PageTheme.DARK, EpubFixtures.boxedColors(), "boxed-colors.epub")
        val dark = readBoxColors()

        assertEquals("rgb(17, 16, 14)", dark.background)
        assertReadable("prose", dark.prose, dark.background)
        assertEquals("rgb(238, 238, 238)", dark.calloutBackground)
        assertEquals("rgb(26, 26, 26)", dark.calloutText)
        assertReadable("callout", dark.calloutText, dark.calloutBackground)

        val black = applyBoxTheme(PageTheme.BLACK, "rgb(0, 0, 0)")
        assertEquals("rgb(238, 238, 238)", black.calloutBackground)
        assertEquals("rgb(26, 26, 26)", black.calloutText)
        assertReadable("callout", black.calloutText, black.calloutBackground)
    }

    @Test
    fun `dado texto escondido com cor transparente quando abre e troca entre todos os temas então continua transparente`() {
        open(PageTheme.LIGHT, EpubFixtures.boxedColors(), "boxed-colors.epub")
        val themes = listOf(
            PageTheme.LIGHT to "rgb(247, 246, 243)",
            PageTheme.SEPIA to "rgb(239, 228, 204)",
            PageTheme.DARK to "rgb(17, 16, 14)",
            PageTheme.BLACK to "rgb(0, 0, 0)",
        )
        for ((theme, expectedBackground) in themes) {
            val sample = if (theme == PageTheme.LIGHT) readBoxColors() else applyBoxTheme(theme, expectedBackground)
            assertEquals("CSS transparent text became visible in $theme; console: $console", "rgba(0, 0, 0, 0)", sample.hiddenCss)
            assertEquals("Inline alpha-zero text became visible in $theme; console: $console", "rgba(0, 0, 0, 0)", sample.hiddenInline)
        }
    }

    @Test
    fun `dado pseudo-elementos com fundo escuro próprio e texto branco quando abre no tema Claro então a cor do livro fica legível sobre o fundo deles`() {
        open(PageTheme.LIGHT, EpubFixtures.pseudoElementColors(), "pseudo-element-colors.epub")
        val light = readPseudoElementColors()

        assertEquals("rgb(247, 246, 243)", light.background)
        assertEquals("rgb(204, 0, 0)", light.beforeBackground)
        assertReadable("before pseudo-element", light.beforeText, light.beforeBackground)
        assertEquals("rgb(255, 255, 255)", light.beforeText)
        assertEquals("rgb(139, 0, 0)", light.firstLetterBackground)
        assertReadable("first-letter pseudo-element", light.firstLetterText, light.firstLetterBackground)
        assertEquals("rgb(255, 255, 255)", light.firstLetterText)
        assertEquals("rgb(34, 34, 34)", light.prose)

        val sepia = applyPseudoElementTheme(PageTheme.SEPIA, "rgb(239, 228, 204)")
        assertEquals("rgb(204, 0, 0)", sepia.beforeBackground)
        assertReadable("before pseudo-element", sepia.beforeText, sepia.beforeBackground)
        assertEquals("rgb(255, 255, 255)", sepia.beforeText)
        assertEquals("rgb(139, 0, 0)", sepia.firstLetterBackground)
        assertReadable("first-letter pseudo-element", sepia.firstLetterText, sepia.firstLetterBackground)
        assertEquals("rgb(255, 255, 255)", sepia.firstLetterText)
    }

    @Test
    fun `dado uma caixa sem cor própria dentro de uma citação com cor própria quando abre no tema Escuro então o texto da caixa alcança contraste de pelo menos 4 e meio e a citação fora dela mantém a cor do livro`() {
        open(PageTheme.DARK, EpubFixtures.inheritedBoxColors(), "inherited-box-colors.epub")
        val dark = readInheritedBoxColors()

        assertEquals("rgb(17, 16, 14)", dark.background)
        assertEquals("rgb(138, 138, 138)", dark.quoteText)
        assertReadable("quote outside box", dark.quoteText, dark.background)
        assertEquals("rgb(51, 51, 51)", dark.plainBoxBackground)
        assertReadable("control box outside quote", dark.plainBoxText, dark.plainBoxBackground)
        assertEquals("rgb(51, 51, 51)", dark.quotedBoxBackground)
        assertReadable("box inside quote", dark.quotedBoxText, dark.quotedBoxBackground)
    }

    @Test
    fun `dado uma caixa clara sem cor própria dentro de uma citação com cor por variável quando abre no tema Escuro e troca para o Claro e volta ao Escuro então o texto da caixa continua com contraste de pelo menos 4 e meio`() {
        open(PageTheme.DARK, EpubFixtures.varInheritedBoxColors(), "var-inherited-box-colors.epub")
        val dark = readVarBoxColors()

        assertEquals("rgb(17, 16, 14)", dark.background)
        assertReadable("quote outside box in dark", dark.quoteText, dark.background)
        assertEquals("rgb(221, 221, 221)", dark.quotedBoxBackground)
        assertReadable("box inside var quote in dark", dark.quotedBoxText, dark.quotedBoxBackground)

        val light = applyVarBoxTheme(PageTheme.LIGHT, "rgb(247, 246, 243)")
        assertEquals("rgb(34, 34, 34)", light.quoteText)
        assertEquals("rgb(221, 221, 221)", light.quotedBoxBackground)
        assertEquals("rgb(34, 34, 34)", light.quotedBoxText)
        assertReadable("box inside var quote in light", light.quotedBoxText, light.quotedBoxBackground)

        val backToDark = applyVarBoxTheme(PageTheme.DARK, "rgb(17, 16, 14)")
        assertReadable("quote outside box back in dark", backToDark.quoteText, backToDark.background)
        assertEquals("rgb(221, 221, 221)", backToDark.quotedBoxBackground)
        assertReadable("box inside var quote back in dark", backToDark.quotedBoxText, backToDark.quotedBoxBackground)
    }
}
