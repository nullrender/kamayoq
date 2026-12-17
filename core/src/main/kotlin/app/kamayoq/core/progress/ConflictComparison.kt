package app.kamayoq.core.progress

import java.time.Instant

/** Which side of a progress conflict an option or informational badge refers to. */
enum class ConflictSide { HERE, REMOTE }

/**
 * One side of a progress conflict, with what decides the informational badges: when the reading
 * happened ([at]), where the chapter sits in the work's reading order ([chapterOrder]), and how
 * far inside that chapter it went ([place]: page or section, with the total meaning the end).
 */
data class ConflictPoint(
    val at: Instant?,
    val chapterOrder: Int = 0,
    val place: Int? = null,
)

/**
 * Informational badges for a progress conflict. Neither badge preselects an option; a tie or
 * missing data leaves the corresponding badge absent (null).
 */
data class ConflictBadges(
    val moreRecent: ConflictSide?,
    val furtherAhead: ConflictSide?,
) {
    companion object {
        val NONE = ConflictBadges(moreRecent = null, furtherAhead = null)
    }
}

/**
 * Compares the local and remote sides of a progress conflict to decide which side is more recent
 * and which is further ahead, as information only.
 */
object ConflictComparison {
    fun compare(here: ConflictPoint, remote: ConflictPoint): ConflictBadges {
        val moreRecent = when {
            here.at == null || remote.at == null -> null
            here.at.isAfter(remote.at) -> ConflictSide.HERE
            remote.at.isAfter(here.at) -> ConflictSide.REMOTE
            else -> null
        }
        val furtherAhead = when {
            here.chapterOrder != remote.chapterOrder ->
                if (here.chapterOrder > remote.chapterOrder) ConflictSide.HERE else ConflictSide.REMOTE
            here.place == null || remote.place == null -> null
            here.place > remote.place -> ConflictSide.HERE
            remote.place > here.place -> ConflictSide.REMOTE
            else -> null
        }
        return ConflictBadges(moreRecent = moreRecent, furtherAhead = furtherAhead)
    }
}
