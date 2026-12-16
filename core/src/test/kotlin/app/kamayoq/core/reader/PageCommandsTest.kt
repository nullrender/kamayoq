package app.kamayoq.core.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class PageCommandsTest {
    private fun splitContents(chapterCount: Int): BookContents {
        val container = """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
            <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent()
        val opf = """
            <?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
            <manifest>
            <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
            <item id="i0" href="c1.xhtml" media-type="application/xhtml+xml"/>
            </manifest>
            <spine><itemref idref="i0"/></spine>
            </package>
        """.trimIndent()
        val nav = buildString {
            append("""<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>""")
            for (index in 0 until chapterCount) {
                append("""<li><a href="c1.xhtml#cap-$index">Cap. ${index + 1}</a></li>""")
            }
            append("</ol></nav></body></html>")
        }
        val entries = mapOf(
            "META-INF/container.xml" to container,
            "OEBPS/content.opf" to opf,
            "OEBPS/nav.xhtml" to nav,
        )
        return EpubContents.read(entries::get)
    }

    @Test
    fun `dado um sumário com mais de 5 000 capítulos, quando monto o comando para o capítulo 5 500, então ele chega ao capítulo e recusa fora do limite`() {
        val contents = splitContents(6_000)
        assertEquals(6_000, contents.chapters.size)
        val relocated = assertIs<ReaderMessage.Relocated>(
            ReaderMessage.parse(
                """{"type":"relocated","section":0,"sections":1,"cfi":"epubcfi(/6/2!/4/2)","fraction":0.9,"reason":"page","chapter":5500,"chapterFraction":0.25}""",
            ),
        )
        assertEquals(5_500, relocated.chapter)

        assertEquals("""{"type":"chapter","index":5500}""", PageCommands.chapter(5_500))
        assertEquals("""{"type":"chapter","index":19999}""", PageCommands.chapter(EpubContents.MAX_ITEMS - 1))
        assertNull(PageCommands.chapter(-1))
        assertNull(PageCommands.chapter(EpubContents.MAX_ITEMS))
    }

    @Test
    fun `dado o capítulo 5 500, quando monto o comando de Ir para, então ele leva a fração e o capítulo e recusa fora do limite`() {
        assertEquals("""{"type":"fraction","value":0.5000,"chapter":5500}""", PageCommands.fraction(0.5, chapter = 5_500))
        assertEquals("""{"type":"fraction","value":0.2500}""", PageCommands.fraction(0.25))
        assertNull(PageCommands.fraction(0.5, chapter = -1))
        assertNull(PageCommands.fraction(0.5, chapter = EpubContents.MAX_ITEMS))
        assertNull(PageCommands.fraction(-0.1))
        assertNull(PageCommands.fraction(1.1))
        assertNull(PageCommands.fraction(Double.NaN))
    }

    @Test
    fun `dado um item do sumário, quando monto o comando do sumário, então ele aceita até o limite do sumário e recusa fora sem exceção`() {
        assertEquals("""{"type":"contents","index":0}""", PageCommands.contents(0))
        assertEquals("""{"type":"contents","index":4999}""", PageCommands.contents(ReaderContents.MAX_ITEMS - 1))
        assertNull(PageCommands.contents(-1))
        assertNull(PageCommands.contents(ReaderContents.MAX_ITEMS))
    }
}
