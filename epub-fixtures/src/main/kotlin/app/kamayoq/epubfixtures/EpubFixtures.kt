package app.kamayoq.epubfixtures

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Small books with invented text. A generated file only proves what the generator writes: obfuscated
 * fonts, DOCTYPEs and malformed XHTML appear only with real books, on a real phone.
 */
object EpubFixtures {
    private const val PACKAGE = "OEBPS/content.opf"
    private const val MINIMUM_COMPILED_BYTES = 512 * 1024

    // A fixed date so the same book always gives the same bytes.
    private const val ENTRY_TIME = 1_767_225_600_000L

    /**
     * EPUB 3 with three sections, each one in the spine and in the table of contents. The last
     * paragraphs carry the book's own color and the book's own typography from its stylesheet.
     */
    fun short(): ByteArray {
        val sections = (1..3).map { number ->
            Section(
                "s$number.xhtml",
                "Seção $number",
                paragraphs(number, 12) +
                    """<p id="book-color" style="color: rgb(23, 67, 89)">Cor do livro.</p>""" + "\n" +
                    """<p class="book-type">Tipo do livro.</p>""",
                head = """<style>.book-type { font-size: 20px; line-height: 2; text-indent: 0; }</style>""",
            )
        }
        return epub3("Livro curto", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * EPUB 3 with one section that styles itself as editions do: a scene break centered by a class,
     * a paragraph in a font of its own, and plain paragraphs, for the reader's settings (slice 5).
     */
    fun styled(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            paragraphs(1, 4) + "\n" +
                """<p class="scene">* * *</p>""" + "\n" +
                """<p class="book-font">Letra do livro.</p>""" + "\n" +
                paragraphs(2, 4),
            head = """<style>.scene { text-align: center; text-indent: 0; } .book-font { font-family: monospace; }</style>""",
        )
        return epub3("Livro com estilo", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 whose stylesheet pins dark text colors on the body, paragraphs and links, plus one
     * light link that keeps contrast on dark themes.
     */
    fun fixedColors(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<p id="prose">O faroleiro anotou a maré antes de acender a lâmpada do cais.</p>""" + "\n" +
                """<p><a id="dark-link" href="#prose">Voltar ao começo</a> e <a id="bright-link" href="#prose">nota clara</a>.</p>""" + "\n" +
                paragraphs(1, 4),
            head = """<style>body { color: #222; } p { color: black; } a#dark-link { color: #0000ee; } a#bright-link { color: #7db4ff; }</style>""",
        )
        return epub3("Livro com cores fixas", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with a dark code block carrying light text and a highlighted keyword span, a light
     * callout box carrying dark text, and text hidden with `color: transparent` and alpha zero.
     */
    fun boxedColors(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<pre id="code-box" class="code-box"><span id="code-keyword" class="code-keyword">const</span> valor = 42;</pre>""" + "\n" +
                """<aside id="callout" class="callout"><p id="callout-text">Nota em quadro claro.</p></aside>""" + "\n" +
                """<p id="hidden-css" class="hidden-text">Texto oculto por folha de estilo.</p>""" + "\n" +
                """<p id="hidden-inline" style="color: rgba(0, 0, 0, 0)">Texto oculto por estilo inline.</p>""" + "\n" +
                """<p id="prose">O faroleiro anotou a maré antes de acender a lâmpada do cais.</p>""" + "\n" +
                paragraphs(1, 2),
            head = """<style>body { color: #222; } pre.code-box { background-color: #272822; color: #f8f8f2; padding: 8px; } pre.code-box .code-keyword { color: #66d9ef; } aside.callout { background-color: #eeeeee; color: #1a1a1a; padding: 8px; } .hidden-text { color: transparent; }</style>""",
        )
        return epub3("Livro com caixas coloridas", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with a `::before` badge and a `::first-letter` drop cap that each paint their own dark
     * background behind white text, plus regular body prose.
     */
    fun pseudoElementColors(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<p id="tag" class="tag">Aviso sobre a maré alta no cais.</p>""" + "\n" +
                """<p id="dropcap" class="dropcap">Quando o farol acendeu, a maré já cobria o cais.</p>""" + "\n" +
                """<p id="prose">O faroleiro anotou a maré antes de acender a lâmpada do cais.</p>""" + "\n" +
                paragraphs(1, 2),
            head = """<style>body { color: #222; } .tag::before { content: 'Nota'; background: #c00; color: #fff; padding: 2px 6px; margin-right: 6px; } .dropcap::first-letter { background-color: #8b0000; color: #fff; padding: 2px 4px; }</style>""",
        )
        return epub3("Livro com pseudo-elementos coloridos", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with a muted-color quote wrapping a dark-background box that declares no text color of
     * its own, alongside the same box outside the quote as a control.
     */
    fun inheritedBoxColors(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<div id="quote" class="quote"><p id="quote-text">Citação com cor própria fora da caixa.</p><div id="quoted-box" class="box">Texto na caixa dentro da citação.</div></div>""" + "\n" +
                """<div id="plain-box" class="box">Texto na caixa fora da citação.</div>""" + "\n" +
                paragraphs(1, 2),
            head = """<style>.quote { color: #8a8a8a; } .box { background: #333; padding: 8px; }</style>""",
        )
        return epub3("Livro com cor herdada na caixa", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with a `var()`-colored quote wrapping a light-background box that declares no text
     * color of its own.
     */
    fun varInheritedBoxColors(): ByteArray {
        val section = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<div id="quote" class="quote"><p id="quote-text">Citação com cor por variável fora da caixa.</p><div id="quoted-box" class="box">Texto na caixa dentro da citação.</div></div>""" + "\n" +
                paragraphs(1, 2),
            head = """<style>:root { --ink: #222; } .quote { color: var(--ink); } .box { background: #ddd; padding: 8px; }</style>""",
        )
        return epub3("Livro com caixa em cor por variável", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with a single short section of about two phone screens, so scrolled progress measured
     * at the top of the viewport stops near half the section at the bottom.
     */
    fun twoScreens(): ByteArray {
        val body = (1..7).joinToString("\n") { number ->
            val sentence = "O faroleiro anotou a maré $number antes de acender a lâmpada do cais. "
            "<p>" + sentence.repeat(3) + "</p>"
        }
        val section = Section("s1.xhtml", "Capítulo 1", body)
        return epub3("Seção curta", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * EPUB 3 with [count] one-paragraph sections, each fitting on a single column of a two-column
     * spread. With an even count, the last section shares the final spread with the penultimate one.
     */
    fun shortSections(count: Int = 4): ByteArray {
        require(count >= 2) { "shortSections needs at least two sections" }
        val sections = (1..count).map { number ->
            Section(
                "s$number.xhtml",
                "Seção $number",
                "<p>O faroleiro anotou a maré $number antes de acender a lâmpada do cais.</p>",
            )
        }
        return epub3("Seções curtas", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * EPUB 3 with a penultimate section of about two phone screens and a one-paragraph last section
     * shorter than one screen, so at the bottom in Scroll mode the top of the viewport still lies
     * inside the penultimate section.
     */
    fun shortLastSection(): ByteArray {
        val firstBody = (1..7).joinToString("\n") { number ->
            val sentence = "O faroleiro anotou a maré $number antes de acender a lâmpada do cais. "
            "<p>" + sentence.repeat(3) + "</p>"
        }
        val sections = listOf(
            Section("s1.xhtml", "Capítulo 1", firstBody),
            Section(
                "s2.xhtml",
                "Epílogo",
                "<p>O faroleiro apagou a lâmpada do cais quando a manhã clareou.</p>",
            ),
        )
        return epub3("Última seção curta", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * EPUB 3 with a heading, a superscript footnote mark, an empty marker span, a hidden footnote
     * aside, and a section containing an inline image, for reflow anchor checks on non-prose pages.
     */
    fun illustrated(): ByteArray {
        val hiddenNote = "Nota oculta que não aparece na página e não deve deslocar o ponto médio. ".repeat(12)
        val first = Section(
            "s1.xhtml",
            "Capítulo 1",
            """<p>A maré subiu cedo<sup style="line-height: 0">1</sup><span class="marca"></span> antes que o farol acendesse.</p>""" + "\n" +
                """<aside style="display: none">$hiddenNote</aside>""" + "\n" +
                paragraphs(1, 6),
        )
        val second = Section(
            "s2.xhtml",
            "Ilustração",
            """<figure style="margin: 0"><img id="fig" src="data:image/png;base64,$TINY_PNG_BASE64" style="display: block; width: 220px; height: 220px;" alt="Ilustração"/></figure>""" + "\n" +
                paragraphs(2, 6),
        )
        val sections = listOf(first, second)
        return epub3("Livro ilustrado", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * EPUB 3 built as a bought ebook converted by Calibre is: the font comes in a second stylesheet,
     * the body's class sets it with justified, hyphenated text, an indent in percent, side margins in
     * points and padding above and below; paragraphs of many lengths carry empty print-page markers.
     * [font] is a font file the caller supplies: TrueType, or with [openType] an OpenType file with
     * CFF outlines, declared with the type Calibre gives it. [firstChapter] is the first chapter's
     * paragraph count.
     */
    fun ownFont(font: ByteArray, openType: Boolean = false, firstChapter: Int = 8): ByteArray {
        val fontFile = if (openType) "livro.otf" else "livro.ttf"
        val fontType = if (openType) "application/vnd.ms-opentype" else "font/ttf"
        val head = """<link rel="stylesheet" type="text/css" href="styles/book.css"/>""" +
            """<link rel="stylesheet" type="text/css" href="styles/page.css"/>"""
        // A short first chapter by default, so a test pages into the second one with the first still loaded before it.
        // A third chapter, for a jump from the Contents that skips the one between.
        val sections = (1..3).map { number ->
            Section("s$number.xhtml", "Capítulo $number", varied(number, if (number == 1) firstChapter else 40), head, bodyClass = "texto")
        }
        val book = "body.texto { display: block; font-family: Letra do livro; font-size: 1em; hyphens: auto; -webkit-hyphens: auto; " +
            "text-align: justify; text-indent: 3.472%; margin: 0 5pt; padding: 1.6em 0; }\n" +
            ".par { display: block; margin: 0; }\n.marca { }"
        val page = "@page { margin-bottom: 5pt; margin-top: 5pt; }\n" +
            "@font-face { font-family: Letra do livro; src: url(../fonts/$fontFile); }"
        val extra = """<item id="css" href="styles/book.css" media-type="text/css"/>""" + "\n" +
            """<item id="page" href="styles/page.css" media-type="text/css"/>""" + "\n" +
            """<item id="font" href="fonts/$fontFile" media-type="$fontType"/>"""
        return epub3(
            "Livro com letra própria", sections, sections.map { TocItem(it.title, it.file) },
            extraItems = extra,
            files = listOf(
                "OEBPS/styles/book.css" to book.encodeToByteArray(),
                "OEBPS/styles/page.css" to page.encodeToByteArray(),
                "OEBPS/fonts/$fontFile" to font,
            ),
        )
    }

    // Paragraphs from about 160 to 1,400 characters, with an empty print-page marker every few.
    private fun varied(seed: Int, count: Int) = (1..count).joinToString("\n") { number ->
        val sentence = "A lavadeira $seed contou a canção $number à beira do rio largo. "
        val length = listOf(160, 380, 1_400, 260, 900, 520)[number % 6]
        val text = sentence.repeat(length / sentence.length + 1).take(length)
        val marker = if (number % 3 == 0) """<span class="marca" id="page_${seed}_$number"></span>""" else ""
        val half = text.length / 2
        """<p class="par">${text.take(half)}$marker${text.drop(half)}</p>"""
    }

    /** A novel compiled into one spine item above 512 KiB, with its chapters only as anchors. */
    fun compiled(): ByteArray {
        val chapters = 40
        val body = (1..chapters).joinToString("\n") { number ->
            """<h2 id="cap-$number">Capítulo $number</h2>""" + "\n" + paragraphs(number, MINIMUM_COMPILED_BYTES / chapters / PARAGRAPH_BYTES + 1)
        }
        val section = Section("s1.xhtml", "Novela compilada", body)
        return epub3("Novela compilada", listOf(section), (1..chapters).map { TocItem("Capítulo $it", "s1.xhtml#cap-$it") })
    }

    /** EPUB 2: the table of contents comes from an NCX, and there is no nav document. */
    fun epub2WithNcx(): ByteArray {
        val sections = (1..2).map { number -> Section("s$number.xhtml", "Parte $number", paragraphs(number, 6)) }
        val manifest = """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""" + "\n" + sectionItems(sections)
        return zipped(
            sections,
            PACKAGE to packageDocument("2.0", "Livro antigo", metadata = "", manifest, """<spine toc="ncx">""", sections),
            "OEBPS/toc.ncx" to ncx(sections),
        )
    }

    /** A fixed-layout book, which the reader does not open in step 4 and must say so. */
    fun fixedLayout(): ByteArray {
        val section = Section("s1.xhtml", "Página fixa", paragraphs(1, 1))
        return epub3(
            "Livro de página fixa",
            listOf(section),
            listOf(TocItem(section.title, section.file)),
            metadata = """<meta property="rendition:layout">pre-paginated</meta>""",
        )
    }

    /**
     * EPUB 3 with three sections in the spine and table of contents whose middle entry
     * (`OEBPS/s2.xhtml`) has a corrupted local ZIP header: the archive still opens and reads the
     * first and third sections, while reading the second fails with an I/O error.
     */
    fun unreadableSection(): ByteArray {
        val sections = (1..3).map { number ->
            Section("s$number.xhtml", "Seção $number", paragraphs(number, 4))
        }
        val epub = epub3("Capítulo ilegível", sections, sections.map { TocItem(it.title, it.file) })
        return corruptLocalHeader(epub, "OEBPS/s2.xhtml")
    }

    /**
     * EPUB 3 with three sections in the spine and table of contents whose middle entry
     * (`OEBPS/s2.xhtml`) is missing from the ZIP archive: the first and third sections read
     * normally, while trying to open the second fails because its file is absent.
     */
    fun missingSection(): ByteArray {
        val sections = (1..3).map { number ->
            Section("s$number.xhtml", "Seção $number", paragraphs(number, 4))
        }
        val manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" + "\n" + sectionItems(sections)
        val modified = """<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>"""
        return zipped(
            sections.filterNot { it.file == "s2.xhtml" },
            PACKAGE to packageDocument("3.0", "Capítulo ausente", modified, manifest, "<spine>", sections),
            "OEBPS/nav.xhtml" to nav(sections.map { TocItem(it.title, it.file) }),
        )
    }

    /** One section with a link out and a `javascript:` link, each large enough to touch on screen. */
    fun links(): ByteArray {
        val body = listOf(
            """<p style="font-size: 3em"><a id="out" href="https://exemplo.invalid/real">Saída real</a></p>""",
            """<p style="font-size: 3em"><a id="trap" href="javascript:alert(1)">Armadilha</a></p>""",
        ).joinToString("\n")
        val section = Section("s1.xhtml", "Links", body)
        return epub3("Livro de links", listOf(section), listOf(TocItem(section.title, section.file)))
    }

    /**
     * Three sections in which every word is unique, so the words on screen say which page it is. The
     * second opens with an empty anchor written `<a id="x"/>` and a table without `tbody`, which the
     * frame's HTML parser builds otherwise than an XHTML parser does.
     */
    fun positions(): ByteArray {
        val sections = (1..3).map { number ->
            val start = if (number == 2) "<a id=\"x\"/>\n<table><tr><td>Tabela</td><td>sem corpo</td></tr></table>\n" else ""
            Section("s$number.xhtml", "Seção $number", start + numberedParts(number, "Parte", "parte-$number-", 0 until 3, 10))
        }
        return epub3("Livro de posições", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * Three sections whose every word is unique, like [positions], with two paragraphs in each of
     * the first two sections and eight in the third. Reopening inside the third section in Scroll
     * leaves fewer than five screens behind, so the paginator preloads the first section above the
     * second after the restore.
     */
    fun shortLeadPositions(): ByteArray {
        val paragraphsPerSection = listOf(2, 2, 8)
        val sections = paragraphsPerSection.withIndex().map { (index, paragraphs) ->
            val number = index + 1
            Section(
                "s$number.xhtml",
                "Seção $number",
                numberedParts(number, "Parte", "parte-$number-", 1..1, paragraphs),
            )
        }
        return epub3("Livro de posições curtas", sections, sections.map { TocItem(it.title, it.file) })
    }

    /** One spine item above the paginator's 512 KiB threshold, so it renders in chunks, every word unique. */
    fun positionsCompiled(): ByteArray {
        val chapters = 1..40
        val section = Section("s1.xhtml", "Novela de posições", numberedParts(1, "Capítulo", "cap-", chapters, 42))
        return epub3("Novela de posições", listOf(section), chapters.map { TocItem("Capítulo $it", "s1.xhtml#cap-$it") })
    }

    /**
     * Like [positionsCompiled], but every word of chapters 1 to 20 is in a span of its own: that half
     * holds several times the markup per word of the other. The paginator cuts its pieces by markup,
     * so there a share of the text and a share of the markup are far apart.
     */
    fun unevenCompiled(): ByteArray {
        val chapters = 1..40
        val section = Section("s1.xhtml", "Novela desigual", numberedParts(1, "Capítulo", "cap-", chapters, 42) { it <= 20 })
        return epub3("Novela desigual", listOf(section), chapters.map { TocItem("Capítulo $it", "s1.xhtml#cap-$it") })
    }

    /**
     * EPUB 3 with [count] spine sections above the paginator's 512 KiB chunk threshold, each with
     * its own stylesheet and unique words, for checking that large sections left behind release
     * their chunk caches and loader entries.
     */
    fun largeSections(count: Int = 3): ByteArray {
        require(count >= 2) { "largeSections needs at least two sections" }
        val chapters = 1..40
        val sections = (1..count).map { number ->
            Section(
                "s$number.xhtml",
                "Volume $number",
                numberedParts(number, "Capítulo", "cap-$number-", chapters, 42),
                head = """<link rel="stylesheet" type="text/css" href="styles/s$number.css"/>""",
            )
        }
        val toc = (1..count).flatMap { number ->
            chapters.map { chapter -> TocItem("Volume $number - Capítulo $chapter", "s$number.xhtml#cap-$number-$chapter") }
        }
        val extraItems = (1..count).joinToString("\n") { number ->
            """<item id="css$number" href="styles/s$number.css" media-type="text/css"/>"""
        }
        val files = (1..count).map { number ->
            "OEBPS/styles/s$number.css" to "/* section $number */\n".encodeToByteArray()
        }
        return epub3("Volumes grandes", sections, toc, extraItems = extraItems, files = files)
    }

    /**
     * EPUB 3 with a large first section (> 512 KiB) whose entire text sits inside `body > div > div`
     * so the paginator splits it into chunks whose trailing chunks are empty, followed by a regular
     * second section.
     */
    fun wrappedLargeSection(): ByteArray {
        val largeBody = "<div><div>\n<h1>Seção grande</h1>\n" +
            paragraphs(1, MINIMUM_COMPILED_BYTES / PARAGRAPH_BYTES + 16) + "\n" +
            """<p id="fim-grande">Fim da seção grande.</p>""" + "\n" +
            "</div></div>"
        val sections = listOf(
            Section("s1.xhtml", "Seção grande", largeBody, includeHeading = false),
            Section("s2.xhtml", "Seção 2", paragraphs(2, 16)),
        )
        return epub3("Seção grande embrulhada", sections, sections.map { TocItem(it.title, it.file) })
    }

    /**
     * A compiled novel as the convention splits it: a cover outside the table of contents, two volumes
     * whose title pages lead into their chapters (the first shares a screen with chapter 1, the second
     * is a section of its own), chapters as anchors and one as a whole section, and a last item that
     * repeats the destination of chapter 5. Every word is unique.
     */
    fun novel(): ByteArray {
        val sections = listOf(
            Section("capa.xhtml", "Capa", numberedParts(1, "Capa", "capa-", 1..1, 4)),
            Section("v1.xhtml", "Volume 1", numberedParts(2, "Capítulo", "cap-", 1..2, NOVEL_PARAGRAPHS)),
            Section("c3.xhtml", "Capítulo 3", numberedParts(3, "Trecho", "trecho-", 1..1, NOVEL_PARAGRAPHS)),
            Section("rosto2.xhtml", "Volume 2", numberedParts(5, "Rosto", "rosto-", 2..2, 4)),
            Section("v2.xhtml", "Capítulos do volume 2", numberedParts(4, "Capítulo", "cap-", 4..5, NOVEL_PARAGRAPHS)),
        )
        val toc = """
            <li><a href="v1.xhtml">Volume 1</a><ol>
            <li><a href="v1.xhtml#cap-1">Capítulo 1</a></li>
            <li><a href="v1.xhtml#cap-2">Capítulo 2</a></li>
            <li><a href="c3.xhtml">Capítulo 3</a></li>
            </ol></li>
            <li><a href="rosto2.xhtml">Volume 2</a><ol>
            <li><a href="v2.xhtml#cap-4">Capítulo 4</a></li>
            <li><a href="v2.xhtml#cap-5">Capítulo 5</a></li>
            <li><a href="v2.xhtml#cap-5">Epílogo</a></li>
            </ol></li>
        """.flat()
        val manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" + "\n" + sectionItems(sections)
        val modified = """<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>"""
        return zipped(
            sections,
            PACKAGE to packageDocument("3.0", "Novela em volumes", modified, manifest, "<spine>", sections),
            "OEBPS/nav.xhtml" to navDocument(toc),
        )
    }

    private const val NOVEL_PARAGRAPHS = 24

    /**
     * Parts headed `<h2 id="<idPrefix><part>">`, of paragraphs whose words `m<seed>n<count>` never
     * repeat; in a part [spanned] picks, each word is in a span.
     */
    private fun numberedParts(
        seed: Int,
        label: String,
        idPrefix: String,
        parts: IntRange,
        paragraphsPerPart: Int,
        spanned: (part: Int) -> Boolean = { false },
    ): String {
        var word = 0
        return parts.joinToString("\n") { part ->
            val paragraphs = (1..paragraphsPerPart).joinToString("\n") {
                "<p>" + (1..WORDS_PER_PARAGRAPH).joinToString(" ") {
                    val text = "m${seed}n${++word}"
                    if (spanned(part)) """<span class="palavra">$text</span>""" else text
                } + "</p>"
            }
            """<h2 id="$idPrefix$part">$label $part</h2>""" + "\n" + paragraphs
        }
    }

    private const val WORDS_PER_PARAGRAPH = 40

    /** Attacks that need a script to run; each one leaves a trace named after it. */
    val HOSTILE_SCRIPTS = listOf("inline-script", "onerror", "svg-script", "book-script", "nested-frame", "reader-script")

    /** Attacks that only need the page to load something it should not. */
    val HOSTILE_REQUESTS = listOf("meta-refresh", "base", "object", "remote-image", "remote-style")

    /**
     * One attack per section, in the order of [HOSTILE_SCRIPTS] and then [HOSTILE_REQUESTS]. A script
     * that runs calls the main page's bridge, renames the main page and asks for `PWNED-<case>`;
     * `reader-script` runs the app's own reader inside the book, so it shows as a second reader.
     */
    fun hostile(): ByteArray {
        val bodies = mapOf(
            "inline-script" to "<script>${sentinel("inline-script")}</script>",
            "onerror" to """<img src="missing.png" onerror="${sentinel("onerror")}"/>""",
            "svg-script" to """<svg xmlns="http://www.w3.org/2000/svg"><script>${sentinel("svg-script")}</script></svg>""",
            "book-script" to """<script src="evil.js"></script>""",
            "nested-frame" to """<iframe srcdoc="&lt;script&gt;${sentinel("nested-frame")}&lt;/script&gt;"></iframe>""",
            "reader-script" to """<script type="module" src="/reader/reader.js"></script>""",
            "meta-refresh" to "",
            "base" to """<img src="PWNED-base.png"/>""",
            "object" to """<object data="PWNED-object"></object>""",
            "remote-image" to """<img src="https://exemplo.invalid/PWNED-remote-image.png"/>""",
            "remote-style" to "",
        )
        val heads = mapOf(
            "meta-refresh" to """<meta http-equiv="refresh" content="0;url=PWNED-meta-refresh"/>""",
            "base" to """<base href="https://exemplo.invalid/"/>""",
            "remote-style" to """<link rel="stylesheet" href="https://exemplo.invalid/PWNED-remote-style.css"/>""",
        )
        val sections = (HOSTILE_SCRIPTS + HOSTILE_REQUESTS).withIndex().map { (index, case) ->
            Section("s${index + 1}.xhtml", "Caso $case", "<p>Texto comum do caso $case.</p>\n" + bodies.getValue(case), heads[case].orEmpty())
        }
        val manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" + "\n" +
            """<item id="evil" href="evil.js" media-type="application/javascript"/>""" + "\n" + sectionItems(sections)
        val modified = """<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>"""
        return zipped(
            sections,
            PACKAGE to packageDocument("3.0", "Livro hostil", modified, manifest, "<spine>", sections),
            "OEBPS/nav.xhtml" to nav(sections.map { TocItem(it.title, it.file) }),
            "OEBPS/evil.js" to sentinel("book-script"),
        )
    }

    // Single quotes only and no `<` or `&`: it sits inside XHTML, in elements and in attributes.
    private fun sentinel(case: String) = listOf(
        "top.kamayoqBridge.postMessage(JSON.stringify({ type: 'failed', code: 'pwned-$case' }))",
        "top.document.title = 'PWNED-$case'",
        "fetch('PWNED-$case')",
    ).joinToString(" ") { "try { $it } catch (e) {}" }

    private class Section(
        val file: String,
        val title: String,
        val body: String,
        val head: String = "",
        val bodyClass: String? = null,
        val includeHeading: Boolean = true,
    )
    private class TocItem(val label: String, val href: String)

    private fun epub3(
        title: String,
        sections: List<Section>,
        toc: List<TocItem>,
        metadata: String = "",
        extraItems: String = "",
        files: List<Pair<String, ByteArray>> = emptyList(),
    ): ByteArray {
        val manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" + "\n" + sectionItems(sections) +
            (if (extraItems.isEmpty()) "" else "\n" + extraItems)
        val modified = """<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>""" + metadata
        return zipped(
            sections,
            PACKAGE to packageDocument("3.0", title, modified, manifest, "<spine>", sections),
            "OEBPS/nav.xhtml" to nav(toc),
            files = files,
        )
    }

    private fun sectionItems(sections: List<Section>) = sections.withIndex().joinToString("\n") { (index, section) ->
        """<item id="item$index" href="${section.file}" media-type="application/xhtml+xml"/>"""
    }

    private fun packageDocument(
        version: String,
        title: String,
        metadata: String,
        manifest: String,
        spine: String,
        sections: List<Section>,
    ): String {
        val references = sections.indices.joinToString("\n") { """<itemref idref="item$it"/>""" }
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="$version" unique-identifier="id">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:identifier id="id">urn:kamayoq:fixture:$title</dc:identifier>
            <dc:title>$title</dc:title>
            <dc:language>pt-BR</dc:language>
            $metadata
            </metadata>
            <manifest>
            $manifest
            </manifest>
            $spine
            $references
            </spine>
            </package>
        """.flat()
    }

    private fun nav(toc: List<TocItem>): String =
        navDocument(toc.joinToString("\n") { """<li><a href="${it.href}">${it.label}</a></li>""" })

    private fun navDocument(items: String): String {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
            <head><title>Sumário</title></head>
            <body><nav epub:type="toc"><ol>
            $items
            </ol></nav></body>
            </html>
        """.flat()
    }

    private fun ncx(sections: List<Section>): String {
        val points = sections.withIndex().joinToString("\n") { (index, section) ->
            """<navPoint id="p$index" playOrder="${index + 1}"><navLabel><text>${section.title}</text></navLabel><content src="${section.file}"/></navPoint>"""
        }
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
            <head/>
            <docTitle><text>Livro antigo</text></docTitle>
            <navMap>
            $points
            </navMap>
            </ncx>
        """.flat()
    }

    private fun section(section: Section) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml">
        <head><title>${section.title}</title>${section.head}</head>
        <body${section.bodyClass?.let { " class=\"$it\"" }.orEmpty()}>${if (section.includeHeading) "<h1>${section.title}</h1>\n" else ""}${section.body}
        </body>
        </html>
    """.flat()

    // Not trimIndent: it measures after multi-line text is inserted, and would leave spaces before
    // `<?xml`, which makes the document malformed.
    private fun String.flat() = trim().lines().joinToString("\n") { it.trimStart() }

    private const val PARAGRAPH_BYTES = 1_000
    // Valid 1x1 black PNG so image reflow tests load without external resources.
    private const val TINY_PNG_BASE64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="

    /** Distinct text per paragraph, so a position can be told from the words on screen. */
    private fun paragraphs(seed: Int, count: Int) = (1..count).joinToString("\n") { number ->
        val sentence = "O faroleiro $seed anotou a maré $number antes de acender a lâmpada do cais. "
        "<p>" + sentence.repeat(PARAGRAPH_BYTES / sentence.length + 1).take(PARAGRAPH_BYTES) + "</p>"
    }

    private fun zipped(sections: List<Section>, vararg documents: Pair<String, String>, files: List<Pair<String, ByteArray>> = emptyList()): ByteArray {
        val container = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
            <rootfiles><rootfile full-path="$PACKAGE" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.flat()
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putStored("mimetype", "application/epub+zip".encodeToByteArray())
            zip.putDeflated("META-INF/container.xml", container)
            for ((name, text) in documents) zip.putDeflated(name, text)
            for (item in sections) zip.putDeflated("OEBPS/${item.file}", section(item))
            for ((name, content) in files) zip.putDeflated(name, content)
        }
        return bytes.toByteArray()
    }

    private fun ZipOutputStream.putDeflated(name: String, text: String) = putDeflated(name, text.encodeToByteArray())

    private fun ZipOutputStream.putDeflated(name: String, content: ByteArray) {
        putNextEntry(ZipEntry(name).apply { time = ENTRY_TIME })
        write(content)
        closeEntry()
    }

    private const val LOCAL_HEADER_SIGNATURE = 0x04034b50
    private const val CENTRAL_HEADER_SIGNATURE = 0x02014b50
    private const val END_OF_CENTRAL_DIR_SIGNATURE = 0x06054b50

    // Leaves the central directory intact so ZipFile and EpubArchive open the book, while reading
    // the chosen entry fails immediately on its local file header signature.
    private fun corruptLocalHeader(archive: ByteArray, entryName: String): ByteArray {
        val bytes = archive.copyOf()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val minEocd = maxOf(0, bytes.size - 22 - 65_535)
        var eocd = -1
        for (offset in bytes.size - 22 downTo minEocd) {
            if (buffer.getInt(offset) == END_OF_CENTRAL_DIR_SIGNATURE) {
                val commentLength = buffer.getShort(offset + 20).toInt() and 0xffff
                if (offset + 22 + commentLength == bytes.size) {
                    eocd = offset
                    break
                }
            }
        }
        check(eocd >= 0) { "ZIP has no end of central directory" }
        val entryCount = buffer.getShort(eocd + 10).toInt() and 0xffff
        var pos = buffer.getInt(eocd + 16)
        repeat(entryCount) {
            check(buffer.getInt(pos) == CENTRAL_HEADER_SIGNATURE) { "Invalid central directory header at $pos" }
            val nameLength = buffer.getShort(pos + 28).toInt() and 0xffff
            val extraLength = buffer.getShort(pos + 30).toInt() and 0xffff
            val commentLength = buffer.getShort(pos + 32).toInt() and 0xffff
            val name = String(bytes, pos + 46, nameLength, Charsets.UTF_8)
            if (name == entryName) {
                val localOffset = buffer.getInt(pos + 42)
                check(buffer.getInt(localOffset) == LOCAL_HEADER_SIGNATURE) {
                    "Invalid local header for $entryName at $localOffset"
                }
                buffer.putInt(localOffset, 0)
                return bytes
            }
            pos += 46 + nameLength + extraLength + commentLength
        }
        error("Entry $entryName not found in central directory")
    }

    // The EPUB format wants the first entry uncompressed, so readers can sniff it at a fixed offset.
    private fun ZipOutputStream.putStored(name: String, content: ByteArray) {
        val entry = ZipEntry(name).apply {
            time = ENTRY_TIME
            method = ZipEntry.STORED
            size = content.size.toLong()
            compressedSize = content.size.toLong()
            crc = CRC32().apply { update(content) }.value
        }
        putNextEntry(entry)
        write(content)
        closeEntry()
    }
}
