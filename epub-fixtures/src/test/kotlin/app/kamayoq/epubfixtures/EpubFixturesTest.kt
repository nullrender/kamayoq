package app.kamayoq.epubfixtures

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.w3c.dom.Node
import org.xml.sax.InputSource

class EpubFixturesTest {

    private class Entry(val zip: ZipEntry, val text: String)

    private fun entriesOf(epub: ByteArray): List<Entry> {
        val entries = mutableListOf<Entry>()
        ZipInputStream(ByteArrayInputStream(epub)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries += Entry(entry, zip.readBytes().decodeToString())
            }
        }
        return entries
    }

    private fun List<Entry>.text(name: String) = single { it.zip.name == name }.text

    private val allEpubs =
        listOf(
            EpubFixtures.short(),
            EpubFixtures.styled(),
            EpubFixtures.fixedColors(),
            EpubFixtures.boxedColors(),
            EpubFixtures.pseudoElementColors(),
            EpubFixtures.inheritedBoxColors(),
            EpubFixtures.varInheritedBoxColors(),
            EpubFixtures.twoScreens(),
            EpubFixtures.shortSections(),
            EpubFixtures.shortLastSection(),
            EpubFixtures.illustrated(),
            EpubFixtures.compiled(),
            EpubFixtures.epub2WithNcx(),
            EpubFixtures.hostile(),
            EpubFixtures.links(),
            EpubFixtures.fixedLayout(),
            EpubFixtures.missingSection(),
            EpubFixtures.positions(),
            EpubFixtures.shortLeadPositions(),
            EpubFixtures.positionsCompiled(),
            EpubFixtures.largeSections(),
            EpubFixtures.wrappedLargeSection(),
            EpubFixtures.novel(),
        )

    @Test
    fun `dado o romance em volumes, então a capa fica fora do sumário, que tem dois volumes e um destino repetido`() {
        val entries = entriesOf(EpubFixtures.novel())
        val nav = entries.text("OEBPS/nav.xhtml")

        assertEquals(5, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        assertFalse("capa.xhtml" in nav)
        assertContains(nav, """<li><a href="v1.xhtml">Volume 1</a><ol>""")
        // The second volume's title page is a section of its own, before the section of its chapters.
        assertContains(nav, """<li><a href="rosto2.xhtml">Volume 2</a><ol>""")
        assertFalse("cap-" in entries.text("OEBPS/rosto2.xhtml"))
        assertEquals(2, Regex("""href="v2\.xhtml#cap-5"""").findAll(nav).count())
        assertContains(entries.text("OEBPS/v2.xhtml"), """id="cap-5"""")
    }

    @Test
    fun `dado o gerador, quando crio um EPUB, então mimetype é a primeira entrada, sem compressão`() {
        for (epub in allEpubs) {
            val first = entriesOf(epub).first()
            assertEquals("mimetype", first.zip.name)
            assertEquals(ZipEntry.STORED, first.zip.method)
            assertEquals("application/epub+zip", first.text)
        }
    }

    @Test
    fun `dado o gerador, quando crio um EPUB 3, então o pacote tem exatamente um nav e um dcterms modified`() {
        for (epub in listOf(EpubFixtures.short(), EpubFixtures.compiled())) {
            val opf = entriesOf(epub).text("OEBPS/content.opf")
            assertEquals(1, Regex("""properties="nav"""").findAll(opf).count())
            assertEquals(1, Regex("""property="dcterms:modified"""").findAll(opf).count())
        }
    }

    @Test
    fun `dado qualquer EPUB gerado, então o container aponta para o pacote`() {
        for (epub in allEpubs) {
            assertContains(entriesOf(epub).text("META-INF/container.xml"), """full-path="OEBPS/content.opf"""")
        }
    }

    @Test
    fun `dado o EPUB curto, então ele tem três seções, com cada uma no spine e no sumário`() {
        val entries = entriesOf(EpubFixtures.short())
        val opf = entries.text("OEBPS/content.opf")

        assertEquals(3, Regex("<itemref ").findAll(opf).count())
        assertEquals(3, Regex("<li>").findAll(entries.text("OEBPS/nav.xhtml")).count())
        assertContains(entries.text("OEBPS/s2.xhtml"), "Seção 2")
    }

    @Test
    fun `dado o EPUB compilado, então é um spine só acima de 512 KiB, com capítulos no sumário por âncora`() {
        val entries = entriesOf(EpubFixtures.compiled())
        val section = entries.text("OEBPS/s1.xhtml")

        assertEquals(1, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        assertTrue(section.encodeToByteArray().size > 512 * 1024)
        assertContains(entries.text("OEBPS/nav.xhtml"), """href="s1.xhtml#cap-2"""")
        assertContains(section, """id="cap-2"""")
    }

    @Test
    fun `dado o EPUB 2, então o sumário vem do NCX e não há nav`() {
        val entries = entriesOf(EpubFixtures.epub2WithNcx())
        val opf = entries.text("OEBPS/content.opf")

        assertContains(opf, """version="2.0"""")
        assertContains(opf, """<spine toc="ncx">""")
        assertContains(entries.text("OEBPS/toc.ncx"), "<navPoint ")
        assertFalse("""properties="nav"""" in opf)
    }

    @Test
    fun `dado qualquer EPUB gerado, então todo XML dele é bem formado`() {
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        for (epub in allEpubs) {
            for (entry in entriesOf(epub).filter { it.zip.name.substringAfterLast('.') in setOf("xml", "opf", "xhtml", "ncx") }) {
                parser.parse(InputSource(StringReader(entry.text)))
            }
        }
    }

    @Test
    fun `dado o livro hostil, então cada ataque tem a sua seção, na ordem das listas`() {
        val entries = entriesOf(EpubFixtures.hostile())
        val cases = EpubFixtures.HOSTILE_SCRIPTS + EpubFixtures.HOSTILE_REQUESTS

        assertEquals(cases.size, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        for ((index, case) in cases.withIndex()) assertContains(entries.text("OEBPS/s${index + 1}.xhtml"), "Caso $case")
        assertContains(entries.text("OEBPS/evil.js"), "pwned-book-script")
    }

    // Piece 14 tells a page by the words on it: a word seen twice in the book could match the wrong page.
    @Test
    fun `dado os livros de posição, então cada palavra do texto aparece uma vez só no livro`() {
        for (epub in listOf(EpubFixtures.positions(), EpubFixtures.positionsCompiled())) {
            val words = entriesOf(epub)
                .filter { it.zip.name.matches(Regex("""OEBPS/s\d+\.xhtml""")) }
                .flatMap { entry -> Regex("""m\d+n\d+""").findAll(entry.text).map { it.value }.toList() }

            assertTrue(words.size > 1_000, "only ${words.size} words")
            assertEquals(words.size, words.toSet().size)
        }
    }

    @Test
    fun `dado o livro de posição, então a segunda seção abre com âncora vazia e tabela sem tbody`() {
        val section = entriesOf(EpubFixtures.positions()).text("OEBPS/s2.xhtml")

        assertContains(section, """<a id="x"/>""")
        assertContains(section, "<table><tr>")
        assertFalse("tbody" in section)
        assertContains(section, """id="parte-2-1"""")
    }

    @Test
    fun `dado o livro de posições com começo curto, então tem três seções de dois, dois e oito parágrafos com palavras únicas`() {
        val entries = entriesOf(EpubFixtures.shortLeadPositions())
        val opf = entries.text("OEBPS/content.opf")

        assertEquals(3, Regex("<itemref ").findAll(opf).count())
        assertEquals(3, Regex("<li>").findAll(entries.text("OEBPS/nav.xhtml")).count())
        assertEquals(2, Regex("<p>").findAll(entries.text("OEBPS/s1.xhtml")).count())
        assertEquals(2, Regex("<p>").findAll(entries.text("OEBPS/s2.xhtml")).count())
        assertEquals(8, Regex("<p>").findAll(entries.text("OEBPS/s3.xhtml")).count())
        assertContains(entries.text("OEBPS/s3.xhtml"), """id="parte-3-1"""")
        val words = (1..3).flatMap { number ->
            Regex("""m\d+n\d+""").findAll(entries.text("OEBPS/s$number.xhtml")).map { it.value }.toList()
        }
        assertEquals(12 * 40, words.size)
        assertEquals(words.size, words.toSet().size)
    }

    @Test
    fun `dado o livro de posição compilado, então é um spine só acima do limite de pedaços do paginator`() {
        val entries = entriesOf(EpubFixtures.positionsCompiled())

        assertEquals(1, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        assertTrue(entries.text("OEBPS/s1.xhtml").encodeToByteArray().size > 512 * 1024)
        assertContains(entries.text("OEBPS/s1.xhtml"), """id="cap-30"""")
    }

    @Test
    fun `dado o gerador, quando crio duas vezes, então os bytes são iguais`() {
        assertContentEquals(EpubFixtures.short(), EpubFixtures.short())
    }

    @Test
    fun `dado o livro com cores fixas, então o CSS fixa cor escura no corpo, nos parágrafos e no link`() {
        val section = entriesOf(EpubFixtures.fixedColors()).text("OEBPS/s1.xhtml")

        assertContains(section, "body { color: #222; }")
        assertContains(section, "p { color: black; }")
        assertContains(section, """id="dark-link"""")
        assertContains(section, """id="bright-link"""")
    }

    @Test
    fun `dado o livro com caixas coloridas, então traz bloco de código escuro, quadro claro e textos transparentes`() {
        val section = entriesOf(EpubFixtures.boxedColors()).text("OEBPS/s1.xhtml")

        assertContains(section, "pre.code-box { background-color: #272822; color: #f8f8f2; padding: 8px; }")
        assertContains(section, "pre.code-box .code-keyword { color: #66d9ef; }")
        assertContains(section, "aside.callout { background-color: #eeeeee; color: #1a1a1a; padding: 8px; }")
        assertContains(section, ".hidden-text { color: transparent; }")
        assertContains(section, """id="code-box"""")
        assertContains(section, """id="code-keyword"""")
        assertContains(section, """id="callout"""")
        assertContains(section, """id="callout-text"""")
        assertContains(section, """id="hidden-css"""")
        assertContains(section, """id="hidden-inline"""")
    }

    @Test
    fun `dado o livro com pseudo-elementos coloridos, então traz marcador before vermelho e capitular first-letter escura com letra branca`() {
        val section = entriesOf(EpubFixtures.pseudoElementColors()).text("OEBPS/s1.xhtml")

        assertContains(section, ".tag::before { content: 'Nota'; background: #c00; color: #fff; padding: 2px 6px; margin-right: 6px; }")
        assertContains(section, ".dropcap::first-letter { background-color: #8b0000; color: #fff; padding: 2px 4px; }")
        assertContains(section, """id="tag"""")
        assertContains(section, """id="dropcap"""")
        assertContains(section, """id="prose"""")
    }

    @Test
    fun `dado o livro com cor herdada na caixa, então traz citação cinza com caixa escura sem cor própria e caixa igual fora dela`() {
        val section = entriesOf(EpubFixtures.inheritedBoxColors()).text("OEBPS/s1.xhtml")

        assertContains(section, ".quote { color: #8a8a8a; }")
        assertContains(section, ".box { background: #333; padding: 8px; }")
        assertContains(section, """id="quote"""")
        assertContains(section, """id="quote-text"""")
        assertContains(section, """id="quoted-box"""")
        assertContains(section, """id="plain-box"""")
    }

    @Test
    fun `dado o livro com caixa em cor por variável, então traz citação com var e caixa clara sem cor própria`() {
        val section = entriesOf(EpubFixtures.varInheritedBoxColors()).text("OEBPS/s1.xhtml")

        assertContains(section, ":root { --ink: #222; }")
        assertContains(section, ".quote { color: var(--ink); }")
        assertContains(section, ".box { background: #ddd; padding: 8px; }")
        assertContains(section, """id="quote"""")
        assertContains(section, """id="quote-text"""")
        assertContains(section, """id="quoted-box"""")
    }

    @Test
    fun `dado o livro de seções curtas, então tem quatro seções de um parágrafo no spine e no sumário`() {
        val entries = entriesOf(EpubFixtures.shortSections())
        val opf = entries.text("OEBPS/content.opf")

        assertEquals(4, Regex("<itemref ").findAll(opf).count())
        assertEquals(4, Regex("<li>").findAll(entries.text("OEBPS/nav.xhtml")).count())
        for (number in 1..4) {
            val section = entries.text("OEBPS/s$number.xhtml")
            assertEquals(1, Regex("<p>").findAll(section).count())
        }
    }

    @Test
    fun `dado o livro de última seção curta, então a penúltima tem sete parágrafos e a última tem um`() {
        val entries = entriesOf(EpubFixtures.shortLastSection())
        val opf = entries.text("OEBPS/content.opf")

        assertEquals(2, Regex("<itemref ").findAll(opf).count())
        assertEquals(7, Regex("<p>").findAll(entries.text("OEBPS/s1.xhtml")).count())
        assertEquals(1, Regex("<p>").findAll(entries.text("OEBPS/s2.xhtml")).count())
    }

    @Test
    fun `dado o livro com capítulo ilegível, então o arquivo abre, o primeiro e o terceiro leem e o segundo falha ao ler`() {
        val bytes = EpubFixtures.unreadableSection()
        assertContentEquals(bytes, EpubFixtures.unreadableSection())
        val file = File.createTempFile("unreadable-section", ".epub")
        try {
            file.writeBytes(bytes)
            ZipFile(file).use { zip ->
                fun text(name: String) = zip.getInputStream(zip.getEntry(name)).use { it.readBytes().decodeToString() }

                assertEquals(3, Regex("<itemref ").findAll(text("OEBPS/content.opf")).count())
                assertContains(text("OEBPS/nav.xhtml"), """href="s2.xhtml"""")
                assertContains(text("OEBPS/s1.xhtml"), "Seção 1")
                assertContains(text("OEBPS/s3.xhtml"), "Seção 3")
                assertFailsWith<IOException> {
                    zip.getInputStream(zip.getEntry("OEBPS/s2.xhtml")).use { it.readBytes() }
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `dado o livro com capítulo ausente, então o sumário e o spine listam três seções mas o arquivo do meio falta no ZIP`() {
        val bytes = EpubFixtures.missingSection()
        assertContentEquals(bytes, EpubFixtures.missingSection())
        val entries = entriesOf(bytes)
        val names = entries.map { it.zip.name }.toSet()

        assertEquals(3, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        assertContains(entries.text("OEBPS/nav.xhtml"), """href="s2.xhtml"""")
        assertContains(entries.text("OEBPS/s1.xhtml"), "Seção 1")
        assertContains(entries.text("OEBPS/s3.xhtml"), "Seção 3")
        assertFalse("OEBPS/s2.xhtml" in names)
    }

    @Test
    fun `dado o livro com várias seções grandes, então cada seção passa de 512 KiB e traz a própria folha de estilo`() {
        val entries = entriesOf(EpubFixtures.largeSections())

        assertEquals(3, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        for (number in 1..3) {
            val section = entries.text("OEBPS/s$number.xhtml")
            assertTrue(section.encodeToByteArray().size > 512 * 1024)
            assertContains(section, """href="styles/s$number.css"""")
            assertContains(section, """id="cap-$number-15"""")
            assertContains(entries.text("OEBPS/styles/s$number.css"), "section $number")
        }
        assertContains(entries.text("OEBPS/nav.xhtml"), """href="s2.xhtml#cap-2-15"""")
    }

    @Test
    fun `dado o livro com seção grande embrulhada, então a primeira passa de 512 KiB com todo o texto dentro de body div div e a segunda vem em seguida`() {
        val entries = entriesOf(EpubFixtures.wrappedLargeSection())
        val section1 = entries.text("OEBPS/s1.xhtml")
        val section2 = entries.text("OEBPS/s2.xhtml")

        assertEquals(2, Regex("<itemref ").findAll(entries.text("OEBPS/content.opf")).count())
        assertEquals(2, Regex("<li>").findAll(entries.text("OEBPS/nav.xhtml")).count())
        assertTrue(section1.encodeToByteArray().size > 512 * 1024)

        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(InputSource(StringReader(section1)))
        val body = doc.getElementsByTagName("body").item(0)
        val bodyElements = (0 until body.childNodes.length)
            .map(body.childNodes::item)
            .filter { it.nodeType == Node.ELEMENT_NODE }
        assertEquals(listOf("div"), bodyElements.map { it.localName })
        val outerDiv = bodyElements.single()
        val outerElements = (0 until outerDiv.childNodes.length)
            .map(outerDiv.childNodes::item)
            .filter { it.nodeType == Node.ELEMENT_NODE }
        assertEquals(listOf("div"), outerElements.map { it.localName })
        val innerDiv = outerElements.single()
        assertEquals(body.textContent.trim(), innerDiv.textContent.trim())
        assertContains(innerDiv.textContent, "Fim da seção grande.")

        assertContains(section2, "Seção 2")
        assertEquals(16, Regex("<p>").findAll(section2).count())
    }
}
