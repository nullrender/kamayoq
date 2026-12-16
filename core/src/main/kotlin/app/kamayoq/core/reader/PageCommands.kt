package app.kamayoq.core.reader

import java.util.Locale
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Commands posted to the reader's page: text is built as JSON so it stays data, and numeric targets
 * outside the allowed bounds return null so an unexpected index never closes the app.
 */
object PageCommands {
    /** Go to a place the app kept, by its CFI. */
    fun place(cfi: String): String = buildJsonObject {
        put("type", "place")
        put("cfi", cfi)
    }.toString()

    /** Go to chapter [index] of a split file, within [EpubContents.MAX_ITEMS], or null when out of range. */
    fun chapter(index: Int): String? {
        // Split-file chapters follow EpubContents' ceiling, which is higher than the page's contents list.
        if (index !in 0 until EpubContents.MAX_ITEMS) return null
        return buildJsonObject {
            put("type", "chapter")
            put("index", index)
        }.toString()
    }

    /**
     * Go to [value] (0 to 1) of the book, or of [chapter] in a split file within
     * [EpubContents.MAX_ITEMS]; null when either value is out of range.
     */
    fun fraction(value: Double, chapter: Int? = null): String? {
        if (!value.isFinite() || value !in 0.0..1.0) return null
        if (chapter != null && chapter !in 0 until EpubContents.MAX_ITEMS) return null
        // Collapse -0.0 and format with Locale.ROOT so the wire value always uses a dot and never "-0.0000".
        val normalized = if (value == 0.0) 0.0 else value
        val place = String.format(Locale.ROOT, "%.4f", normalized)
        val inChapter = chapter?.let { ""","chapter":$it""" }.orEmpty()
        return """{"type":"fraction","value":$place$inChapter}"""
    }

    /** Go to item [index] of the page's contents list, within [ReaderContents.MAX_ITEMS], or null when out of range. */
    fun contents(index: Int): String? {
        if (index !in 0 until ReaderContents.MAX_ITEMS) return null
        return buildJsonObject {
            put("type", "contents")
            put("index", index)
        }.toString()
    }
}
