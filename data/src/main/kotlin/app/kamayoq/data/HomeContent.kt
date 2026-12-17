package app.kamayoq.data

import app.kamayoq.core.home.AddedWork
import app.kamayoq.core.home.ArrivalWork
import app.kamayoq.core.home.ArrivedChapter
import app.kamayoq.core.home.ChapterReading
import app.kamayoq.core.home.ContinueTargets
import app.kamayoq.core.home.Home
import app.kamayoq.core.home.ReadingWork
import app.kamayoq.core.progress.ReadingPosition
import java.time.Instant

/**
 * A work of Continue reading: the chapter Continue opens ([target], [goesOn] as on the Work screen),
 * the place the reading stopped, when it last moved, and whether two chapters are in conflict.
 */
data class ContinueItem(
    val work: StoredWork,
    val target: StoredChapter,
    val goesOn: Boolean,
    val chapterCount: Int,
    val position: ReadingPosition?,
    val lastReadAt: Instant,
    // No chapter of it was opened: it is in Reading by read marks alone, and [lastReadAt] is the last mark.
    val byMarks: Boolean,
    // Kavita's reading went to another chapter than this device's: where to go on is the person's,
    // asked on the Work screen before the reader opens (progress contract, case 5).
    val crossing: Boolean,
)

/** A chapter of Arrived and when it arrived. */
data class ArrivedRow(val chapter: StoredChapter, val arrivedAt: Instant)

/**
 * A work of Arrived: how many new chapters, the ones shown newest first, when the newest came,
 * and the two chapters disputed in an open cross-chapter conflict (empty when there is none).
 */
data class ArrivedItem(
    val work: StoredWork,
    val count: Int,
    val chapters: List<ArrivedRow>,
    val latest: Instant,
    val disputedChapters: Set<String> = emptySet(),
)

/** A work of Added, with its chapters counted and when it came in. */
data class AddedItem(val work: StoredWork, val chapterCount: Int, val addedAt: Instant)

/** What Home shows (reader-design FEATURES, part 2); a section with nothing in it is left out. */
data class HomeContent(val continueReading: List<ContinueItem>, val arrived: List<ArrivedItem>, val added: List<AddedItem>) {
    val isEmpty: Boolean get() = continueReading.isEmpty() && arrived.isEmpty() && added.isEmpty()
}

/**
 * Home as the store has it now, by the rules of core Home. Only works present in the Library: what
 * left the folder or an unmarked library leaves Home too. Read in one transaction: the folder and
 * Kavita are read at the same time, and a chapter that arrived between two of these readings would
 * be in one and not in the other.
 */
fun LibraryStore.home(): HomeContent = atOneMoment {
    val works = works()
    val byId = works.associateBy { it.id }
    val chapters = works.associate { it.id to chapters(it.id) }
    val progress = chapters.values.flatten().associate { it.id to progress(it.id) }
    val states = works.associate { it.id to readingState(it.id).state }
    val visits = works.associate { it.id to lastVisit(it.id) }
    val lastRead = works.associate { work -> work.id to chapters.getValue(work.id).mapNotNull { progress.getValue(it.id).position?.at }.maxOrNull() }
    val lastMarked = works.associate { work -> work.id to chapters.getValue(work.id).mapNotNull { progress.getValue(it.id).readMark?.at }.maxOrNull() }
    val readings = works.associate { work -> work.id to chapters.getValue(work.id).map { ChapterReading(it.id, progress.getValue(it.id)) } }
    val resumes = works.associate { it.id to resumeChapter(it.id)?.takeIf { chapter -> chapter.present } }
    val conflicts = conflictChapters()
    val disputed = buildMap {
        for (work in works) {
            val resume = resumes[work.id] ?: continue
            val remote = conflicts[work.id]?.firstOrNull { it != resume.id } ?: continue
            put(work.id, setOf(resume.id, remote))
        }
    }
    val continueReading = Home.continueReading(
        works.map { ReadingWork(it.id, states[it.id], lastRead[it.id], lastMarked[it.id], readings.getValue(it.id), resumes[it.id]?.id) },
    ).mapNotNull { id ->
        val list = chapters.getValue(id)
        val resume = resumes[id]
        val target = ContinueTargets.of(readings.getValue(id), resume?.id) ?: return@mapNotNull null
        ContinueItem(
            work = byId.getValue(id),
            target = list.first { it.id == target.chapterId },
            goesOn = target.goesOn,
            chapterCount = list.size,
            position = progress.getValue(target.chapterId).position,
            lastReadAt = checkNotNull(lastRead[id] ?: lastMarked[id]),
            byMarks = lastRead[id] == null,
            crossing = id in disputed,
        )
    }
    val arrivalWorks = works.map { work ->
        val order = chapters.getValue(work.id).map { it.id }
        ArrivalWork(
            work.id, states[work.id], visits[work.id],
            arrivals(work.id).map { (chapterId, at) ->
                ArrivedChapter(chapterId, at, progress[chapterId]?.readMark != null, order = order.indexOf(chapterId))
            },
        )
    }
    val arrived = Home.arrived(arrivalWorks).map { group ->
        val list = chapters.getValue(group.workId)
        ArrivedItem(
            byId.getValue(group.workId), group.count,
            group.shown.map { shown -> ArrivedRow(list.first { it.id == shown.id }, shown.arrivedAt) }, group.latest,
            disputedChapters = disputed[group.workId].orEmpty(),
        )
    }
    val addedAt = works.associate { it.id to addedAt(it.id) }
    val added = Home.added(works.map { AddedWork(it.id, addedAt[it.id], visits[it.id]) }).map { id ->
        AddedItem(byId.getValue(id), chapters.getValue(id).size, checkNotNull(addedAt[id]))
    }
    HomeContent(continueReading, arrived, added)
}
