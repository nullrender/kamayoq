package app.kamayoq.android

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.reader.EpubArchive
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.core.reader.TextReading
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// A spine section that cannot be read must surface a clear reader failure instead of leaving the
// screen blank or stuck on the previous page, while other chapters of the book stay readable.
@RunWith(AndroidJUnit4::class)
class TextReaderUnreadableSectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var archive: EpubArchive? = null
    private var file: File? = null
    private val messages = LinkedBlockingQueue<ReaderMessage>()
    private val seen = CopyOnWriteArrayList<ReaderMessage>()

    @Before
    fun openBook() {
        val written = File(compose.activity.cacheDir, "unreadable-section.epub").apply {
            writeBytes(EpubFixtures.unreadableSection())
        }
        file = written
        val opened = EpubArchive.open(written)
        archive = opened
        compose.setContent {
            TextReader(
                opened,
                "Capítulo ilegível",
                TextReading(saved = null as TextPosition?, "emulator"),
                onSave = {},
                onBack = {},
                onMessage = { message ->
                    seen += message
                    messages += message
                },
            )
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (System.nanoTime() < deadline) {
            when (val message = messages.poll(1, TimeUnit.SECONDS)) {
                ReaderMessage.Restored -> return
                is ReaderMessage.Failed -> throw AssertionError("Reader failed on opening section 1: $message")
                else -> Unit
            }
        }
        throw AssertionError("Reader did not restore; messages seen: $seen")
    }

    @After
    fun closeBook() {
        // Release the screen before the archive: a WebView may still be reading an entry.
        compose.runOnUiThread { compose.activity.setContentView(FrameLayout(compose.activity)) }
        archive?.close()
        file?.delete()
    }

    private fun openFromContents(title: String) {
        compose.onNodeWithText(compose.activity.getString(R.string.reader_contents)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(title).performClick()
    }

    private fun awaitMessage(seconds: Long = 15, predicate: (ReaderMessage) -> Boolean): ReaderMessage? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < deadline) {
            val message = messages.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (predicate(message)) return message
        }
        return null
    }

    @Test
    fun `dado um livro com capítulo ilegível quando abro esse capítulo pelo sumário então o erro do leitor chega e aparece na tela`() {
        messages.clear()

        openFromContents("Seção 2")

        val failed = awaitMessage { it is ReaderMessage.Failed }
        assertEquals(
            "Expected section-failed message when opening unreadable chapter; messages seen: $seen",
            ReaderMessage.Failed("section-failed"),
            failed,
        )
        val errorText = compose.activity.getString(R.string.reader_failed)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(errorText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(errorText).assertExists()
    }

    @Test
    fun `dado um livro com capítulo ilegível no meio quando pulo para o capítulo seguinte pelo sumário então ele abre sem erro`() {
        messages.clear()

        openFromContents("Seção 3")

        val relocated = awaitMessage { message ->
            if (message is ReaderMessage.Failed) throw AssertionError("Unexpected failure on readable chapter: $message")
            message is ReaderMessage.Relocated && message.section == 2
        }
        assertNotNull("Expected relocate to section 3; messages seen: $seen", relocated)
    }
}
