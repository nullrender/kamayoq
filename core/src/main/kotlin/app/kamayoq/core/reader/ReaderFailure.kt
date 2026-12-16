package app.kamayoq.core.reader

/**
 * How the text reader answers a failure reported by the page: before the book finishes opening
 * ([restored] is false), every failure replaces the screen; once open, an unreadable section
 * becomes a non-blocking notice so the page already shown stays usable.
 */
sealed interface ReaderFailure {
    data object FixedLayout : ReaderFailure
    data object Fatal : ReaderFailure
    data object SectionNotice : ReaderFailure

    companion object {
        const val FIXED_LAYOUT = "fixed-layout"
        const val SECTION_FAILED = "section-failed"

        fun classify(code: String, restored: Boolean): ReaderFailure = when {
            code == FIXED_LAYOUT -> FixedLayout
            restored && code == SECTION_FAILED -> SectionNotice
            else -> Fatal
        }
    }
}
