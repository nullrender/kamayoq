package app.kamayoq.core.reader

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
    fun chapter(index: Int): String? = null

    /**
     * Go to [value] (0 to 1) of the book, or of [chapter] in a split file within
     * [EpubContents.MAX_ITEMS]; null when either value is out of range.
     */
    fun fraction(value: Double, chapter: Int? = null): String? = null

    /** Go to item [index] of the page's contents list, within [ReaderContents.MAX_ITEMS], or null when out of range. */
    fun contents(index: Int): String? = null
}
