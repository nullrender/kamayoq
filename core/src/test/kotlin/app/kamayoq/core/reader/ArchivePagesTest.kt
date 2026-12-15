package app.kamayoq.core.reader

import app.kamayoq.core.library.ContentCheck
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ArchivePagesTest {

    /** A small CBZ made here: each entry's content is its own name, so pages are easy to tell apart. */
    private fun cbz(vararg names: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zip.write(name.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    /** Copies the archive to a file, as the app does to its cache, and opens the copy. */
    private fun <T> opened(archive: ByteArray, read: (ArchiveChapter) -> T): T {
        val copy = File.createTempFile("chapter", ".cbz")
        try {
            copy.outputStream().use { ArchivePages.copyHashing(ByteArrayInputStream(archive), it) }
            return ArchivePages.open(copy).use(read)
        } finally {
            copy.delete()
        }
    }

    /** The content of each page, in reading order. */
    private fun pagesOf(archive: ByteArray): List<String> =
        opened(archive) { chapter -> chapter.pages.map { chapter.open(it).use { page -> page.readBytes().decodeToString() } } }

    @Test
    fun `dado um CBZ com as imagens fora de ordem, então as páginas saem em ordem natural`() {
        assertEquals(listOf("1.jpg", "2.jpg", "10.jpg"), pagesOf(cbz("10.jpg", "1.jpg", "2.jpg")))
    }

    @Test
    fun `dado um CBZ com ComicInfo, pasta do macOS, arquivo oculto e texto, então só as imagens viram página`() {
        val archive = cbz("ComicInfo.xml", "__MACOSX/._01.jpg", ".hidden.png", "notes.txt", "01.jpg", "02.webp")

        assertEquals(listOf("01.jpg", "02.webp"), pagesOf(archive))
    }

    @Test
    fun `dado um CBZ com as imagens numa pasta interna, então elas viram página`() {
        assertEquals(
            listOf("Cap 1/01.png", "Cap 1/02.png"),
            pagesOf(cbz("Cap 1/", "Cap 1/02.png", "Cap 1/01.png")),
        )
    }

    @Test
    fun `dado nomes que apontam para fora da pasta, então a chave de cada página é feita pelo app`() {
        val keys = opened(cbz("../../evil.jpg", "/abs.jpg")) { it.pages }

        // ".." starts with a dot, so the entry under it is skipped like a hidden folder.
        assertEquals(listOf("page0"), keys)
        keys.forEach { assertEquals(true, it.none { char -> char == '/' || char == '.' }, "unsafe key: $it") }
    }

    @Test
    fun `dado um CBZ copiado, então a cópia é igual e o resumo é o mesmo do arquivo inteiro`() {
        val archive = cbz("01.jpg", "02.jpg", "ComicInfo.xml")
        val copy = ByteArrayOutputStream()

        val hash = ArchivePages.copyHashing(ByteArrayInputStream(archive), copy)

        assertContentEquals(archive, copy.toByteArray())
        assertEquals(ContentCheck.hashOfFile(ByteArrayInputStream(archive)), hash)
    }

    /**
     * Made once by Python's zipfile writing to a pipe, as Mihon's downloads are found on the phone
     * (test of 25/10/2026): entries stored without compression, each with size 0 in its local
     * header and the real size in a data descriptor after it; Mihon's names ("<page>__<part>.jpg"),
     * out of order, with ComicInfo.xml last. Content of each entry: its name.
     */
    private fun mihonCbz(): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/mihon-stored-descriptor.cbz")).use { it.readBytes() }

    @Test
    fun `dado o arquivo de teste do Mihon, então ele tem o formato que o ZipInputStream não lê`() {
        val header = ByteBuffer.wrap(mihonCbz()).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(0x04034b50, header.getInt(0), "local header signature")
        assertEquals(0x08, header.getShort(6).toInt() and 0x08, "data descriptor flag")
        assertEquals(0, header.getShort(8).toInt(), "stored, no compression")
        assertEquals(0, header.getInt(18), "compressed size in the local header")
    }

    @Test
    fun `dado um CBZ do Mihon, sem compressão e com o tamanho depois de cada imagem, então todas as páginas saem`() {
        assertEquals(
            listOf("001__001.jpg", "001__002.jpg", "002__001.jpg", "010__001.jpg"),
            pagesOf(mihonCbz()),
        )
    }

    @Test
    fun `dado um CBZ sem imagens, então é recusado`() {
        assertFailsWith<IllegalArgumentException> {
            pagesOf(cbz("ComicInfo.xml", "notes.txt"))
        }
    }

    @Test
    fun `dado um arquivo que não é ZIP, então é recusado`() {
        assertFailsWith<IllegalArgumentException> {
            pagesOf("not a zip at all".toByteArray())
        }
    }

    /** A CBZ with two images and [comicInfo] as the content of the entry [name]. */
    private fun withComicInfo(comicInfo: String, name: String = "ComicInfo.xml"): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((entry, content) in listOf("01.jpg" to "01.jpg", name to comicInfo, "02.jpg" to "02.jpg")) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private val tetoInEnglish = """
        <?xml version="1.0" encoding="utf-8"?>
        <ComicInfo xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <Series>Teto x Egen</Series>
          <Genre>Romance, Comédia,  Slice of Life</Genre>
          <Tags>Long Strip,Full Color</Tags>
          <Manga>YesAndRightToLeft</Manga>
        </ComicInfo>
    """.trimIndent()

    @Test
    fun `dado um CBZ com ComicInfo, então os gêneros, as etiquetas e o Manga chegam ao leitor`() {
        val info = opened(withComicInfo(tetoInEnglish)) { it.comicInfo }

        assertEquals(listOf("Romance", "Comédia", "Slice of Life"), info.genre)
        assertEquals(listOf("Long Strip", "Full Color"), info.tags)
        assertEquals(MangaField.YES_AND_RIGHT_TO_LEFT, info.manga)
    }

    @Test
    fun `dado o ComicInfo com o nome em minúsculas numa pasta interna, então ele também vale`() {
        val info = opened(withComicInfo(tetoInEnglish, name = "Capítulo 1/comicinfo.xml")) { it.comicInfo }

        assertEquals(MangaField.YES_AND_RIGHT_TO_LEFT, info.manga)
    }

    @Test
    fun `dado Manga Unknown ou vazio, então o campo não diz nada`() {
        assertEquals(null, ComicInfo.parse("<ComicInfo><Manga>Unknown</Manga></ComicInfo>").manga)
        assertEquals(null, ComicInfo.parse("<ComicInfo><Manga></Manga></ComicInfo>").manga)
        assertEquals(MangaField.YES, ComicInfo.parse("<ComicInfo><Manga>Yes</Manga></ComicInfo>").manga)
        assertEquals(MangaField.NO, ComicInfo.parse("<ComicInfo><Manga>No</Manga></ComicInfo>").manga)
    }

    @Test
    fun `dado um ComicInfo malformado ou de outro documento, então ele não diz nada e as páginas abrem`() {
        assertEquals(ComicInfo.NONE, ComicInfo.parse("<ComicInfo><Genre>Action</ComicInfo>"))
        assertEquals(ComicInfo.NONE, ComicInfo.parse("<package><Genre>Action</Genre></package>"))
        assertEquals(2, opened(withComicInfo("<ComicInfo><Genre>")) { it.pages.size })
    }

    @Test
    fun `dado o ComicInfo só na pasta do macOS, então ele não conta`() {
        assertEquals(ComicInfo.NONE, opened(withComicInfo(tetoInEnglish, name = "__MACOSX/ComicInfo.xml")) { it.comicInfo })
    }

    // Gemini's review of slice 6, finding 3: the file was always read as UTF-8.
    @Test
    fun `dado um ComicInfo em UTF-16 com BOM, então ele é lido`() {
        val text = "<?xml version=\"1.0\" encoding=\"utf-16\"?><ComicInfo><Genre>Japonês</Genre><Manga>No</Manga></ComicInfo>"
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val bom = if (charset == Charsets.UTF_16LE) byteArrayOf(0xFF.toByte(), 0xFE.toByte()) else byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            val info = ComicInfo.parse(bom + text.toByteArray(charset))
            assertEquals(listOf("Japonês"), info.genre, charset.name())
            assertEquals(MangaField.NO, info.manga, charset.name())
        }
    }

    @Test
    fun `dado um ComicInfo que declara ISO-8859-1, então os acentos chegam inteiros`() {
        val text = "<?xml version='1.0' encoding='ISO-8859-1'?><ComicInfo><Genre>Chinês, Inglês</Genre></ComicInfo>"
        assertEquals(listOf("Chinês", "Inglês"), ComicInfo.parse(text.toByteArray(Charsets.ISO_8859_1)).genre)
    }

    @Test
    fun `dado um ComicInfo em UTF-8 com BOM ou sem declaração, então ele é lido como antes`() {
        val text = "<ComicInfo><Genre>Mangá</Genre></ComicInfo>"
        assertEquals(listOf("Mangá"), ComicInfo.parse(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()).genre)
        assertEquals(listOf("Mangá"), ComicInfo.parse(text.toByteArray()).genre)
    }

    @Test
    fun `dado uma codificação que o aparelho não conhece, então o arquivo é lido como UTF-8`() {
        val text = "<?xml version=\"1.0\" encoding=\"x-made-up\"?><ComicInfo><Genre>Mangá</Genre></ComicInfo>"
        assertEquals(listOf("Mangá"), ComicInfo.parse(text.toByteArray()).genre)
    }

    // Gemini's review of slice 6, finding 11: cases the plan promised and no test held.
    @Test
    fun `dado um ComicInfo acima de 1 MB, então ele não diz nada e as páginas abrem`() {
        val padding = "<!-- " + "x".repeat(ComicInfo.MAX_BYTES) + " -->"
        val big = "<ComicInfo><Manga>YesAndRightToLeft</Manga>$padding</ComicInfo>"
        val (info, pages) = opened(withComicInfo(big)) { it.comicInfo to it.pages.size }

        assertEquals(ComicInfo.NONE, info)
        assertEquals(2, pages)
    }

    @Test
    fun `dado dois ComicInfo, então vale o mais perto da raiz`() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in listOf(
                "extras/ComicInfo.xml" to "<ComicInfo><Manga>No</Manga></ComicInfo>",
                "01.jpg" to "01.jpg",
                "ComicInfo.xml" to "<ComicInfo><Manga>YesAndRightToLeft</Manga></ComicInfo>",
            )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }

        assertEquals(MangaField.YES_AND_RIGHT_TO_LEFT, opened(bytes.toByteArray()) { it.comicInfo.manga })
    }
}
