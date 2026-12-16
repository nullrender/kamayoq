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
import app.kamayoq.core.reader.ReaderMessage
import app.kamayoq.epubfixtures.EpubFixtures
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// After a section fails to load, the paginator must report the failure without wedging its state
// so navigating to another readable chapter of the same book still succeeds.
@RunWith(AndroidJUnit4::class)
class ReaderUnreadableSectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Session(
        val webView: WebView,
        val messages: LinkedBlockingQueue<ReaderMessage>,
        val console: MutableList<String>,
    )

    private fun withBook(epub: ByteArray, check: (Session) -> Unit) {
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "unreadable-page.epub").apply { writeBytes(epub) }
        val messages = LinkedBlockingQueue<ReaderMessage>()
        try {
            EpubArchive.open(file).use { archive ->
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    lateinit var session: Session
                    scenario.onActivity { activity ->
                        val client = ReaderClient(activity.assets, ReaderBook(archive, token = "unreadable1", position = null))
                        val webView = WebView(activity)
                        val console = CopyOnWriteArrayList<String>()
                        activity.setContentView(webView)
                        webView.webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                console += "${message.messageLevel()}: ${message.message()}"
                                return true
                            }
                        }
                        webView.loadReaderPage(client, messages::add)
                        session = Session(webView, messages, console)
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

    private fun Session.nextMessage(seconds: Long = 15, predicate: (ReaderMessage) -> Boolean): ReaderMessage? {
        val deadline = SystemClock.uptimeMillis() + seconds * 1_000
        while (SystemClock.uptimeMillis() < deadline) {
            val message = messages.poll(500, TimeUnit.MILLISECONDS) ?: continue
            if (predicate(message)) return message
        }
        return null
    }

    private fun Session.awaitRestored() {
        val restored = nextMessage(seconds = 60) { message ->
            if (message is ReaderMessage.Failed || message is ReaderMessage.Refused) {
                throw AssertionError("Reader failed on opening section 1: $message; console: $console")
            }
            message == ReaderMessage.Restored
        }
        assertNotNull("No restore arrived; console: $console", restored)
    }

    private fun Session.visibleText(): String =
        JSONTokener(
            evaluate(
                "document.querySelector('foliate-view').renderer.getContents().map(c => c.doc.body.textContent).join(' ')",
            ),
        ).nextValue() as String

    @Test
    fun `dado um livro com capítulo ilegível no meio quando tento abri-lo e depois vou ao capítulo seguinte então o erro chega e o outro capítulo abre`() {
        withBook(EpubFixtures.unreadableSection()) { session ->
            session.awaitRestored()
            session.messages.clear()

            instrumentation.runOnMainSync { session.webView.goToContents(1) }

            val failed = session.nextMessage { it is ReaderMessage.Failed }
            assertEquals(
                "Expected section-failed message; console: ${session.console}",
                ReaderMessage.Failed("section-failed"),
                failed,
            )
            session.messages.clear()

            instrumentation.runOnMainSync { session.webView.goToContents(2) }

            val relocated = session.nextMessage { message ->
                if (message is ReaderMessage.Failed) {
                    throw AssertionError("Unexpected failure after moving to readable section 3: $message; console: ${session.console}")
                }
                message is ReaderMessage.Relocated && message.section == 2
            }
            assertNotNull("Expected section 3 to load after section 2 failed; console: ${session.console}", relocated)
            val text = session.visibleText()
            assertTrue("Expected section 3 text on screen, got: ${text.take(200)}", "Seção 3" in text)
        }
    }
}
