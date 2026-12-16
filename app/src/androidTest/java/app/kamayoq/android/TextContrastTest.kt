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

// A book's own text color stays only when it reaches WCAG AA contrast (4.5:1) against the active
// theme's background; otherwise the theme's text color takes over so text remains readable.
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

    private fun open(theme: PageTheme) {
        val epub = File(instrumentation.targetContext.cacheDir, "fixed-colors.epub")
            .apply { writeBytes(EpubFixtures.fixedColors()) }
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
}
