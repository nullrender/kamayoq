package app.kamayoq.core.progress

import java.time.Instant

/**
 * Where the person is in a chapter read in the Strip (progress contract, section 9). [page] counts
 * images from 0; [page] equal to [totalPages] is the end-of-chapter block after the last image.
 */
data class StripPosition(
    val page: Int,
    val totalPages: Int,
    override val at: Instant,
    override val device: String,
) : ReadingPosition {
    init {
        require(totalPages >= 1) { "A chapter in the Strip has at least one image: $totalPages" }
        require(page in 0..totalPages) { "Page $page is outside 0..$totalPages" }
    }

    val isAtEnd: Boolean get() = page == totalPages
}

/** The device of a position that came from the server. */
object KavitaDevice {
    const val NAME = "kavita"
}

/**
 * Where an opening stood when its screen was made again (the phone turned, the process killed): the
 * image or end block on screen, and what it had already counted, so the opening goes on as one.
 */
data class StripContinuation(val page: Int, val endCounted: Boolean, val moved: Boolean)

/** One opening of a chapter in the Strip, from the saved progress to each image shown. */
class StripReading private constructor(
    saved: ChapterProgress,
    val totalPages: Int,
    private val device: String,
    continued: StripContinuation?,
) {

    /**
     * Where the chapter opens (section 9): where it stopped, unless the last reading reached the
     * end, or the file now has another number of images. A screen made again goes on where its
     * opening was, the end block included.
     */
    val startPage: Int = continued?.page?.coerceIn(0, totalPages) ?: saved.position?.strip()
        ?.takeIf { (it.totalPages == totalPages || it.device == KavitaDevice.NAME) && !it.isAtEnd }
        // Kavita may count pages differently (hidden folders, for one): its page still says where.
        ?.page
        ?.coerceAtMost(totalPages - 1)
        ?: 0

    var progress: ChapterProgress = saved
        private set

    // Lives with the opening, not in the saved progress: a new opening may count a new complete read.
    private var endCounted = continued?.endCounted ?: false

    // Opening a chapter and leaving is not a reading (Gustavo's decision of 22/11/2026, P1): nothing
    // is saved until another image, or the end block, is shown. A very tall image read halfway may
    // not save; that limit was accepted with the decision.
    private var moved = continued?.moved ?: false

    // The image or end block on screen, for a screen made again.
    private var shownPage = startPage

    /**
     * Records that [page] is on screen and returns the progress to save. Null is nothing to save: a
     * page outside the chapter, refused, or the image the chapter opened on while it is the only one
     * shown.
     */
    fun show(page: Int, at: Instant): ChapterProgress? {
        if (page < 0 || page > totalPages) return null
        shownPage = page
        if (!moved && page == startPage) return null
        moved = true
        val current = progress.position?.strip()
        val samePlace = current != null && current.page == page && current.totalPages == totalPages
        // The end block stays news until this opening counts it, even if the last opening stopped there.
        if (samePlace && (page != totalPages || endCounted)) return progress

        val position = StripPosition(page, totalPages, at, device)
        progress = if (position.isAtEnd && !endCounted) {
            endCounted = true
            progress.copy(
                readMark = progress.readMark ?: ReadMark(at, ReadMarkSource.READ_TO_END),
                position = position,
                completeReads = progress.completeReads + 1,
            )
        } else {
            progress.copy(position = position)
        }
        return progress
    }

    /** What a screen made again needs to go on with this opening. */
    val continuation: StripContinuation get() = StripContinuation(shownPage, endCounted, moved)

    companion object {
        /**
         * A chapter without images cannot be read in the Strip, so it is refused (null). [continued]
         * is the same opening going on in a screen made again.
         */
        fun open(saved: ChapterProgress, totalPages: Int, device: String, continued: StripContinuation? = null): StripReading? =
            if (totalPages < 1) null else StripReading(saved, totalPages, device, continued)
    }
}
