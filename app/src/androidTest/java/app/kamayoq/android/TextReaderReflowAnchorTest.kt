package app.kamayoq.android

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.PageLook
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.PageThemes
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.ReadingFont
import app.kamayoq.core.reader.ShownLook
import app.kamayoq.core.reader.TextEdit
import app.kamayoq.core.reader.TextReading
import app.kamayoq.core.reader.TextScope
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Full TextReader path: choosing a font in the panel that advances from the
// footer does not overwrite the saved TextPosition, and reopening the book with
// that saved position lands on the exact same page.
@RunWith(AndroidJUnit4::class)
class TextReaderReflowAnchorTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val saves = LinkedBlockingQueue<TextPosition>()
    private var settings by mutableStateOf(TextSettings.DEFAULT)

    @After
    fun close() {
        compose.runOnUiThread { compose.activity.setContentView(android.widget.FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private fun webView(): WebView = checkNotNull(compose.activity.window.decorView.findWebView())

    private fun evaluate(script: String): String {
        val answer = CompletableFuture<String>()
        compose.runOnUiThread { webView().evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS).trim('"')
    }

    private fun shown(textSettings: TextSettings) =
        ShownLook(textSettings.effective(), PageThemes.colors(PageTheme.DARK, systemDark = true))

    private fun show(opened: EpubArchive, saved: TextPosition?) = compose.runOnUiThread {
        compose.activity.setContent {
            TextReader(
                opened, "Livro", TextReading(saved, "emulator"),
                onSave = { saves += it.position as TextPosition }, onBack = {}, onMessage = messages::add,
                settings = settings, onSettings = { settings = it },
            )
        }
    }

    private fun detachReader() {
        compose.runOnUiThread { compose.activity.setContentView(View(compose.activity)) }
        messages.clear()
        saves.clear()
    }

    private fun awaitRestored() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> {
                    awaitFontsAndSettle()
                    return
                }
                is ReaderMessage.Failed -> throw AssertionError("Reader said: $message")
                else -> Unit
            }
        }
        throw AssertionError("Reader did not restore")
    }

    private fun awaitFontsAndSettle() {
        evaluate(ReflowAnchorProbe.AWAIT_FONTS_SCRIPT)
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline && evaluate("String(globalThis.fontsSettled === true)") != "true") {
            SystemClock.sleep(150)
        }
        SystemClock.sleep(2_000)
    }

    private fun moveAndAwaitSave(script: String): TextPosition {
        saves.clear()
        evaluate("$script; null")
        return saves.poll(15, TimeUnit.SECONDS) ?: throw AssertionError("No save after $script")
    }

    private fun calibrateFooterCase(opened: EpubArchive): ReflowAnchorProbe.Calibration {
        show(opened, saved = null)
        awaitRestored()
        evaluate("globalThis.samples = []; null")
        for (pageIndex in 1..16) {
            evaluate("document.querySelector('foliate-view').next(); null")
            SystemClock.sleep(500)
            if (evaluate("String(document.querySelector('foliate-view').renderer.primaryIndex)") != "0") break
            evaluate(
                "globalThis.samples.push({ pageIndex: $pageIndex, " +
                    "range: document.querySelector('foliate-view').lastLocation.range.cloneRange() }); null",
            )
        }
        for (font in ReflowAnchorProbe.CANDIDATE_FONTS) {
            val chosen = TextSettings.DEFAULT.change(TextScope.ALL_TEXT_WORKS, TextEdit.Font(font))
            compose.runOnUiThread { webView().applyLook(PageLook.command(shown(chosen))) }
            awaitFontsAndSettle()
            val found = evaluate(ReflowAnchorProbe.FIND_FOOTER_CASE_SCRIPT)
            if (found.isNotEmpty()) {
                val parts = found.split('|')
                detachReader()
                return ReflowAnchorProbe.Calibration(font, parts[0].toInt(), found)
            }
        }
        detachReader()
        throw AssertionError("Could not calibrate a footer page in 16 pages in TextReader")
    }

    @Test
    fun `dado uma troca de letra que avançou do rodapé sem virar a página quando fecho e reabro o livro então abre na mesma página que estava na tela`() {
        val context = compose.activity
        val fontBytes = InstrumentationRegistry.getInstrumentation().context.assets
            .open("fonts/SourceSerif4-Regular.otf").use { it.readBytes() }
        val book = File(context.cacheDir, "reflow-anchor-reader.epub")
            .apply { writeBytes(EpubFixtures.ownFont(fontBytes, openType = true, firstChapter = 40)) }
            .also { file = it }
        val opened = EpubArchive.open(book).also { archive = it }

        val calibration = calibrateFooterCase(opened)

        // Fresh opening at the calibrated page, saving its position as the app does.
        show(opened, saved = null)
        awaitRestored()
        var place: TextPosition? = null
        repeat(calibration.pageIndex) { place = moveAndAwaitSave("kamayoqReader.next()") }
        val savedPlace = checkNotNull(place)
        evaluate("globalThis.anchor = document.querySelector('foliate-view').lastLocation.range.cloneRange(); null")
        saves.clear()

        // Choose the calibrated font in the settings panel without turning a page.
        compose.onNodeWithContentDescription(context.getString(R.string.reader_settings_description)).performClick()
        compose.onNodeWithContentDescription(FONT_DESCRIPTIONS.getValue(calibration.font)).performClick()
        compose.waitForIdle()
        awaitFontsAndSettle()

        assertEquals(calibration.font, settings.general.font)
        assertNull("Changing the font must not overwrite the saved position", saves.poll())
        val overlap = evaluate(ReflowAnchorProbe.OVERLAP_RATIO_SCRIPT).toDouble()
        val cfiAfterFontChange = evaluate("document.querySelector('foliate-view').lastLocation.cfi")
        Log.i(
            "KamayoqMeasure",
            "App path reflow footer guard (${calibration.font}, cal ${calibration.details}): " +
                "overlap=$overlap, saved=${savedPlace.cfi}, onScreen=$cfiAfterFontChange",
        )
        assertTrue(
            "Expected at least 50 % of the previous page to stay on screen after choosing ${calibration.font}, " +
                "got $overlap (calibration ${calibration.details})",
            overlap >= 0.5,
        )

        // Close and reopen from the saved position with the chosen font already active.
        detachReader()
        show(opened, saved = savedPlace)
        awaitRestored()

        val cfiAfterReopen = evaluate("document.querySelector('foliate-view').lastLocation.cfi")
        assertEquals(
            "Reopening from the saved position must land on the same page that was on screen",
            cfiAfterFontChange,
            cfiAfterReopen,
        )
    }

    private companion object {
        val FONT_DESCRIPTIONS = mapOf(
            ReadingFont.LITERATA to "Literata",
            ReadingFont.GARAMOND to "EB Garamond",
            ReadingFont.PLEX to "IBM Plex Serif",
            ReadingFont.ATKINSON to "Atkinson Hyperlegible",
        )
    }
}
