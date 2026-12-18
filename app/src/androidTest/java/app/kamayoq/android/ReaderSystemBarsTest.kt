package app.kamayoq.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.TextReading
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// System bars follow the reader's controls in both readers, leaving the floating pills outside the
// system bars and display cutout without resizing or shifting the book's page.
@RunWith(AndroidJUnit4::class)
class ReaderSystemBarsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private data class BarsState(
        val statusVisible: Boolean,
        val navigationVisible: Boolean,
        val topInset: Int,
        val bottomInset: Int,
        val windowHeight: Int,
    )

    private data class PageBox(
        val viewLeft: Int,
        val viewTop: Int,
        val viewWidth: Int,
        val viewHeight: Int,
        val bookLeft: Double,
        val bookTop: Double,
        val bookWidth: Double,
        val bookHeight: Double,
    )

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun png(width: Int, height: Int, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(color)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun openImageReader() {
        val pages = listOf(Color.RED, Color.GREEN).map { png(800, 1200, it) }
        val chapter = OpenedChapter(
            "chapter",
            pages.map { bytes -> PageImage(800, 1200) { ByteArrayInputStream(bytes) } },
            ChapterProgress.NEVER_OPENED,
        ) {}
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent {
            ImageReader(
                compose.activity.applicationContext.let { (it as KamayoqApp).store },
                chapter,
                OpeningTurns(),
                0,
                "Obra · Cap. 1",
                null,
                "emulator",
                ImageModeSettings(ImageModeChoice.AUTOMATIC, null, ImageMode.STRIP),
                {},
                {},
            )
        }
        compose.waitForIdle()
    }

    private fun withTextReader(check: () -> Unit) {
        val file = File(compose.activity.cacheDir, "system-bars.epub").apply { writeBytes(EpubFixtures.short()) }
        val archive = EpubArchive.open(file)
        val messages = LinkedBlockingQueue<ReaderMessage>()
        try {
            compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
            compose.setContent {
                TextReader(
                    archive,
                    "Dom Casmurro",
                    TextReading(null, "emulator"),
                    onSave = {},
                    onBack = {},
                    onMessage = messages::add,
                )
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
            var restored = false
            while (System.nanoTime() < deadline && !restored) {
                when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                    ReaderMessage.Restored -> restored = true
                    is ReaderMessage.Failed -> throw AssertionError("Reader said: $message")
                    else -> Unit
                }
            }
            if (!restored) throw AssertionError("Reader did not restore")
            check()
        } finally {
            // Release the screen before the archive: a WebView may still be reading an entry.
            compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
            archive.close()
            file.delete()
        }
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private fun webViewCenter(): Pair<Float, Float> {
        val point = CompletableFuture<Pair<Float, Float>>()
        compose.runOnUiThread {
            val webView = checkNotNull(compose.activity.window.decorView.findWebView()) { "No WebView on screen" }
            val location = IntArray(2)
            webView.getLocationOnScreen(location)
            point.complete(location[0] + webView.width / 2f to location[1] + webView.height / 2f)
        }
        return point.get(10, TimeUnit.SECONDS)
    }

    private fun hasControls(): Boolean =
        compose.onAllNodesWithContentDescription(text(R.string.reader_back_to_work)).fetchSemanticsNodes().isNotEmpty()

    private fun setImageControls(shown: Boolean) {
        if (hasControls() == shown) return
        compose.onRoot().performTouchInput { click(Offset(width * 0.5f, height / 2f)) }
        compose.waitUntil(5_000) { hasControls() == shown }
    }

    // Touches up to 3 times: a touch right after opening is sometimes lost on the emulator.
    private fun setTextControls(shown: Boolean) {
        if (hasControls() == shown) return
        repeat(3) {
            touchScreen(webViewCenter())
            val deadline = SystemClock.uptimeMillis() + 3_000
            while (SystemClock.uptimeMillis() < deadline) {
                compose.waitForIdle()
                if (hasControls() == shown) return
                SystemClock.sleep(100)
            }
        }
        assertEquals("Reader controls did not become shown=$shown", shown, hasControls())
    }

    private fun readBarsState(): BarsState? {
        val result = CompletableFuture<BarsState?>()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            if (insets == null) {
                result.complete(null)
            } else {
                result.complete(
                    BarsState(
                        statusVisible = insets.isVisible(WindowInsetsCompat.Type.statusBars()),
                        navigationVisible = insets.isVisible(WindowInsetsCompat.Type.navigationBars()),
                        topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top,
                        bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
                        windowHeight = decor.height,
                    ),
                )
            }
        }
        return result.get(10, TimeUnit.SECONDS)
    }

    private fun waitForSystemBars(visible: Boolean, timeoutMs: Long = 5_000): BarsState {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var last: BarsState? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val state = readBarsState()
            last = state
            val insetsApplied = !visible || (state != null && state.topInset > 0 && state.bottomInset > 0)
            if (state != null && state.statusVisible == visible && state.navigationVisible == visible && insetsApplied) {
                return state
            }
            SystemClock.sleep(100)
        }
        fail("Expected system bars visible=$visible within ${timeoutMs}ms, last state was $last")
        error("Unreachable")
    }

    private fun assertBarsClearSystemBars(topNode: SemanticsNodeInteraction, bottomNode: SemanticsNodeInteraction) {
        var state = waitForSystemBars(visible = true)
        val deadline = SystemClock.uptimeMillis() + 3_000
        var top = 0f
        var bottom = 0f
        while (true) {
            compose.waitForIdle()
            state = readBarsState() ?: state
            top = topNode.fetchSemanticsNode().boundsInWindow.top
            bottom = bottomNode.fetchSemanticsNode().boundsInWindow.bottom
            val insetsReady = state.statusVisible && state.navigationVisible && state.topInset > 0 && state.bottomInset > 0
            val clear = top >= state.topInset && bottom <= state.windowHeight - state.bottomInset
            if (insetsReady && clear) return
            if (SystemClock.uptimeMillis() >= deadline) break
            SystemClock.sleep(100)
        }
        assertTrue("Expected system bars visible, got $state", state.statusVisible && state.navigationVisible)
        assertTrue("Expected positive system bar insets, got $state", state.topInset > 0 && state.bottomInset > 0)
        assertTrue(
            "Top reader bar starts at $top px, inside top inset ${state.topInset} px",
            top >= state.topInset,
        )
        assertTrue(
            "Bottom reader bar ends at $bottom px, past ${state.windowHeight - state.bottomInset} px (window ${state.windowHeight} px, nav ${state.bottomInset} px)",
            bottom <= state.windowHeight - state.bottomInset,
        )
    }

    private fun measureBookPage(): PageBox {
        val box = CompletableFuture<PageBox>()
        compose.runOnUiThread {
            val webView = checkNotNull(compose.activity.window.decorView.findWebView()) { "No WebView on screen" }
            val location = IntArray(2)
            webView.getLocationOnScreen(location)
            val viewLeft = location[0]
            val viewTop = location[1]
            val viewWidth = webView.width
            val viewHeight = webView.height
            webView.evaluateJavascript(
                "(() => { const r = document.querySelector('foliate-view').getBoundingClientRect(); return [r.left, r.top, r.width, r.height].join(','); })()",
            ) { raw ->
                val parts = raw.trim('"').split(',').mapNotNull { it.toDoubleOrNull() }
                if (parts.size == 4) {
                    box.complete(PageBox(viewLeft, viewTop, viewWidth, viewHeight, parts[0], parts[1], parts[2], parts[3]))
                } else {
                    box.completeExceptionally(AssertionError("Could not measure foliate-view: $raw"))
                }
            }
        }
        return box.get(30, TimeUnit.SECONDS)
    }

    @Test
    fun `dado o leitor de imagens com controles escondidos então as barras do sistema somem`() {
        openImageReader()
        assertEquals(false, hasControls())
        waitForSystemBars(visible = false)
    }

    @Test
    fun `dado o leitor de imagens quando alterno os controles então as barras acompanham sem cobrir as pílulas`() {
        openImageReader()
        waitForSystemBars(visible = false)

        setImageControls(shown = true)
        assertBarsClearSystemBars(
            topNode = compose.onNodeWithContentDescription(text(R.string.reader_back_to_work)),
            bottomNode = compose.onNodeWithText(text(R.string.reader_settings)),
        )

        setImageControls(shown = false)
        waitForSystemBars(visible = false)
    }

    @Test
    fun `dado o leitor de texto com controles escondidos então as barras do sistema somem`() = withTextReader {
        setTextControls(shown = false)
        waitForSystemBars(visible = false)
    }

    @Test
    fun `dado o leitor de texto quando alterno os controles então as barras acompanham sem cobrir as pílulas`() = withTextReader {
        setTextControls(shown = false)
        waitForSystemBars(visible = false)

        setTextControls(shown = true)
        assertBarsClearSystemBars(
            topNode = compose.onNodeWithContentDescription(text(R.string.reader_back_to_work)),
            bottomNode = compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)),
        )

        setTextControls(shown = false)
        waitForSystemBars(visible = false)
    }

    @Test
    fun `dado o leitor de texto quando os controles aparecem com as barras então a página mantém o tamanho`() = withTextReader {
        setTextControls(shown = false)
        waitForSystemBars(visible = false)
        compose.waitForIdle()
        val hidden = measureBookPage()
        assertTrue("The book is ${hidden.bookHeight} px high", hidden.bookHeight > 300)

        setTextControls(shown = true)
        waitForSystemBars(visible = true)
        compose.waitForIdle()
        val shown = measureBookPage()

        assertEquals(hidden.viewLeft, shown.viewLeft)
        assertEquals(hidden.viewTop, shown.viewTop)
        assertEquals(hidden.viewWidth, shown.viewWidth)
        assertEquals(hidden.viewHeight, shown.viewHeight)
        assertEquals(hidden.bookLeft, shown.bookLeft, 0.5)
        assertEquals(hidden.bookTop, shown.bookTop, 0.5)
        assertEquals(hidden.bookWidth, shown.bookWidth, 0.5)
        assertEquals(hidden.bookHeight, shown.bookHeight, 0.5)
    }
}
