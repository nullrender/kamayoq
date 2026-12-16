package app.kamayoq.android

import android.content.Context
import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.reader.EpubContents
import app.kamayoq.core.reader.ReaderContents
import app.kamayoq.core.reader.ReaderPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderPageTest {
    private val context = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val origin get() = Uri.parse(ReaderPolicy.ORIGIN)

    private class RecordingWebView(context: Context) : WebView(context) {
        val posted = mutableListOf<Pair<String?, Uri>>()

        override fun postWebMessage(message: WebMessage, targetOrigin: Uri) {
            posted += message.data to targetOrigin
        }
    }

    private fun webView() = RecordingWebView(context)

    private fun splitChapters(count: Int): Int {
        val entries = mapOf(
            "META-INF/container.xml" to """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
            """.trimIndent(),
            "OEBPS/content.opf" to """
                <?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="i0" href="c1.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine><itemref idref="i0"/></spine>
                </package>
            """.trimIndent(),
            "OEBPS/nav.xhtml" to buildString {
                append("""<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>""")
                for (index in 0 until count) {
                    append("""<li><a href="c1.xhtml#cap-$index">Cap. ${index + 1}</a></li>""")
                }
                append("</ol></nav></body></html>")
            },
        )
        return EpubContents.read(entries::get).chapters.size
    }

    @Test
    fun `dado um romance compilado com mais de 5 000 capítulos, quando vou ao capítulo 5 500, então não lança exceção e envia o comando do capítulo`() {
        assertEquals(6_000, splitChapters(6_000))
        val view = webView()

        view.goToChapter(5_500)

        assertEquals(listOf("""{"type":"chapter","index":5500}""" to origin), view.posted)
    }

    @Test
    fun `dado o capítulo 5 500 de um romance compilado, quando uso Ir para dentro dele, então não lança exceção e envia a fração com o capítulo`() {
        val view = webView()

        view.goToFraction(0.5, chapter = 5_500)

        assertEquals(listOf("""{"type":"fraction","value":0.5000,"chapter":5500}""" to origin), view.posted)
    }

    @Test
    fun `dado um índice ou fração fora do limite, quando peço para ir ao capítulo, à fração ou ao sumário, então recusa sem lançar exceção e não envia comando`() {
        val view = webView()

        view.goToChapter(-1)
        view.goToChapter(EpubContents.MAX_ITEMS)
        view.goToFraction(0.5, chapter = -1)
        view.goToFraction(0.5, chapter = EpubContents.MAX_ITEMS)
        view.goToFraction(1.5, chapter = 0)
        view.goToFraction(Double.NaN, chapter = 0)
        view.goToContents(-1)
        view.goToContents(ReaderContents.MAX_ITEMS)

        assertEquals(emptyList<Pair<String?, Uri>>(), view.posted)
    }
}
