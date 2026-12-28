package app.kamayoq.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.kamayoq.core.backup.Backup
import app.kamayoq.core.backup.BackupAgreement
import app.kamayoq.core.backup.BackupAlternative
import app.kamayoq.core.backup.BackupAutomaticChange
import app.kamayoq.core.backup.BackupChapter
import app.kamayoq.core.backup.BackupOutbox
import app.kamayoq.core.backup.BackupReadingState
import app.kamayoq.core.backup.BackupServer
import app.kamayoq.core.backup.BackupWork
import app.kamayoq.core.home.Home
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaProgress
import app.kamayoq.core.kavita.KavitaPlace
import app.kamayoq.core.kavita.KavitaRelink
import app.kamayoq.core.kavita.KavitaText
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.ComicsSubtype
import app.kamayoq.core.library.ContentCheck
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.LocalLibrary
import app.kamayoq.core.library.Publication
import app.kamayoq.core.library.PublicationStatus
import app.kamayoq.core.library.ReadingUnit
import app.kamayoq.core.library.SplitFiles
import app.kamayoq.core.library.UnitContent
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.Work
import app.kamayoq.core.library.WorkDetails
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.ReadingPosition
import app.kamayoq.core.progress.ReadMark
import app.kamayoq.core.progress.ReadMarkSource
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.ReadingStates
import app.kamayoq.core.progress.StateMark
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.core.reader.ContentsChapter
import app.kamayoq.core.reader.FooterContent
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.ReaderFlow
import app.kamayoq.core.reader.ReadingFont
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.core.reader.TextNumber
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.data.db.CurrentOfVersion
import app.kamayoq.data.db.KamayoqDatabase
import app.kamayoq.data.db.RemoteOfVersion
import app.kamayoq.data.db.RemoteVersions
import app.kamayoq.data.db.VersionsOfSource
import java.time.Instant
import java.util.Locale
import java.util.UUID

data class StoredWork(
    val id: String,
    val title: String,
    val alternativeTitle: String?,
    val type: WorkType,
    val subtype: ComicsSubtype?,
    /** Where it comes from: 'local' or [LibraryStore.KAVITA]. */
    val origin: String,
)

data class StoredChapter(
    val id: String,
    val workId: String,
    /** Path inside the chosen folder, as the folder convention gives it. */
    val path: String,
    val name: String,
    val kind: UnitKind,
    val number: Double?,
    val format: ChapterFormat,
    /** False when the file is gone from the folder; it is kept with its progress (rule E1). */
    val present: Boolean,
    /**
     * True until the content hash confirms this is the same content the progress belongs to: on
     * the first opening, and after the file changed or came back. See [LibraryStore.confirmContent].
     */
    val needsContentCheck: Boolean,
    /** Where it comes from: 'local' or [LibraryStore.KAVITA]. */
    val origin: String,
    /** Where it starts inside a file split by its table of contents; empty for a whole file. */
    val tocKey: String = "",
    /**
     * True for a Kavita chapter whose kept file may no longer match the server (`needs_check = 1`).
     * Separate from [needsContentCheck] because a freshly downloaded chapter still has no local
     * hash until its first opening, which does not make the downloaded file stale.
     */
    val needsFreshDownload: Boolean = origin == LibraryStore.KAVITA && needsContentCheck,
)

/**
 * Finds what is stored for each path of a reading. The exact path first; else a stored path that
 * differs only in letter case, which is the same folder renamed, unless the reading has that path
 * too: then the two live side by side (decisions of 30/10/2026). Each stored row serves one path.
 */
private class PathMatch<T : Any>(stored: List<T>, incoming: List<String>, pathOf: (T) -> String) {
    private val exact = stored.associateBy(pathOf)
    private val renamed: MutableMap<String, MutableList<T>> =
        stored.filter { pathOf(it) !in incoming }.groupByTo(mutableMapOf()) { fold(pathOf(it)) }

    fun of(path: String): T? = exact[path] ?: renamed[fold(path)]?.removeFirstOrNull()

    private fun fold(path: String) = path.lowercase(Locale.ROOT)
}

/** What sending a chapter's position to Kavita needs, and what was last agreed about it. */
data class SyncItem(
    val chapterId: String,
    val remoteId: Int,
    val volumeId: Int,
    val seriesId: Int,
    val libraryId: Int,
    val pageCount: Int,
    val agreedPage: Int?,
    val serverAt: String?,
    val outboxState: String?,
    val outboxPage: Int?,
    /** Took the place of another edition: whatever the server has belongs to that content. */
    val isEdition: Boolean,
    /** A book: its page is a section, and a marker and a local CFI go with it (step 4, C2). */
    val isText: Boolean = false,
    val agreedMarker: String? = null,
    val agreedCfi: String? = null,
    val outboxMarker: String? = null,
    val outboxCfi: String? = null,
)

/** A position kept aside: the one not chosen in a conflict, or the one before the server's news. */
data class StoredAlternative(
    val reason: String,
    val chapterId: String,
    val chapterName: String,
    val page: Int,
    val total: Int,
    val at: Instant,
    val device: String,
)

/** Where a work reopens and the position there. */
data class StoredResume(val chapterId: String, val position: ReadingPosition?)

internal data class SavedAlternativeRow(
    val chapterId: String,
    val page: Long,
    val total: Long,
    val at: Long,
    val device: String,
)

internal data class SavedAgreementRow(
    val page: Long,
    val bookScrollId: String?,
    val serverAt: String?,
    val ownReread: Long,
    val localCfi: String?,
)

internal data class SavedOutboxRow(
    val page: Long,
    val bookScrollId: String?,
    val localCfi: String?,
    val state: String,
    val queuedAt: Long,
)

/**
 * Snapshot of the rows a conflict choice changed, so Undo puts the conflict back as it was without
 * touching unrelated tables (such as reading_state).
 */
class ConflictChoiceUndo internal constructor(
    internal val versionId: String,
    internal val chapterId: String,
    internal val progressChanged: Boolean,
    internal val hadProgressRow: Boolean,
    internal val progressBefore: ChapterProgress,
    internal val resumeChanged: Boolean,
    internal val resumeBefore: String?,
    internal val conflictAlternativeChanged: Boolean,
    internal val conflictAlternativeBefore: SavedAlternativeRow?,
    internal val previousAlternativeChanged: Boolean,
    internal val previousAlternativeBefore: SavedAlternativeRow?,
    internal val agreementChanged: Boolean,
    internal val agreementBefore: SavedAgreementRow?,
    internal val outboxChanged: Boolean,
    internal val outboxBefore: SavedOutboxRow?,
)

/** The Kavita server of this app (one address only, by design), with the [marked] libraries. */
data class StoredServer(val id: String, val address: String, val marked: List<Int>)

/** What the confirmation of stopping to watch the folder shows: local works and chapters with saved progress. */
data class LocalFolderSummary(
    val works: Int,
    val chaptersWithProgress: Int = 0,
)

/**
 * The question of a split file whose table of contents changed while its chapters had progress
 * (rule E1): [lastRead] is the last chapter read in the previous edition.
 */
data class EditionOffer(val path: String, val lastRead: String?)

/** A change of state the app made by itself, at [at]; [from] is the state before it, null for none. */
data class AutomaticChange(val from: ReadingState?, val at: Instant)

/**
 * What a marking by hand changed, to undo it: each chapter's read mark as it was, the moment of
 * the marking, how many chapters changed (for the notice), each changed chapter's mark as the
 * marking wrote it, and the change of state it made by itself, if it made one.
 */
data class MarkChange(
    val workId: String,
    val marksBefore: Map<String, ReadMark?>,
    val at: Instant,
    val changed: Int,
    val marksAfter: Map<String, ReadMark?> = emptyMap(),
    val automaticChange: AutomaticChange? = null,
)

/**
 * A work's reading state, null for none, and the change the app made by itself, kept until the
 * person decides the state (FEATURES, part 3: the way back cannot depend on the notice).
 */
data class StoredReadingState(val state: ReadingState?, val automatic: AutomaticChange?) {
    companion object {
        val NONE = StoredReadingState(state = null, automatic = null)
    }
}

/** What is stored of a split file: the stamp it had when its contents were read, and its chapters. */
data class StoredSplit(val stamp: String, val chapters: List<ContentsChapter>)

/** What opening a chapter reads at one moment: [current] is the edition to read, in [chapters]. */
data class ChapterOpeningList(val current: String, val chapters: List<StoredChapter>)

/**
 * What the app keeps about the works in the folder the person chose and the reading of each
 * chapter. The driver must have foreign keys on: the tables refer to each other.
 */
class LibraryStore(driver: SqlDriver, private val newId: () -> String = { UUID.randomUUID().toString() }) {

    private val database = KamayoqDatabase(driver)

    /** Runs [block] in one transaction: what it reads is the store at one moment. */
    internal fun <T> atOneMoment(block: () -> T): T = database.transactionWithResult { block() }

    fun syncItems(server: String): List<SyncItem> =
        database.chapterQueries.syncItems(server, ::syncItem).executeAsList()

    /** Null for a chapter whose position does not go to Kavita. */
    fun syncItem(chapterId: String): SyncItem? =
        database.chapterQueries.syncItem(chapterId, ::syncItem).executeAsOneOrNull()

    /**
     * The server has this page too: the chapter leaves the queue. [ownReread] is rule C1. A book
     * also agrees on its [marker], and keeps the [localCfi] here that the agreed content stands for:
     * Kavita gives no CFI back.
     */
    fun agree(
        chapterId: String,
        page: Int,
        serverAt: String?,
        ownReread: Boolean,
        marker: String? = null,
        localCfi: String? = null,
    ) = database.transaction {
        database.progressAgreementQueries.agree(chapterId, page.toLong(), marker, serverAt, if (ownReread) 1L else 0L, localCfi)
        database.progressOutboxQueries.clear(chapterId)
    }

    /** The book is read at [localCfi] now, and its place there is still what was agreed. */
    fun moveAgreedCfi(chapterId: String, localCfi: String) = database.transaction {
        database.progressAgreementQueries.moveLocalCfi(localCfi, chapterId)
        database.progressOutboxQueries.clear(chapterId)
    }

    /** The marker agreed with Kavita, for a book that opens at a place from there. */
    fun agreedMarker(chapterId: String): String? =
        database.progressAgreementQueries.ofChapter(chapterId).executeAsOneOrNull()?.book_scroll_id

    /** Both sides are where they were: whatever was on its way no longer matters. */
    fun clearQueue(chapterId: String) {
        database.progressOutboxQueries.clear(chapterId)
    }

    /** Waiting for the network. What was sent and not confirmed stays as it was: rereading settles it. */
    fun queueProgress(chapterId: String, page: Int, at: Instant, marker: String? = null, localCfi: String? = null) = database.transaction {
        val queued = database.progressOutboxQueries.ofChapter(chapterId).executeAsOneOrNull()
        if (queued?.state != SENT_UNCONFIRMED) {
            database.progressOutboxQueries.queue(chapterId, page.toLong(), marker, localCfi, TO_SEND, at.toEpochMilli())
        }
    }

    /** Written before the request: a process that dies after it must reread, not send again. */
    fun markSending(chapterId: String, page: Int, at: Instant, marker: String? = null, localCfi: String? = null) {
        database.progressOutboxQueries.queue(chapterId, page.toLong(), marker, localCfi, SENT_UNCONFIRMED, at.toEpochMilli())
    }

    /**
     * Kavita's place of a book from there, as the server has it (decision C-2): the book reopens at
     * [place]'s marker, a read one stays read, and nothing unmarks (C1). A book's place is not kept
     * aside: the positions kept aside count images only.
     */
    fun adoptRemoteText(
        chapterId: String,
        place: KavitaPlace,
        pageCount: Int,
        serverAt: String?,
        at: Instant,
        moveResume: Boolean = true,
    ) {
        val remote = KavitaText.fromRemote(place, pageCount, at) ?: return
        database.transaction {
            val before = progress(chapterId)
            val mark = before.readMark ?: ReadMark(at, ReadMarkSource.KAVITA).takeIf { remote.read }
            writeProgress(chapterId, before.copy(readMark = mark, position = remote.position))
            val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
            if (moveResume) database.workResumeQueries.save(versionId, chapterId)
            // Kavita's own marker, even one the reader cannot find: the agreement is what the server has,
            // or the next sync would take it for news.
            agree(chapterId, place.page, serverAt, ownReread = false, place.marker, remote.position.cfi)
        }
    }

    /**
     * The server's position becomes this chapter's, and the one it replaces stays aside for [reason].
     * Only a position reaching the end marks; none unmarks (C1). Complete reads count on this device only.
     */
    fun adoptRemote(
        chapterId: String,
        page: Int,
        pageCount: Int,
        serverAt: String?,
        at: Instant,
        reason: String,
        moveResume: Boolean = true,
    ) {
        database.transaction {
            val before = progress(chapterId)
            val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
            // The first image is where any opening starts: nothing to go back to.
            before.position?.strip()?.takeIf { it.page > 0 }?.let { keepAside(versionId, reason, chapterId, it) }
            val position = KavitaProgress.fromRemote(page, pageCount, at)
            val mark = before.readMark ?: ReadMark(at, ReadMarkSource.KAVITA).takeIf { KavitaProgress.isRead(page, pageCount) }
            writeProgress(chapterId, before.copy(readMark = mark, position = position))
            if (moveResume) database.workResumeQueries.save(versionId, chapterId)
            agree(chapterId, page, serverAt, ownReread = false)
        }
    }

    /** Where the work of [chapterId] reopens now. */
    fun resumeOf(chapterId: String): StoredResume? {
        val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
        return database.workResumeQueries.resumeOfVersion(versionId).executeAsOneOrNull()
            ?.let { StoredResume(it, progress(it).position) }
    }

    /**
     * After a sync adopted [chapterId], the furthest one of its work. With a reading here to protect
     * ([localMoved]) the work keeps reopening where it did, and that chapter is the position offered
     * instead (contract, case 5). Otherwise it reopens there, and [before], taken ahead of the
     * adoptions, stays aside: by now that chapter may hold the server's position too.
     */
    fun settleResume(chapterId: String, localMoved: Boolean, before: StoredResume?) = database.transaction {
        val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
        // Reopening where it already did is no news, unless a reading here elsewhere makes it a choice.
        if (!localMoved && before?.chapterId == chapterId) return@transaction
        if (localMoved) {
            // A book's place is not kept aside: the positions kept aside count images only.
            (progress(chapterId).position as? StripPosition)?.let { keepAside(versionId, CONFLICT, chapterId, it) }
        } else {
            (before?.position as? StripPosition)?.takeIf { it.page > 0 }?.let { keepAside(versionId, PREVIOUS, before.chapterId, it) }
            database.workResumeQueries.save(versionId, chapterId)
        }
    }

    /** The copy read now may not be the newest: the next opening with a server must compare again. */
    fun doubtContent(chapterId: String) {
        database.chapterQueries.doubt(chapterId)
    }

    /**
     * A conflict in a book settled for this device: the server's place becomes the agreement, so the
     * place read here goes next, with the marker it waits with in the queue: the queue stays. Not kept
     * aside: the positions kept aside count images only.
     */
    fun keepLocalText(chapterId: String, place: KavitaPlace, serverAt: String?) {
        database.progressAgreementQueries.agree(chapterId, place.page.toLong(), place.marker, serverAt, 0L, null)
    }

    /** A conflict settled for this device: the server's position stays aside, and sending is free. */
    fun keepLocal(chapterId: String, page: Int, pageCount: Int, serverAt: String?, at: Instant) = database.transaction {
        val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
        keepAside(versionId, CONFLICT, chapterId, KavitaProgress.fromRemote(page, pageCount, at))
        agree(chapterId, page, serverAt, ownReread = false)
    }

    private fun keepAside(versionId: String, reason: String, chapterId: String, position: StripPosition) {
        database.alternativePositionQueries.keep(
            versionId, reason, chapterId, position.page.toLong(), position.totalPages.toLong(),
            position.at.toEpochMilli(), position.device,
        )
    }

    fun alternatives(workId: String): List<StoredAlternative> =
        database.alternativePositionQueries.ofWork(workId).executeAsList().map {
            StoredAlternative(it.reason, it.chapter_id, it.name, it.page.toInt(), it.total.toInt(), Instant.ofEpochMilli(it.at), it.device)
        }

    /**
     * Open cross-chapter conflicts by work id, in one query. A settled conflict keeps the rejected
     * side under [CONFLICT], which is never the chapter's current position in `chapter_progress`.
     */
    fun openConflicts(): Map<String, StoredAlternative> =
        database.alternativePositionQueries.conflicts().executeAsList().associate {
            it.work_id to StoredAlternative(
                it.reason, it.chapter_id, it.name, it.page.toInt(), it.total.toInt(),
                Instant.ofEpochMilli(it.at), it.device,
            )
        }

    /**
     * The position kept aside becomes the chapter's again, and the work reopens there; sending it
     * follows the usual way. Leaves the reading state untouched, as [adoptRemote] does: setting
     * Completed from reading coming from Kavita waits for state sync.
     */
    fun useAlternative(workId: String, alternative: StoredAlternative) = database.transaction {
        val position = StripPosition(alternative.page, alternative.total, alternative.at, alternative.device)
        val current = progress(alternative.chapterId)
        // As adopting would: the end of a position from the server is a read chapter.
        val fromKavita = alternative.device == KavitaProgress.DEVICE && position.isAtEnd
        val mark = current.readMark ?: ReadMark(alternative.at, ReadMarkSource.KAVITA).takeIf { fromKavita }
        writeProgress(alternative.chapterId, current.copy(readMark = mark, position = position))
        val versionId = database.chapterQueries.versionOfChapter(alternative.chapterId).executeAsOne()
        database.workResumeQueries.save(versionId, alternative.chapterId)
        forgetAlternative(alternative)
    }

    fun forgetAlternative(alternative: StoredAlternative) {
        val versionId = database.chapterQueries.versionOfChapter(alternative.chapterId).executeAsOne()
        database.alternativePositionQueries.forget(versionId, alternative.reason)
    }

    /**
     * Settles a same-chapter image conflict for [side], keeping the unchosen position aside under
     * [CONFLICT] and updating agreement and outbox. Leaves the reading state untouched and returns
     * a snapshot so [undoConflictChoice] restores only what changed.
     */
    fun resolveConflict(
        chapterId: String,
        remotePage: Int,
        pageCount: Int,
        serverAt: String?,
        at: Instant,
        side: ConflictSide,
    ): ConflictChoiceUndo = database.transactionWithResult {
        val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
        val hadProgressRow = hasProgress(chapterId)
        val progressBefore = progress(chapterId)
        val resumeBefore = database.workResumeQueries.resumeOfVersion(versionId).executeAsOneOrNull()
        val conflictBefore = database.alternativePositionQueries.ofVersion(versionId).executeAsList()
            .firstOrNull { it.reason == CONFLICT }
            ?.let { SavedAlternativeRow(it.chapter_id, it.page, it.total, it.at, it.device) }
        val agreementBefore = database.progressAgreementQueries.ofChapter(chapterId).executeAsOneOrNull()
            ?.let { SavedAgreementRow(it.page, it.book_scroll_id, it.server_at, it.own_reread, it.local_cfi) }
        val outboxBefore = database.progressOutboxQueries.ofChapter(chapterId).executeAsOneOrNull()
            ?.let { SavedOutboxRow(it.page, it.book_scroll_id, it.local_cfi, it.state, it.queued_at) }
        when (side) {
            ConflictSide.HERE -> {
                keepAside(versionId, CONFLICT, chapterId, KavitaProgress.fromRemote(remotePage, pageCount, at))
                agree(chapterId, remotePage, serverAt, ownReread = false)
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = chapterId,
                    progressChanged = false,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = false,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = true,
                    conflictAlternativeBefore = conflictBefore,
                    previousAlternativeChanged = false,
                    previousAlternativeBefore = null,
                    agreementChanged = true,
                    agreementBefore = agreementBefore,
                    outboxChanged = true,
                    outboxBefore = outboxBefore,
                )
            }
            ConflictSide.REMOTE -> {
                val keptLocal = progressBefore.position?.strip()?.takeIf { it.page > 0 }
                keptLocal?.let { keepAside(versionId, CONFLICT, chapterId, it) }
                val position = KavitaProgress.fromRemote(remotePage, pageCount, at)
                val mark = progressBefore.readMark ?: ReadMark(at, ReadMarkSource.KAVITA).takeIf { KavitaProgress.isRead(remotePage, pageCount) }
                writeProgress(chapterId, progressBefore.copy(readMark = mark, position = position))
                database.workResumeQueries.save(versionId, chapterId)
                agree(chapterId, remotePage, serverAt, ownReread = false)
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = chapterId,
                    progressChanged = true,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = true,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = keptLocal != null,
                    conflictAlternativeBefore = conflictBefore,
                    previousAlternativeChanged = false,
                    previousAlternativeBefore = null,
                    agreementChanged = true,
                    agreementBefore = agreementBefore,
                    outboxChanged = true,
                    outboxBefore = outboxBefore,
                )
            }
        }
    }

    /**
     * Settles a same-chapter book conflict for [side]. A book's other place is not kept aside
     * because alternative_position counts images only. Leaves the reading state untouched and
     * returns a snapshot so [undoConflictChoice] restores only what changed.
     */
    fun resolveTextConflict(
        chapterId: String,
        place: KavitaPlace,
        pageCount: Int,
        serverAt: String?,
        at: Instant,
        side: ConflictSide,
    ): ConflictChoiceUndo = database.transactionWithResult {
        val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
        val hadProgressRow = hasProgress(chapterId)
        val progressBefore = progress(chapterId)
        val resumeBefore = database.workResumeQueries.resumeOfVersion(versionId).executeAsOneOrNull()
        val agreementBefore = database.progressAgreementQueries.ofChapter(chapterId).executeAsOneOrNull()
            ?.let { SavedAgreementRow(it.page, it.book_scroll_id, it.server_at, it.own_reread, it.local_cfi) }
        val outboxBefore = database.progressOutboxQueries.ofChapter(chapterId).executeAsOneOrNull()
            ?.let { SavedOutboxRow(it.page, it.book_scroll_id, it.local_cfi, it.state, it.queued_at) }
        when (side) {
            ConflictSide.HERE -> {
                // Keep the outbox intact so this device's queued marker and CFI go on the next sync.
                database.progressAgreementQueries.agree(chapterId, place.page.toLong(), place.marker, serverAt, 0L, null)
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = chapterId,
                    progressChanged = false,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = false,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = false,
                    conflictAlternativeBefore = null,
                    previousAlternativeChanged = false,
                    previousAlternativeBefore = null,
                    agreementChanged = true,
                    agreementBefore = agreementBefore,
                    outboxChanged = false,
                    outboxBefore = outboxBefore,
                )
            }
            ConflictSide.REMOTE -> {
                val remote = KavitaText.fromRemote(place, pageCount, at)
                if (remote == null) {
                    return@transactionWithResult ConflictChoiceUndo(
                        versionId = versionId,
                        chapterId = chapterId,
                        progressChanged = false,
                        hadProgressRow = hadProgressRow,
                        progressBefore = progressBefore,
                        resumeChanged = false,
                        resumeBefore = resumeBefore,
                        conflictAlternativeChanged = false,
                        conflictAlternativeBefore = null,
                        previousAlternativeChanged = false,
                        previousAlternativeBefore = null,
                        agreementChanged = false,
                        agreementBefore = agreementBefore,
                        outboxChanged = false,
                        outboxBefore = outboxBefore,
                    )
                }
                val mark = progressBefore.readMark ?: ReadMark(at, ReadMarkSource.KAVITA).takeIf { remote.read }
                writeProgress(chapterId, progressBefore.copy(readMark = mark, position = remote.position))
                database.workResumeQueries.save(versionId, chapterId)
                agree(chapterId, place.page, serverAt, ownReread = false, place.marker, remote.position.cfi)
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = chapterId,
                    progressChanged = true,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = true,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = false,
                    conflictAlternativeBefore = null,
                    previousAlternativeChanged = false,
                    previousAlternativeBefore = null,
                    agreementChanged = true,
                    agreementBefore = agreementBefore,
                    outboxChanged = true,
                    outboxBefore = outboxBefore,
                )
            }
        }
    }

    /**
     * Settles a cross-chapter conflict (contract, case 5) on the Work screen, moving the unchosen
     * position to [PREVIOUS] so it stays recoverable while ending the conflict. Leaves the reading
     * state untouched and returns a snapshot so [undoConflictChoice] restores only what changed.
     */
    fun resolveCrossChapterConflict(
        hereChapterId: String,
        conflict: StoredAlternative,
        side: ConflictSide,
    ): ConflictChoiceUndo = database.transactionWithResult {
        val versionId = database.chapterQueries.versionOfChapter(conflict.chapterId).executeAsOne()
        val hadProgressRow = hasProgress(conflict.chapterId)
        val progressBefore = progress(conflict.chapterId)
        val resumeBefore = database.workResumeQueries.resumeOfVersion(versionId).executeAsOneOrNull()
        val alternatives = database.alternativePositionQueries.ofVersion(versionId).executeAsList()
        val conflictBefore = alternatives.firstOrNull { it.reason == CONFLICT }
            ?.let { SavedAlternativeRow(it.chapter_id, it.page, it.total, it.at, it.device) }
        val previousBefore = alternatives.firstOrNull { it.reason == PREVIOUS }
            ?.let { SavedAlternativeRow(it.chapter_id, it.page, it.total, it.at, it.device) }
        when (side) {
            ConflictSide.HERE -> {
                val resumeChanged = resumeBefore != hereChapterId
                if (resumeChanged) database.workResumeQueries.save(versionId, hereChapterId)
                database.alternativePositionQueries.forget(versionId, CONFLICT)
                keepAside(
                    versionId,
                    PREVIOUS,
                    conflict.chapterId,
                    StripPosition(conflict.page, conflict.total, conflict.at, conflict.device),
                )
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = conflict.chapterId,
                    progressChanged = false,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = resumeChanged,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = true,
                    conflictAlternativeBefore = conflictBefore,
                    previousAlternativeChanged = true,
                    previousAlternativeBefore = previousBefore,
                    agreementChanged = false,
                    agreementBefore = null,
                    outboxChanged = false,
                    outboxBefore = null,
                )
            }
            ConflictSide.REMOTE -> {
                val position = StripPosition(conflict.page, conflict.total, conflict.at, conflict.device)
                val fromKavita = conflict.device == KavitaProgress.DEVICE && position.isAtEnd
                val mark = progressBefore.readMark ?: ReadMark(conflict.at, ReadMarkSource.KAVITA).takeIf { fromKavita }
                writeProgress(conflict.chapterId, progressBefore.copy(readMark = mark, position = position))
                database.workResumeQueries.save(versionId, conflict.chapterId)
                database.alternativePositionQueries.forget(versionId, CONFLICT)
                // Moving the unchosen local position to PREVIOUS settles the conflict while keeping it available.
                val localPosition = (progress(hereChapterId).position as? StripPosition)?.takeIf { it.page > 0 }
                if (localPosition != null) {
                    keepAside(versionId, PREVIOUS, hereChapterId, localPosition)
                }
                ConflictChoiceUndo(
                    versionId = versionId,
                    chapterId = conflict.chapterId,
                    progressChanged = true,
                    hadProgressRow = hadProgressRow,
                    progressBefore = progressBefore,
                    resumeChanged = true,
                    resumeBefore = resumeBefore,
                    conflictAlternativeChanged = true,
                    conflictAlternativeBefore = conflictBefore,
                    previousAlternativeChanged = localPosition != null,
                    previousAlternativeBefore = previousBefore,
                    agreementChanged = false,
                    agreementBefore = null,
                    outboxChanged = false,
                    outboxBefore = null,
                )
            }
        }
    }

    /** Restores only the rows changed by a conflict choice, leaving all other tables untouched. */
    fun undoConflictChoice(undo: ConflictChoiceUndo) = database.transaction {
        if (undo.progressChanged) {
            if (undo.hadProgressRow) {
                writeProgress(undo.chapterId, undo.progressBefore)
            } else {
                database.chapterProgressQueries.forget(undo.chapterId)
            }
        }
        if (undo.resumeChanged) {
            val resume = undo.resumeBefore
            if (resume != null) {
                database.workResumeQueries.save(undo.versionId, resume)
            } else {
                database.workResumeQueries.clear(undo.versionId)
            }
        }
        if (undo.conflictAlternativeChanged) {
            restoreAlternative(undo.versionId, CONFLICT, undo.conflictAlternativeBefore)
        }
        if (undo.previousAlternativeChanged) {
            restoreAlternative(undo.versionId, PREVIOUS, undo.previousAlternativeBefore)
        }
        if (undo.agreementChanged) {
            val agreement = undo.agreementBefore
            if (agreement != null) {
                database.progressAgreementQueries.agree(
                    undo.chapterId, agreement.page, agreement.bookScrollId, agreement.serverAt,
                    agreement.ownReread, agreement.localCfi,
                )
            } else {
                database.progressAgreementQueries.forget(undo.chapterId)
            }
        }
        if (undo.outboxChanged) {
            val outbox = undo.outboxBefore
            if (outbox != null) {
                database.progressOutboxQueries.queue(
                    undo.chapterId, outbox.page, outbox.bookScrollId, outbox.localCfi,
                    outbox.state, outbox.queuedAt,
                )
            } else {
                database.progressOutboxQueries.clear(undo.chapterId)
            }
        }
    }

    private fun restoreAlternative(versionId: String, reason: String, row: SavedAlternativeRow?) {
        if (row != null) {
            database.alternativePositionQueries.keep(
                versionId, reason, row.chapterId, row.page, row.total, row.at, row.device,
            )
        } else {
            database.alternativePositionQueries.forget(versionId, reason)
        }
    }

    /**
     * Brings the stored works in line with a fresh read of [source], with the [stamps] of its
     * files. A work or chapter at the same path keeps its identifier and its progress; one that is
     * gone stays stored, out of the lists (rule E1: never delete in doubt), and comes back with its
     * progress if the path returns. A chapter whose file changed or came back is only kept as the
     * same once [confirmContent] sees the same content. [stillChosen] is asked inside the
     * transaction: a reading of a folder that stopped being the chosen one writes nothing, so a
     * folder forgotten meanwhile does not come back. What comes after the folder's first reading
     * arrives at [at]: a new work is added, a new chapter of a work already here arrives (Home).
     */
    fun importLocal(
        source: String,
        library: LocalLibrary,
        stamps: Map<String, FileStamp>,
        stillChosen: () -> Boolean = { true },
        at: Instant = Instant.now(),
    ) {
        database.transaction {
            if (!stillChosen()) return@transaction
            // A restored library waits for the first folder read (docs/decisions/backup-restore-2026-11-18.md,
            // choice 5). Works detached from this exact folder address return to it as a whole.
            database.workVersionQueries.adoptWaiting(source, RESTORED)
            database.workVersionQueries.adoptWaiting(source, detachedSource(source))
            // The first reading of a folder is its zero mark: what it brings is the Library as it was.
            val arrival = at.takeIf { database.arrivalBaseQueries.isKnown(LOCAL, source, 0L).executeAsOne() }
            database.arrivalBaseQueries.know(LOCAL, source, 0L)
            val storedInSource = database.workVersionQueries.versionsOfSource(LOCAL, source).executeAsList()
            val findVersion = PathMatch(
                storedInSource,
                library.works.map { it.path },
            ) { it.path }
            val matchedInSource = library.works.map { findVersion.of(it.path) }
            // Only works this folder actually lists and does not already hold can adopt a detached
            // version from another folder address, and only when that path has a single detached candidate.
            val existingPaths = storedInSource.map { it.path }.toSet()
            val detachedByPath = database.workVersionQueries.detachedLocalVersions().executeAsList()
                .groupBy { it.path }
            val adoptedDetached = library.works.withIndex()
                .filter { (index, _) -> matchedInSource[index] == null }
                .groupBy { it.value.path }
                .mapNotNull { (path, entries) ->
                    val onlyEntry = entries.singleOrNull()
                    val onlyCandidate = detachedByPath[path]?.singleOrNull()
                    if (onlyEntry != null && onlyCandidate != null && path !in existingPaths) {
                        onlyEntry.index to VersionsOfSource(
                            onlyCandidate.id,
                            onlyCandidate.work_id,
                            onlyCandidate.present,
                            onlyCandidate.path,
                        )
                    } else {
                        null
                    }
                }
                .toMap()
            val versionIds = library.works.mapIndexed { index, work ->
                val adopted = adoptedDetached[index]
                if (adopted != null) database.workVersionQueries.adoptSource(source, adopted.id)
                val version = matchedInSource[index] ?: adopted
                val (versionId, workCameBack) = storeWork(source, work, index.toLong(), version, arrival)
                // A new work is added; its chapters come with it, not into a work the person had.
                val chapterArrival = arrival.takeIf { version != null }
                // A work renamed in letter case moves all its chapters: they are compared by their
                // place inside it, or a new file could take an old one's identity. A chapter gone
                // meanwhile keeps the older letter case, of the same length. Inside a split file the
                // place is the path and the chapter's key.
                val pathNow = { stored: CurrentOfVersion -> work.path + stored.path.drop(work.path.length) }
                val current = database.chapterQueries.currentOfVersion(versionId).executeAsList()
                // The chapters of a split file are compared as a whole, not one by one (rule E1).
                val splitUnits = work.units.withIndex().filter { it.value.content == UnitContent.SplitEpub }.groupBy { it.value.path }
                val incomingPaths = work.units.map { it.path }.toSet()
                val storedByPath = current.groupBy(pathNow)
                // A file renamed only in letter case is the same file, as for any chapter; each
                // stored file serves one path.
                val renamedFiles = storedByPath.filterKeys { it !in incomingPaths }.entries
                    .groupByTo(mutableMapOf<String, MutableList<List<CurrentOfVersion>>>(), { it.key.lowercase(Locale.ROOT) }, { it.value })
                val storedOfSplit = splitUnits.keys.associateWith { path ->
                    storedByPath[path] ?: renamedFiles[path.lowercase(Locale.ROOT)]?.removeFirstOrNull() ?: emptyList()
                }
                val inSplitFiles = storedOfSplit.values.flatten().map { it.id }.toSet()
                val findChapter = PathMatch(
                    current.filter { it.id !in inSplitFiles },
                    work.units.filter { it.content != UnitContent.SplitEpub }.map { place(it.path, it.tocKey) },
                ) { place(pathNow(it), it.toc_href) }
                val chapterIds = work.units.mapIndexed { unitIndex, unit ->
                    if (unit.content == UnitContent.SplitEpub) return@mapIndexed null
                    val stamp = ContentCheck.stampOf(unit, stamps)
                    storeChapter(versionId, unit, unitIndex.toLong(), stamp, workCameBack, findChapter.of(place(unit.path, unit.tocKey)), chapterArrival)
                }.filterNotNull() + splitUnits.flatMap { (path, units) ->
                    val stamp = ContentCheck.stampOf(units.first().value, stamps)
                    storeSplitFile(versionId, units.map { it.index.toLong() to it.value }, stamp, workCameBack, storedOfSplit.getValue(path), chapterArrival)
                }
                database.chapterQueries.markAbsentExcept(versionId, chapterIds)
                versionId
            }
            database.workVersionQueries.markAbsentExcept(LOCAL, source, versionIds)
        }
    }

    /**
     * Brings the chapters of one split file in line with its [units], each with its place in the
     * work's order. Rule E1 for the whole file: the same titles in the same order keep every
     * chapter, with its reading, and only move the keys; any other contents is another edition, whose
     * chapters start with no reading, while the previous ones stay stored out of the lists. Then the
     * Work screen asks before any read mark passes, if there is one to pass. Returns the current
     * chapters, in order. A chapter new in the file arrives at [arrivedAt]; in another edition only
     * one whose title the previous edition did not have is new: the others are the same chapters,
     * and one of them that had arrived and is not read keeps its arrival.
     */
    private fun storeSplitFile(
        versionId: String,
        units: List<Pair<Long, ReadingUnit>>,
        stamp: String,
        workCameBack: Boolean,
        stored: List<CurrentOfVersion>,
        arrivedAt: Instant?,
    ): List<String> {
        val path = units.first().second.path
        // A question still open goes with the file when its path changes.
        if (stored.isNotEmpty() && stored.first().path != path) database.editionOfferQueries.movePath(path, versionId, stored.first().path)
        // A file kept whole is one chapter named after the file: renamed, it is still that chapter,
        // as any chapter whose path changes only in letter case.
        val stillWhole = stored.size == 1 && units.size == 1 && stored[0].toc_href.isEmpty() && units[0].second.tocKey.isEmpty()
        if (stored.isEmpty() || stillWhole || stored.map { it.name } == units.map { it.second.name }) {
            val moving = stored.zip(units).filter { (row, unit) -> row.toc_href != unit.second.tocKey }
            // In two steps, so a key on its way never meets the same key still on another chapter.
            for ((row, _) in moving) database.chapterQueries.moveKey("\u0000${row.id}", row.id)
            for ((row, unit) in moving) database.chapterQueries.moveKey(unit.second.tocKey, row.id)
            return units.mapIndexed { index, (sortIndex, unit) ->
                storeChapter(versionId, unit, sortIndex, stamp, workCameBack, stored.getOrNull(index), arrivedAt)
            }
        }
        val ids = units.map { newId() }
        // The question is kept only when a read mark could pass: Apply marks the chapters of the same title.
        val newNames = units.map { it.second.name }.toSet()
        val hadReadMark = stored.any { it.name in newNames && progress(it.id).readMark != null }
        val openQuestion = database.editionOfferQueries.isOpen(versionId, path).executeAsOne()
        for ((index, row) in stored.withIndex()) {
            // The chapter at the same destination takes its place; without one, the one at the same position.
            val sameKey = units.indexOfFirst { it.second.tocKey == row.toc_href }
            val heir = ids[if (sameKey >= 0) sameKey else minOf(index, ids.lastIndex)]
            // The edition an open question is about must stay one step from the current one, or
            // the question would lose sight of what was read.
            if (openQuestion) database.chapterQueries.repoint(heir, row.id)
            database.chapterQueries.replace(heir, row.id)
        }
        for ((id, entry) in ids.zip(units)) {
            val (sortIndex, unit) = entry
            database.chapterQueries.insert(
                id, versionId, unit.path, unit.name, unit.kind.name, unit.number, formatOf(unit.content).name, sortIndex, stamp, unit.tocKey,
            )
        }
        if (hadReadMark) database.editionOfferQueries.offer(versionId, path)
        for ((id, entry) in ids.zip(units)) {
            val before = stored.firstOrNull { it.name == entry.second.name }
            when {
                before == null -> if (arrivedAt != null) database.chapterQueries.markArrived(arrivedAt.toEpochMilli(), id)
                // Arrived and not read yet: the new edition is still that new chapter. A read one
                // stays out of Arrived; its mark passes, or not, by the edition's question.
                progress(before.id).readMark == null -> database.chapterQueries.keepArrival(before.id, id)
            }
        }
        return ids
    }

    /** The split files of [source] as stored, by path, for a reading of the folder to reuse. */
    fun splitFiles(source: String): Map<String, StoredSplit> =
        database.chapterQueries.splitOfSource(
            source = source,
            detachedOfSource = detachedSource(source),
            restored = RESTORED,
        ).executeAsList().groupBy { it.path }.mapValues { (_, rows) ->
            // A file kept whole has one chapter with no key: it carries no division.
            StoredSplit(rows.first().stamp, rows.filter { it.toc_href.isNotEmpty() }.map { ContentsChapter(it.name, it.toc_href, volume = null) })
        }

    /** The current chapters of the file [chapterId] is in, in the order of its contents. */
    fun fileChapters(chapterId: String): List<StoredChapter> = database.transactionWithResult {
        val place = database.chapterQueries.placeOfChapter(currentEdition(chapterId)).executeAsOneOrNull()
            ?: return@transactionWithResult emptyList()
        chapters(place.work_id).filter { it.path == place.path }
    }

    /**
     * Brings the chapters of the file [chapterId] is in in line with [chapters], read from the file
     * as it opens, by the same rule as the import. Returns the chapter that stands for [chapterId].
     */
    fun resplit(chapterId: String, chapters: List<ContentsChapter>): String = database.transactionWithResult {
        val asked = currentEdition(chapterId)
        val place = database.chapterQueries.placeOfChapter(asked).executeAsOne()
        val stored = database.chapterQueries.currentOfVersion(place.version_id).executeAsList().filter { it.path == place.path }
        val stem = place.path.substringAfterLast('/').substringBeforeLast('.')
        val whole = ReadingUnit(place.path, stem, UnitKind.CHAPTER, null, UnitContent.SplitEpub)
        val units = SplitFiles.expand(LocalLibrary(listOf(Work(place.path, stem, null, WorkType.NOVELS, null, listOf(whole))), emptyList())) { chapters }
            .works.single().units
        // In the place the file has in the work: what comes after it moves by the difference.
        val first = stored.first().sort_index
        database.chapterQueries.shiftAfter((units.size - stored.size).toLong(), place.version_id, stored.last().sort_index)
        // Opening the file is reading it, not news: what it divides into arrives with no time.
        storeSplitFile(place.version_id, units.mapIndexed { index, unit -> first + index to unit }, stored.first().stamp, workCameBack = false, stored, arrivedAt = null)
        currentEdition(asked)
    }

    /** The questions a work's changed files ask (rule E1). */
    fun editionOffers(workId: String): List<EditionOffer> = database.transactionWithResult {
        database.editionOfferQueries.ofWork(workId).executeAsList().map { offer ->
            val lastRead = database.chapterQueries.previousOfFile(offer.version_id, offer.path).executeAsList()
                .lastOrNull { progress(it.id).readMark != null }
            EditionOffer(offer.path, lastRead?.name)
        }
    }

    /** Marks read, in the new edition of the file at [path], the chapters read in the previous one, by title. */
    fun applyPreviousEdition(workId: String, path: String) = database.transaction {
        for (offer in database.editionOfferQueries.ofWork(workId).executeAsList().filter { it.path == path }) {
            val current = database.chapterQueries.currentOfVersion(offer.version_id).executeAsList().filter { it.path == path }.toMutableList()
            for (previous in database.chapterQueries.previousOfFile(offer.version_id, path).executeAsList()) {
                val readMark = progress(previous.id).readMark ?: continue
                // Each chapter of the new edition takes one mark, so two chapters of the same title keep their order.
                val target = current.firstOrNull { it.name == previous.name } ?: continue
                current.remove(target)
                val before = progress(target.id)
                // The place does not pass: it points into the other edition's text.
                if (before.readMark == null) writeProgress(target.id, before.copy(readMark = readMark))
            }
            database.editionOfferQueries.settle(offer.version_id, path)
        }
    }

    /** Ends the question without applying anything; the previous edition stays stored. */
    fun dismissEdition(workId: String, path: String) = database.transaction {
        for (offer in database.editionOfferQueries.ofWork(workId).executeAsList().filter { it.path == path }) {
            database.editionOfferQueries.settle(offer.version_id, path)
        }
    }

    /**
     * Brings the stored works of [server] in line with [works], everything its marked libraries hold
     * now. Whatever is gone stays stored, out of the lists (rule E1). What comes back with another id
     * takes the place of what vanished, by rule 8b, so the reading stays with the app's own identifier;
     * the server has no record of it, so the agreement starts over. A reading made for other libraries
     * than [markedAtStart] writes nothing: the slow network must not bring back what was unmarked.
     * What comes after a library's first import arrives at [at], as in [importLocal].
     */
    fun importKavita(server: String, works: List<ImportedWork>, markedAtStart: List<Int>? = null, at: Instant = Instant.now()) {
        database.transaction {
            if (markedAtStart != null && kavitaServer()?.marked != markedAtStart) return@transaction
            val stored = database.workVersionQueries.remoteVersions(KAVITA, server).executeAsList()
            val byPath = stored.associateBy { it.path }
            val byId = stored.associateBy { it.id }
            val incoming = works.map { it.path }.toSet()
            // Each library's first import is its zero mark, also when another one was read before.
            val libraries = works.map { it.libraryId }.toSet() + kavitaServer()?.marked.orEmpty()
            val fresh = libraries.filterNot { database.arrivalBaseQueries.isKnown(KAVITA, server, it.toLong()).executeAsOne() }.toSet()
            libraries.forEach { database.arrivalBaseQueries.know(KAVITA, server, it.toLong()) }
            val returned = KavitaRelink.works(
                stored.filter { it.path !in incoming }.map { KavitaRelink.GoneWork(it.id, it.remote_library_id?.toInt(), it.title) },
                works.filter { it.path !in byPath }.map { KavitaRelink.ArrivedWork(it.path, it.libraryId, it.title) },
            )
            val serverAccount = database.kavitaServerQueries.all().executeAsList()
                .firstOrNull { it.id == server }?.account_id?.toInt()
            // Kept versions from the same account adopt back by series, matching byPath while
            // connected, so a title change or a move between libraries does not duplicate the work;
            // if more than one kept version shares a series, none is adopted.
            val orphansBySeries = database.workVersionQueries.disconnectedKavita().executeAsList()
                .filter { orphan ->
                    val orphanAccount = disconnectedAccountId(orphan.source)
                    serverAccount == null || orphanAccount == null || serverAccount == orphanAccount
                }
                .map { RemoteVersions(it.id, it.work_id, it.present, it.path, it.remote_library_id, it.title) }
                .groupBy { it.path }
            val incomingBySeries = works.filter { it.path !in byPath && it.path !in returned }
                .groupBy { it.path }
            val adopted = incomingBySeries.mapNotNull { (series, sameIncoming) ->
                val onlyIncoming = sameIncoming.singleOrNull()
                val onlyOrphan = orphansBySeries[series]?.singleOrNull()
                if (onlyIncoming != null && onlyOrphan != null) series to onlyOrphan else null
            }.toMap()
            val versionIds = works.mapIndexed { index, work ->
                val adoptedOrphan = adopted[work.path]
                if (adoptedOrphan != null) database.workVersionQueries.adoptSource(server, adoptedOrphan.id)
                val existing = byPath[work.path] ?: returned[work.path]?.let(byId::getValue) ?: adoptedOrphan
                val arrival = at.takeIf { work.libraryId !in fresh }
                val (versionId, cameBack) = storeRemoteWork(server, work, index.toLong(), existing, arrival)
                storeRemoteChapters(versionId, work, cameBack, arrival.takeIf { existing != null })
                storeDetails(versionId, work.details)
                versionId
            }
            database.workVersionQueries.markAbsentExcept(KAVITA, server, versionIds)
        }
    }

    /**
     * The chapters of [workId] that arrived after the zero mark of its source, with the moment each
     * arrived (FEATURES, part 2): only current ones in the list.
     */
    fun arrivals(workId: String): Map<String, Instant> =
        database.chapterQueries.arrivalsOfWork(workId).executeAsList().associate { it.id to Instant.ofEpochMilli(checkNotNull(it.arrived_at)) }

    /**
     * The person opens [workId]'s page at [at]. Returns the chapters new until now, with the moment
     * each arrived, for the page to say so; from here on they are ordinary unread chapters and leave
     * Arrived (FEATURES, part 2).
     */
    fun visitWork(workId: String, at: Instant): Map<String, Instant> = database.transactionWithResult {
        val news = newChapters(workId)
        database.workQueries.visit(at.toEpochMilli(), workId)
        news
    }

    /** The chapters of [workId] new now, with the moment each arrived, without counting a visit. */
    fun newChapters(workId: String): Map<String, Instant> = database.transactionWithResult {
        val visited = lastVisit(workId)
        arrivals(workId).filter { (chapterId, arrivedAt) -> Home.isNew(arrivedAt, visited, progress(chapterId).readMark != null) }
    }

    /** The last time the person opened [workId]'s page; null for never. */
    fun lastVisit(workId: String): Instant? =
        database.workQueries.visitedAt(workId).executeAsOneOrNull()?.visited_at?.let(Instant::ofEpochMilli)

    /** When [workId] came into the Library after the zero mark of its source; null for one from before. */
    fun addedAt(workId: String): Instant? =
        database.workQueries.addedAt(workId).executeAsOneOrNull()?.added_at?.let(Instant::ofEpochMilli)

    /** What the source says about [workId]; nothing when it said nothing yet. */
    fun details(workId: String): WorkDetails =
        database.workDetailsQueries.ofWork(workId).executeAsOneOrNull()?.let { row ->
            WorkDetails(
                authors = lines(row.authors),
                summary = row.summary,
                tags = lines(row.tags),
                publication = Publication(row.publication?.let(PublicationStatus::valueOf), row.missing?.toInt()),
            )
        } ?: WorkDetails.NONE

    /** The text reader's settings as [workId] opens: the general ones and the work's own (TextLook.sq). */
    fun textSettings(workId: String): TextSettings = database.transactionWithResult {
        val general = generalLook()
        val own = database.textLookQueries.ofWork(workId).executeAsOneOrNull()?.let { row ->
            lookChoices(row.font, row.size, row.line_height, row.paragraph_spacing, row.margin, row.indent, row.justify, row.theme, row.footer)
        }?.takeIf { it.properties.isNotEmpty() }
        TextSettings(general, own)
    }

    /** Keeps [settings]: the general ones for every text work, and the own ones of [workId]. */
    fun saveTextSettings(workId: String, settings: TextSettings) = database.transaction {
        writeGeneralLook(settings.general)
        writeOwnLook(workId, settings.own ?: TextLookChoices.NONE)
    }

    /** The general text reader settings shared by every text work without settings of its own. */
    fun generalTextLook(): TextLookChoices = generalLook()

    /** Saves [look] as the general text reader settings, leaving each work's own settings untouched. */
    fun saveGeneralTextLook(look: TextLookChoices) = database.transaction {
        writeGeneralLook(look)
    }

    private fun generalLook(): TextLookChoices = database.textLookQueries.general().executeAsOneOrNull()?.let { row ->
        lookChoices(row.font, row.size, row.line_height, row.paragraph_spacing, row.margin, row.indent, row.justify, row.theme, row.footer)
    } ?: TextLookChoices.NONE

    private fun writeGeneralLook(look: TextLookChoices) = with(look) {
        database.textLookQueries.ensureGeneral()
        database.textLookQueries.saveGeneral(
            font?.wire, size?.toLong(), lineHeight?.toLong(), paragraphSpacing?.toLong(), margin?.toLong(),
            indent?.let(::flag), justify?.let(::flag), theme?.wire, footer?.wire,
        )
    }

    private fun writeOwnLook(workId: String, look: TextLookChoices) = with(look) {
        database.textLookQueries.ensureWork(workId)
        database.textLookQueries.saveWork(
            font?.wire, size?.toLong(), lineHeight?.toLong(), paragraphSpacing?.toLong(), margin?.toLong(),
            indent?.let(::flag), justify?.let(::flag), theme?.wire, footer?.wire, workId,
        )
    }

    /** The mode the person chose for [workId]; null keeps its type's default. */
    fun textMode(workId: String): ReaderFlow? =
        database.textLookQueries.ofWork(workId).executeAsOneOrNull()?.mode?.let { wire -> ReaderFlow.entries.find { it.wire == wire } }

    fun saveTextMode(workId: String, flow: ReaderFlow) = database.transaction {
        database.textLookQueries.ensureWork(workId)
        database.textLookQueries.saveMode(flow.wire, workId)
    }

    /** Whether the hint on the first opening in Pages was already dismissed. */
    fun pagesHintSeen(): Boolean = database.textLookQueries.general().executeAsOneOrNull()?.pages_hint_seen == 1L

    fun markPagesHintSeen() = database.transaction {
        database.textLookQueries.ensureGeneral()
        database.textLookQueries.markPagesHintSeen()
    }

    /**
     * The image reader's mode for [workId]: the general choice, the work's own (ImageLook.sq), and
     * [detected], what the chapter being opened says (ImageModeDetection), worked out at each opening.
     */
    fun imageMode(workId: String, detected: ImageMode): ImageModeSettings = database.transactionWithResult {
        val general = generalImageMode()
        val own = database.imageLookQueries.ofWork(workId).executeAsOneOrNull()?.mode?.let(::imageChoice)
        ImageModeSettings(general, own, detected)
    }

    /** Keeps [settings]: the general choice for every image work, and the own one of [workId]. */
    fun saveImageMode(workId: String, settings: ImageModeSettings) = database.transaction {
        writeGeneralImageMode(settings.general)
        database.imageLookQueries.ensureWork(workId)
        database.imageLookQueries.saveWork(settings.own?.wire, workId)
    }

    /** The general image reader mode shared by every image work without a mode of its own. */
    fun generalImageMode(): ImageModeChoice =
        // A name this version does not know reads as not chosen: the work opens instead of failing.
        database.imageLookQueries.general().executeAsOneOrNull()?.mode?.let(::imageChoice) ?: ImageModeChoice.AUTOMATIC

    /** Saves [mode] as the general image reader mode, leaving each work's own mode untouched. */
    fun saveGeneralImageMode(mode: ImageModeChoice) = database.transaction {
        writeGeneralImageMode(mode)
    }

    private fun writeGeneralImageMode(mode: ImageModeChoice) {
        database.imageLookQueries.ensureGeneral()
        database.imageLookQueries.saveGeneral(mode.takeIf { it != ImageModeChoice.AUTOMATIC }?.wire)
    }

    private fun imageChoice(wire: String): ImageModeChoice? = ImageModeChoice.entries.find { it.wire == wire }

    /** Whether the hint on the first opening in Pages right to left was already dismissed. */
    fun rightToLeftHintSeen(): Boolean = database.imageLookQueries.general().executeAsOneOrNull()?.right_to_left_hint_seen == 1L

    fun markRightToLeftHintSeen() = database.transaction {
        database.imageLookQueries.ensureGeneral()
        database.imageLookQueries.markRightToLeftHintSeen()
    }

    private fun flag(on: Boolean): Long = if (on) 1L else 0L

    // A name this version does not know, or a number out of its limits, reads as not set: the
    // default comes back instead of a failure to open the book.
    private fun lookChoices(
        font: String?, size: Long?, lineHeight: Long?, paragraphSpacing: Long?, margin: Long?,
        indent: Long?, justify: Long?, theme: String?, footer: String?,
    ) = TextLookChoices(
        font = ReadingFont.entries.find { it.wire == font },
        size = size?.inLimits(TextNumber.SIZE),
        lineHeight = lineHeight?.inLimits(TextNumber.LINE_HEIGHT),
        paragraphSpacing = paragraphSpacing?.inLimits(TextNumber.PARAGRAPH_SPACING),
        margin = margin?.inLimits(TextNumber.MARGIN),
        indent = indent?.let { it == 1L },
        justify = justify?.let { it == 1L },
        theme = PageTheme.entries.find { it.wire == theme },
        footer = FooterContent.entries.find { it.wire == footer },
    )

    private fun Long.inLimits(number: TextNumber): Int? = takeIf { it in number.min.toLong()..number.max.toLong() }?.toInt()

    /** The stamp of the cover kept for [workId], null with none (WorkDetails.sq). */
    fun coverStamp(workId: String): String? =
        database.workDetailsQueries.ofWork(workId).executeAsOneOrNull()?.cover_stamp

    /** Records that the cover kept for [workId] is now the one of [stamp]; null when none is kept. */
    fun saveCover(workId: String, stamp: String?) = database.transaction {
        database.workDetailsQueries.ensure(workId)
        database.workDetailsQueries.saveCover(stamp, workId)
    }

    /** The work of each Kavita series of [server], by the series id. */
    fun kavitaWorks(server: String): Map<String, String> =
        database.workVersionQueries.remoteVersions(KAVITA, server).executeAsList().associate { it.path to it.work_id }

    private fun lines(text: String): List<String> = text.lines().filter(String::isNotEmpty)

    fun kavitaServer(): StoredServer? = database.transactionWithResult {
        database.kavitaServerQueries.all().executeAsList().firstOrNull()?.let { server ->
            StoredServer(
                server.id,
                server.address,
                database.kavitaLibraryQueries.ofServer(server.id).executeAsList().map { it.toInt() },
            )
        }
    }

    /** True when [workId] belongs to the Kavita server currently connected. */
    fun isWorkFromConnectedKavita(workId: String): Boolean =
        database.workVersionQueries.isWorkFromConnectedKavita(workId).executeAsOne()

    /** Works belonging to the Kavita server currently connected. */
    fun connectedKavitaWorkIds(): Set<String> =
        database.workVersionQueries.connectedKavitaWorkIds().executeAsList().toSet()

    /** True when [chapterId] belongs to the Kavita server currently connected. */
    fun isChapterFromConnectedKavita(chapterId: String): Boolean =
        database.chapterQueries.isFromConnectedKavita(chapterId).executeAsOne()

    /** False for another account than the stored server's or any kept Kavita work's: another account is another reading (decision 6). */
    fun acceptsKavitaAccount(accountId: Int?): Boolean {
        if (accountId == null) return true
        val stored = database.kavitaServerQueries.all().executeAsList().firstOrNull()?.account_id
        if (stored != null && stored != accountId.toLong()) return false
        val kept = database.workVersionQueries.disconnectedKavitaSources().executeAsList()
            .mapNotNull(::disconnectedAccountId)
        return kept.all { it == accountId }
    }

    /** Keeps the server just connected to. The id stays when the address changes, so its works stay linked. */
    fun linkKavita(address: String, version: String, accountId: Int?) = database.transaction {
        // Refuse another account here too, so no caller can link past kept works or a stored server (decision 6).
        if (!acceptsKavitaAccount(accountId)) return@transaction
        val stored = database.kavitaServerQueries.all().executeAsList().firstOrNull()
        val account = accountId?.toLong()
        if (stored == null) {
            database.kavitaServerQueries.insert(newId(), address, version, account)
        } else {
            database.kavitaServerQueries.updateConnection(address, version, account ?: stored.account_id, stored.id)
        }
    }

    fun markLibraries(server: String, libraries: List<Int>) = database.transaction {
        database.kavitaLibraryQueries.unmarkAll(server)
        libraries.forEach { database.kavitaLibraryQueries.mark(server, it.toLong()) }
        keepOnlyLibraries(server, libraries)
    }

    /** Leaves in the lists only the works of [libraries]: unmarking must not wait for the network. */
    fun keepOnlyLibraries(server: String, libraries: List<Int>) {
        database.workVersionQueries.markLibrariesAbsentExcept(KAVITA, server, libraries.map(Int::toLong))
    }

    /** How many Kavita chapters still have progress waiting to reach the server. */
    fun pendingKavitaProgress(): Int =
        database.progressOutboxQueries.pendingKavita().executeAsOne().toInt()

    /** How many present works on this device came from a Kavita server that is no longer connected. */
    fun disconnectedKavitaWorkCount(): Int =
        database.workVersionQueries.disconnectedKavitaWorkCount().executeAsOne().toInt()

    /**
     * Disconnects the stored Kavita server. By default its works, progress and reading states stay;
     * with [deleteWorks] true, Kavita's works and their data leave too, while local works stay.
     */
    fun disconnectKavita(deleteWorks: Boolean = false) {
        disconnectKavitaWorkIds(deleteWorks)
    }

    /** Disconnects Kavita and returns the ids of removed Kavita works so their covers can be dropped. */
    internal fun disconnectKavitaWorkIds(deleteWorks: Boolean): List<String> = database.transactionWithResult {
        val accountId = database.kavitaServerQueries.all().executeAsList().firstOrNull()?.account_id?.toInt()
        database.progressOutboxQueries.deleteOrigin(KAVITA)
        database.arrivalBaseQueries.forgetOrigin(KAVITA)
        database.kavitaLibraryQueries.deleteAll()
        database.kavitaServerQueries.deleteAll()
        if (!deleteWorks) {
            database.workVersionQueries.detachKavita(disconnectedPrefix(accountId))
            return@transactionWithResult emptyList()
        }
        deleteOriginWorks(KAVITA)
    }

    /**
     * Deletes every stored row belonging to [origin] in foreign-key-safe order and returns the ids
     * of the works removed. Must run inside an active transaction.
     */
    private fun deleteOriginWorks(origin: String): List<String> {
        database.progressOutboxQueries.deleteOrigin(origin)
        database.progressAgreementQueries.deleteOrigin(origin)
        database.chapterProgressQueries.deleteOrigin(origin)
        database.workResumeQueries.deleteOrigin(origin)
        database.alternativePositionQueries.deleteOrigin(origin)
        database.editionOfferQueries.deleteOrigin(origin)
        // Clear reading-state marks pointing at this origin's chapters before deleting those chapters.
        database.readingStateQueries.clearMarkForOrigin(origin)
        database.chapterQueries.deleteOrigin(origin)
        database.workVersionQueries.deleteOrigin(origin)
        val removedWorks = database.workQueries.orphanedIds().executeAsList()
        database.readingStateQueries.deleteOrphaned()
        database.workDetailsQueries.deleteOrphaned()
        database.textLookQueries.deleteOrphanedWorks()
        database.imageLookQueries.deleteOrphanedWorks()
        database.workQueries.deleteOrphaned()
        return removedWorks
    }

    /**
     * Deletes every stored row belonging to one [origin] and [source] in foreign-key-safe order and
     * returns the ids of the works removed. Must run inside an active transaction.
     */
    private fun deleteSourceWorks(origin: String, source: String): List<String> {
        database.progressOutboxQueries.deleteSource(origin, source)
        database.progressAgreementQueries.deleteSource(origin, source)
        database.chapterProgressQueries.deleteSource(origin, source)
        database.workResumeQueries.deleteSource(origin, source)
        database.alternativePositionQueries.deleteSource(origin, source)
        database.editionOfferQueries.deleteSource(origin, source)
        // Clear reading-state marks pointing at this source's chapters before deleting those chapters.
        database.readingStateQueries.clearMarkForSource(origin, source)
        database.chapterQueries.deleteSource(origin, source)
        database.workVersionQueries.deleteSource(origin, source)
        val removedWorks = database.workQueries.orphanedIds().executeAsList()
        database.readingStateQueries.deleteOrphaned()
        database.workDetailsQueries.deleteOrphaned()
        database.textLookQueries.deleteOrphanedWorks()
        database.imageLookQueries.deleteOrphanedWorks()
        database.workQueries.deleteOrphaned()
        return removedWorks
    }

    private fun storeDetails(versionId: String, details: WorkDetails) {
        database.workDetailsQueries.ensureForVersion(versionId)
        database.workDetailsQueries.saveForVersion(
            details.authors.joinToString("\n"),
            details.summary,
            details.tags.joinToString("\n"),
            details.publication.status?.name,
            details.publication.missing?.toLong(),
            versionId,
        )
    }

    /** Returns the version and whether it is coming back after being gone. */
    private fun storeRemoteWork(
        server: String,
        work: ImportedWork,
        sortIndex: Long,
        existing: RemoteVersions?,
        addedAt: Instant?,
    ): Pair<String, Boolean> {
        val type = work.type.name
        val subtype = work.subtype?.name
        val library = work.libraryId.toLong()
        if (existing != null) {
            if (existing.path != work.path) database.workVersionQueries.movePath(work.path, existing.id)
            database.workQueries.update(work.title, null, type, subtype, existing.work_id)
            database.workVersionQueries.markRemotePresent(sortIndex, library, existing.id)
            return existing.id to (existing.present == 0L || existing.path != work.path)
        }
        val workId = newId()
        val versionId = newId()
        database.workQueries.insert(workId, work.title, null, type, subtype)
        addedAt?.let { database.workQueries.markAdded(it.toEpochMilli(), workId) }
        database.workVersionQueries.insertRemote(versionId, workId, KAVITA, server, work.path, sortIndex, library)
        return versionId to false
    }

    private fun storeRemoteChapters(versionId: String, work: ImportedWork, workCameBack: Boolean, arrivedAt: Instant?) {
        val stored = database.chapterQueries.remoteOfVersion(versionId).executeAsList()
        val byPath = stored.associateBy { it.path }
        val byId = stored.associateBy { it.id }
        val incoming = work.chapters.map { it.path }.toSet()
        val returned = KavitaRelink.chapters(
            stored.filter { it.path !in incoming }.mapNotNull { row ->
                row.page_count?.let { KavitaRelink.Gone(row.id, row.number, it.toInt(), row.remote_file) }
            },
            work.chapters.filter { it.path !in byPath }.map { KavitaRelink.Arrived(it.path, it.number, it.pageCount, it.remoteFile) },
        )
        val chapterIds = work.chapters.mapIndexed { index, chapter ->
            val relinked = returned[chapter.path]?.let(byId::getValue)
            val existing = byPath[chapter.path] ?: relinked
            if (relinked != null) {
                database.chapterQueries.movePath(chapter.path, relinked.id)
                // The new id starts with no record in the server (KavitaFactsTest): that is the base now.
                database.progressAgreementQueries.agree(relinked.id, 0L, null, null, 0L, null)
            }
            storeRemoteChapter(versionId, chapter, index.toLong(), existing, workCameBack || relinked != null, arrivedAt)
        }
        database.chapterQueries.markAbsentExcept(versionId, chapterIds)
    }

    private fun storeRemoteChapter(
        versionId: String,
        chapter: ImportedChapter,
        sortIndex: Long,
        existing: RemoteOfVersion?,
        cameBack: Boolean,
        arrivedAt: Instant?,
    ): String {
        val kind = chapter.kind.name
        val format = chapter.format.name
        val pages = chapter.pageCount.toLong()
        val volume = chapter.remoteVolumeId.toLong()
        if (existing == null) {
            val id = newId()
            database.chapterQueries.insertRemote(
                id, versionId, chapter.path, chapter.name, kind, chapter.number, format, sortIndex, chapter.stamp,
                pages, chapter.remoteFile, volume,
            )
            arrivedAt?.let { database.chapterQueries.markArrived(it.toEpochMilli(), id) }
            return id
        }
        val protectsSomething = existing.content_hash != null || hasProgress(existing.id)
        val changed = existing.stamp != chapter.stamp || cameBack || existing.present == 0L
        val needsCheck = existing.needs_check == 1L || (changed && protectsSomething)
        database.chapterQueries.updateRemote(
            chapter.name, kind, chapter.number, format, sortIndex, chapter.stamp, if (needsCheck) 1L else 0L,
            pages, chapter.remoteFile, volume, existing.id,
        )
        return existing.id
    }

    /**
     * Leaves in the lists only the works of [source], the folder chosen now. The others stay stored
     * with their progress (rule E1).
     */
    fun keepOnlyFolder(source: String, stillChosen: () -> Boolean = { true }) = database.transaction {
        if (stillChosen()) database.workVersionQueries.markOtherSourcesAbsent(LOCAL, source)
    }

    /**
     * Counts present works and chapters with saved progress in the watched folder ([source], or the
     * currently present local folder when omitted), for the stop-watching confirmation.
     */
    fun localFolderSummary(source: String? = null): LocalFolderSummary = database.transactionWithResult {
        val watched = watchedLocalSources(source)
        if (watched.isEmpty()) return@transactionWithResult LocalFolderSummary(works = 0, chaptersWithProgress = 0)
        LocalFolderSummary(
            works = database.workVersionQueries.presentLocalWorkCountOfSources(watched).executeAsOne().toInt(),
            chaptersWithProgress = database.chapterProgressQueries.localChaptersWithProgressOfSources(watched).executeAsOne().toInt(),
        )
    }

    /**
     * Stops watching the local folder ([source], or the currently present local folder when omitted).
     * By default its works leave the Library and Home while their progress, read marks and reading
     * states stay stored under a detached marker remembering this folder; with [deleteProgress] true,
     * only this folder's works and their stored data leave. Earlier folders and Kavita stay untouched.
     */
    fun stopWatchingFolder(deleteProgress: Boolean = false, source: String? = null) = database.transaction {
        val watched = watchedLocalSources(source)
        for (current in watched) {
            database.arrivalBaseQueries.forgetSource(LOCAL, current)
            if (!deleteProgress) {
                database.workVersionQueries.detachLocalSource(detachedSource = detachedSource(current), source = current)
            } else {
                deleteSourceWorks(LOCAL, current)
            }
        }
    }

    private fun watchedLocalSources(source: String?): List<String> = when {
        source == null -> database.workVersionQueries.presentWatchedLocalSources().executeAsList()
        source == RESTORED || source.startsWith("$RESTORED:") || source.startsWith(DETACHED_PREFIX) -> emptyList()
        else -> listOf(source)
    }

    /** Returns the version and whether it is coming back after its folder was gone. */
    private fun storeWork(source: String, work: Work, sortIndex: Long, existing: VersionsOfSource?, addedAt: Instant?): Pair<String, Boolean> {
        val type = work.type.name
        val subtype = work.subtype?.name
        if (existing != null) {
            if (existing.path != work.path) database.workVersionQueries.movePath(work.path, existing.id)
            database.workQueries.update(work.title, work.alternativeTitle, type, subtype, existing.work_id)
            database.workVersionQueries.markPresent(sortIndex, existing.id)
            return existing.id to (existing.present == 0L)
        }
        val workId = newId()
        val versionId = newId()
        database.workQueries.insert(workId, work.title, work.alternativeTitle, type, subtype)
        addedAt?.let { database.workQueries.markAdded(it.toEpochMilli(), workId) }
        database.workVersionQueries.insert(versionId, workId, LOCAL, source, work.path, sortIndex)
        return versionId to false
    }

    private fun storeChapter(
        versionId: String,
        unit: ReadingUnit,
        sortIndex: Long,
        stamp: String,
        workCameBack: Boolean,
        existing: CurrentOfVersion?,
        arrivedAt: Instant?,
    ): String {
        val kind = unit.kind.name
        val format = formatOf(unit.content).name
        if (existing == null) {
            val id = newId()
            database.chapterQueries.insert(
                id, versionId, unit.path, unit.name, kind, unit.number, format, sortIndex, stamp, unit.tocKey,
            )
            arrivedAt?.let { database.chapterQueries.markArrived(it.toEpochMilli(), id) }
            return id
        }
        if (existing.path != unit.path) database.chapterQueries.movePath(unit.path, existing.id)
        val cameBack = workCameBack || existing.present == 0L
        // Only what was read or hashed needs protecting; a chapter never opened just takes the new file.
        val protectsSomething = existing.content_hash != null || hasProgress(existing.id)
        val needsCheck = existing.needs_check == 1L || ((existing.stamp != stamp || cameBack) && protectsSomething)
        database.chapterQueries.update(
            unit.name, kind, unit.number, format, sortIndex, stamp, if (needsCheck) 1L else 0L, existing.id,
        )
        return existing.id
    }

    private fun hasProgress(chapterId: String): Boolean =
        database.chapterQueries.hasProgress(chapterId).executeAsOne() > 0

    /** The works present in the folder, in the order of the last import. */
    fun works(): List<StoredWork> =
        database.workVersionQueries.presentWorks { id, title, alternativeTitle, type, subtype, origin ->
            StoredWork(id, title, alternativeTitle, WorkType.valueOf(type), subtype?.let(ComicsSubtype::valueOf), origin)
        }.executeAsList()

    /** The chapters present in the folder, in reading order (rule E3). */
    fun chapters(workId: String): List<StoredChapter> =
        database.chapterQueries.presentOfWork(workId, ::storedChapter).executeAsList()

    fun progress(chapterId: String): ChapterProgress =
        database.chapterProgressQueries.progressOf(chapterId) { readAt, readSource, page, total, at, device, reads, fraction, cfi ->
            ChapterProgress(
                readMark = readAt?.let {
                    ReadMark(Instant.ofEpochMilli(it), ReadMarkSource.valueOf(checkNotNull(readSource)))
                },
                position = page?.let {
                    // The database keeps both of a book's columns or neither, so the CFI tells them apart.
                    if (cfi != null) {
                        TextPosition(
                            section = it.toInt(),
                            sections = checkNotNull(total).toInt(),
                            cfi = cfi,
                            fraction = BasisPoints.fromStored(checkNotNull(fraction).toInt()),
                            at = Instant.ofEpochMilli(checkNotNull(at)),
                            device = checkNotNull(device),
                        )
                    } else {
                        StripPosition(
                            page = it.toInt(),
                            totalPages = checkNotNull(total).toInt(),
                            at = Instant.ofEpochMilli(checkNotNull(at)),
                            device = checkNotNull(device),
                        )
                    }
                },
                completeReads = reads.toInt(),
            )
        }.executeAsOneOrNull() ?: ChapterProgress.NEVER_OPENED

    /** Saves the reading of a chapter; that chapter becomes where its work reopens. */
    /**
     * [marker] is Kavita's name of the element a book's page starts at. Kavita gives no CFI back, so
     * a book from there keeps the marker of each place in the queue, beside its CFI: the next sync
     * sends that pair (step 4, C2).
     */
    fun saveProgress(chapterId: String, progress: ChapterProgress, marker: String? = null) {
        database.transaction {
            val before = progress(chapterId)
            writeProgress(chapterId, progress)
            val versionId = database.chapterQueries.versionOfChapter(chapterId).executeAsOne()
            database.workResumeQueries.save(versionId, chapterId)
            moveStateByReading(chapterId, before, progress)
            val place = progress.position as? TextPosition
            if (place != null && syncItem(chapterId)?.isText == true) {
                // Only the end block counts one more complete read (TextReading.ended): that save, and
                // no other, queues the book read (decision C-3). The read mark stays through a reread.
                val ended = progress.completeReads > before.completeReads
                queueProgress(chapterId, if (ended) place.sections else place.section, place.at, marker, place.cfi)
            }
        }
    }

    private fun writeProgress(chapterId: String, progress: ChapterProgress) {
        val position = progress.position
        // A book keeps its section and sections where a chapter keeps its page and total.
        val (page, total) = when (position) {
            null -> null to null
            is StripPosition -> position.page to position.totalPages
            is TextPosition -> position.section to position.sections
        }
        val book = position as? TextPosition
        database.chapterProgressQueries.save(
            chapterId,
            progress.readMark?.at?.toEpochMilli(),
            progress.readMark?.source?.name,
            page?.toLong(),
            total?.toLong(),
            position?.at?.toEpochMilli(),
            position?.device,
            progress.completeReads.toLong(),
            book?.fraction?.value?.toLong(),
            book?.cfi,
        )
    }

    /**
     * Gives the hash of a chapter's whole content, computed when it opens, and returns the chapter
     * to read. Same content: the same chapter, with its progress. Other content: the old chapter
     * becomes a previous edition, kept with its progress out of the lists, and a new chapter at the
     * same place starts from zero (rule E1).
     */
    fun confirmContent(chapterId: String, hash: String): String = database.transactionWithResult {
        // Two openings may start from the same identifier; the first one may already have made a new
        // edition, which is the one to compare with.
        val current = currentEdition(chapterId)
        val chapter = database.chapterQueries.byId(current).executeAsOne()
        if (chapter.toc_href.isNotEmpty()) {
            // A chapter of a split file: what tells its editions apart is the file's contents, at the
            // import, never the hash. The hash is of the whole file, so it confirms every chapter.
            database.chapterQueries.confirmFile(hash, chapter.version_id, chapter.path)
            return@transactionWithResult current
        }
        val sameContent = chapter.content_hash == hash
        // Never hashed and never read: nothing to tell apart, so this content is its first one. A
        // Kavita chapter may have a position from the server before it first opens here.
        val fromKavita = chapter.page_count != null
        val firstContent = chapter.content_hash == null && (fromKavita || !hasProgress(current))
        if (sameContent || firstContent) {
            database.chapterQueries.confirm(hash, current)
            current
        } else {
            val edition = newId()
            database.chapterQueries.replace(edition, current)
            database.chapterQueries.insertEdition(edition, chapter.present, hash, current)
            // The old edition's unsent position must not go to the server as this content's.
            database.progressOutboxQueries.clear(current)
            edition
        }
    }

    /**
     * The chapter that stands for [chapterId] now: itself, or the edition that took its place when
     * its content changed. A screen recreated with an old identifier finds the chapter again.
     */
    fun currentEdition(chapterId: String): String {
        var id = chapterId
        while (true) {
            // An unknown identifier stays as it is: the screen then says the chapter is missing.
            id = database.chapterQueries.byId(id).executeAsOneOrNull()?.replaced_by ?: return id
        }
    }

    /**
     * Returns the chapter to read for an image folder as it opens. [stampNow] is the folder's stamp
     * at this moment, null when it has no pages; [hash] reads the whole content, only when needed.
     */
    fun confirmFolder(
        chapterId: String,
        stampNow: String?,
        hash: () -> String,
        hashBeforeNames: () -> String,
        whileLatest: (() -> String) -> String = { it() },
    ): String {
        val current = currentEdition(chapterId)
        // No pages: nothing to compare, so an emptied folder never becomes a new edition.
        if (stampNow == null) return current
        val chapter = database.chapterQueries.byId(current).executeAsOne()
        // The stamp is compared here too: the list may come from before the folder was read again.
        // Only a change, or a content never hashed, costs reading every page.
        val mayHaveChanged = chapter.needs_check == 1L || chapter.content_hash == null || chapter.stamp != stampNow
        if (!mayHaveChanged) return current
        val now = hash()
        // A summary from before 30/10/2026 counted the whole path; the same pages stay the same chapter.
        val sameAsBefore = chapter.content_hash != null && chapter.content_hash != now && chapter.content_hash == hashBeforeNames()
        // Reading the pages is slow: [whileLatest] asks again, around the write, whether this opening
        // still counts.
        return whileLatest {
            if (sameAsBefore) {
                database.chapterQueries.confirm(now, current)
                current
            } else {
                confirmContent(current, now)
            }
        }
    }

    /** The list of a work's chapters and the edition that stands for [chapterId] in it. */
    fun openingOf(workId: String, chapterId: String): ChapterOpeningList = database.transactionWithResult {
        ChapterOpeningList(currentEdition(chapterId), chapters(workId))
    }

    /**
     * The person marks [chapterIds] of [workId] read at [at] (contract 2b, source PERSON). A chapter
     * already read keeps the mark it had; the position and the complete reads never change. Marking
     * counts for the "start" and "finish" rules, not for "resume" (contract, section 5).
     */
    fun markRead(workId: String, chapterIds: List<String>, at: Instant): MarkChange = database.transactionWithResult {
        val before = chapterIds.associateWith { progress(it).readMark }
        // Repeating a mark that exists is not an event (contract, section 5).
        val marked = chapterIds.filter { before[it] == null }
        // Truncated to milliseconds, as the database keeps it: undoMarks compares against what is stored.
        val written = ReadMark(Instant.ofEpochMilli(at.toEpochMilli()), ReadMarkSource.PERSON)
        marked.forEach { writeProgress(it, progress(it).copy(readMark = written)) }
        val automatic = if (marked.isNotEmpty()) moveStateByMarking(workId, marked, at) else null
        MarkChange(workId, before, at, marked.size, marked.associateWith { written }, automatic)
    }

    /** The person takes the read mark off [chapterIds]; the position and the state stay. */
    fun markUnread(workId: String, chapterIds: List<String>, at: Instant): MarkChange = database.transactionWithResult {
        val before = chapterIds.associateWith { progress(it).readMark }
        val unmarked = chapterIds.filter { before[it] != null }
        unmarked.forEach { writeProgress(it, progress(it).copy(readMark = null)) }
        MarkChange(workId, before, at, unmarked.size, unmarked.associateWith<String, ReadMark?> { null }, automaticChange = null)
    }

    /**
     * Puts back each chapter whose current mark is still the one [change] wrote, and the state its
     * marking changed by itself if that is still the current automatic change.
     */
    fun undoMarks(change: MarkChange) = database.transaction {
        change.marksAfter.forEach { (chapterId, written) ->
            val current = progress(chapterId)
            if (current.readMark == written) {
                writeProgress(chapterId, current.copy(readMark = change.marksBefore[chapterId]))
            }
        }
        change.automaticChange?.let { undoAutomatic(change.workId, it) }
    }

    /**
     * A marking by hand counts for "finish" and for "start", never for "resume": marking on this
     * device is not reading on (contract, section 5). Returns the automatic change written, or null
     * when the state stayed as it was.
     */
    private fun moveStateByMarking(workId: String, marked: List<String>, at: Instant): AutomaticChange? {
        val row = database.readingStateQueries.stateOfWork(workId).executeAsOneOrNull()
        val state = row?.state?.let(ReadingState::valueOf)
        val type = WorkType.valueOf(database.readingStateQueries.workOfChapter(marked.first()).executeAsOne().type)
        val chapters = chapters(workId)
        val finishedLast = chapters.lastOrNull()?.id in marked
        val everyRead = finishedLast && chapters.all { progress(it.id).readMark != null }
        val next = ReadingStates.afterFinishing(state, type, details(workId).publication, finishedLast, everyRead)
            ?: ReadingState.READING.takeIf { state == null || state == ReadingState.WANT_TO_READ }
            ?: return null
        val mark = markNow(workId)
        val changedAt = at.toEpochMilli()
        database.readingStateQueries.save(
            workId, next.name, 1L, state?.name, changedAt, mark?.chapterId, mark?.fraction?.value?.toLong(),
        )
        return AutomaticChange(from = state, at = Instant.ofEpochMilli(changedAt))
    }

    fun readingState(workId: String): StoredReadingState =
        database.readingStateQueries.stateOfWork(workId).executeAsOneOrNull()?.let { row ->
            StoredReadingState(
                state = row.state?.let(ReadingState::valueOf),
                automatic = if (row.automatic == 1L) {
                    AutomaticChange(row.state_before?.let(ReadingState::valueOf), Instant.ofEpochMilli(checkNotNull(row.changed_at)))
                } else {
                    null
                },
            )
        } ?: StoredReadingState.NONE

    /**
     * The person's choice of [workId]'s state, null for none. It settles any change the app made by
     * itself, and a book's automatic changes count again from where its reading is now.
     */
    fun setReadingState(workId: String, state: ReadingState?) = database.transaction {
        val mark = markNow(workId)
        database.readingStateQueries.save(workId, state?.name, 0L, null, null, mark?.chapterId, mark?.fraction?.value?.toLong())
    }

    /**
     * Goes back to the state before the change the app made by itself; nothing happens without one.
     * When [only] is given, undoes only if the current automatic change is still that exact one, so
     * an older notice never reverts a newer state.
     */
    fun undoAutomatic(workId: String, only: AutomaticChange? = null) = database.transaction {
        val change = readingState(workId).automatic ?: return@transaction
        // Compared in milliseconds, as the database keeps it: the phone's clock gives more digits.
        if (only != null && (change.from != only.from || change.at.toEpochMilli() != only.at.toEpochMilli())) {
            return@transaction
        }
        val mark = markNow(workId)
        database.readingStateQueries.save(workId, change.from?.name, 0L, null, null, mark?.chapterId, mark?.fraction?.value?.toLong())
    }

    /**
     * The change of state a save of [chapterId] from [before] to [after] makes by itself (core
     * ReadingStates), kept with the state before it. Only the reader's saves come here: a position
     * from Kavita moves no state.
     */
    private fun moveStateByReading(chapterId: String, before: ChapterProgress, after: ChapterProgress) {
        val at = after.position?.at ?: return
        val owner = database.readingStateQueries.workOfChapter(chapterId).executeAsOne()
        val row = database.readingStateQueries.stateOfWork(owner.id).executeAsOneOrNull()
        val state = row?.state?.let(ReadingState::valueOf)
        val mark = row?.mark_chapter_id?.let { StateMark(it, BasisPoints.fromStored(checkNotNull(row.mark_fraction).toInt())) }
        val type = WorkType.valueOf(owner.type)
        val next = finishedBy(owner.id, state, type, chapterId, before, after)
            ?: ReadingStates.afterSave(state, type, chapterId, before, after, mark) ?: return
        val newMark = (after.position as? TextPosition)?.let { StateMark(chapterId, it.fraction) }
        database.readingStateQueries.save(
            owner.id, next.name, 1L, state?.name, at.toEpochMilli(), newMark?.chapterId, newMark?.fraction?.value?.toLong(),
        )
    }

    /**
     * Completed by itself when this save marked [chapterId] read for the first time and it is the
     * last chapter there is, with every other one read (core ReadingStates).
     */
    private fun finishedBy(
        workId: String,
        state: ReadingState?,
        type: WorkType,
        chapterId: String,
        before: ChapterProgress,
        after: ChapterProgress,
    ): ReadingState? {
        // Most saves are a page turn: the chapters are read only when an unread chapter just got a read mark.
        if (before.readMark != null || after.readMark == null) return null
        val chapters = chapters(workId)
        val isLast = chapters.lastOrNull()?.id == chapterId
        val everyRead = isLast && chapters.all { it.id == chapterId || progress(it.id).readMark != null }
        return ReadingStates.afterFinishing(state, type, details(workId).publication, before, after, isLast, everyRead)
    }

    // A book's place where the work reopens; a chapter counts by its end, so it needs no mark.
    private fun markNow(workId: String): StateMark? {
        val chapter = resumeChapter(workId) ?: return null
        val place = progress(chapter.id).position as? TextPosition ?: return null
        return StateMark(chapter.id, place.fraction)
    }

    /** The chapter the work reopens in, or null when nothing of it was read yet. */
    fun resumeChapter(workId: String): StoredChapter? =
        database.workResumeQueries.resumeOfWork(workId, ::storedChapter).executeAsOneOrNull()

    /**
     * Everything stored about the reading, for the backup file: every work and chapter edition,
     * present or gone (rule E1), with its progress and where each work reopens, and the Kavita
     * servers. The address of the chosen folder stays out: it is not the same on another device.
     */
    fun backup(appVersion: String, exportedAt: Instant): Backup = database.transactionWithResult {
        // One transaction, so the copy is one moment of the database even while a scan runs.
        val works = database.workVersionQueries.allForBackup().executeAsList().map { version ->
            val resume = database.workResumeQueries.resumeOfVersion(version.id).executeAsOneOrNull()
            BackupWork(
                id = version.work_id,
                versionId = version.id,
                origin = version.origin,
                path = version.path,
                title = version.title,
                alternativeTitle = version.alternative_title,
                type = WorkType.valueOf(version.type),
                subtype = version.subtype?.let(ComicsSubtype::valueOf),
                present = version.present == 1L,
                source = if (version.origin == LOCAL) null else version.source,
                remoteLibraryId = version.remote_library_id?.toInt(),
                alternatives = database.alternativePositionQueries.ofVersion(version.id).executeAsList().map {
                    BackupAlternative(it.reason, it.chapter_id, it.page.toInt(), it.total.toInt(), Instant.ofEpochMilli(it.at), it.device)
                },
                chapters = database.chapterQueries.allOfVersion(version.id).executeAsList().map { chapter ->
                    BackupChapter(
                        id = chapter.id,
                        replacedBy = chapter.replaced_by,
                        path = chapter.path,
                        name = chapter.name,
                        kind = UnitKind.valueOf(chapter.kind),
                        number = chapter.number,
                        format = ChapterFormat.valueOf(chapter.format),
                        contentHash = chapter.content_hash,
                        present = chapter.present == 1L,
                        resume = chapter.id == resume,
                        progress = progress(chapter.id),
                        pageCount = chapter.page_count?.toInt(),
                        remoteFile = chapter.remote_file,
                        remoteVolumeId = chapter.remote_volume_id?.toInt(),
                        agreement = database.progressAgreementQueries.ofChapter(chapter.id).executeAsOneOrNull()?.let {
                            BackupAgreement(it.page.toInt(), it.book_scroll_id, it.server_at, it.own_reread == 1L, it.local_cfi)
                        },
                        outbox = database.progressOutboxQueries.ofChapter(chapter.id).executeAsOneOrNull()?.let {
                            BackupOutbox(it.page.toInt(), it.book_scroll_id, it.local_cfi, it.state, Instant.ofEpochMilli(it.queued_at))
                        },
                        tocKey = chapter.toc_href,
                    )
                },
                readingState = backupState(version.work_id),
                textLook = textSettings(version.work_id).own,
                textMode = textMode(version.work_id),
                imageMode = database.imageLookQueries.ofWork(version.work_id).executeAsOneOrNull()?.mode?.let(::imageChoice),
            )
        }
        val servers = database.kavitaServerQueries.all().executeAsList().map { server ->
            val libraries = database.kavitaLibraryQueries.ofServer(server.id).executeAsList().map { it.toInt() }
            BackupServer(server.id, server.address, server.last_version, server.account_id?.toInt(), libraries)
        }
        val imageMode = database.imageLookQueries.general().executeAsOneOrNull()?.mode?.let(::imageChoice) ?: ImageModeChoice.AUTOMATIC
        Backup(appVersion, exportedAt, works, servers, generalLook(), imageMode)
    }

    private fun backupState(workId: String): BackupReadingState? =
        database.readingStateQueries.stateOfWork(workId).executeAsOneOrNull()?.let { row ->
            BackupReadingState(
                state = row.state?.let(ReadingState::valueOf),
                automatic = if (row.automatic == 1L) {
                    BackupAutomaticChange(row.state_before?.let(ReadingState::valueOf), Instant.ofEpochMilli(checkNotNull(row.changed_at)))
                } else {
                    null
                },
                mark = row.mark_chapter_id?.let { StateMark(it, BasisPoints.fromStored(checkNotNull(row.mark_fraction).toInt())) },
            )
        }

    /** Nothing stored: no work and no Kavita server (docs/decisions/backup-restore-2026-11-18.md, choice 1). */
    fun isEmpty(): Boolean = database.transactionWithResult {
        !database.workQueries.anyWork().executeAsOne() && !database.kavitaServerQueries.anyServer().executeAsOne()
    }

    /**
     * Writes [backup] into an empty app, in one transaction. Returns false, writing nothing, when
     * anything is stored. Throws [IllegalArgumentException] for a backup this app could not have
     * written; the database refuses the rest, and then nothing stays written either.
     */
    fun restore(backup: Backup): Boolean = database.transactionWithResult {
        // Checked here, not before: a reading of the folder that ends in between must not mix with the backup.
        if (!isEmpty()) return@transactionWithResult false
        requireRestorable(backup)
        // The times of arrival stay out of the backup: every source starts from its zero mark again.
        database.arrivalBaseQueries.forgetAll()
        for (server in backup.servers) {
            database.kavitaServerQueries.insert(server.id, server.address, server.lastVersion, server.accountId?.toLong())
            server.libraries.forEach { database.kavitaLibraryQueries.mark(server.id, it.toLong()) }
        }
        // Only the first local work at a path can wait for the new folder; the others stay stored
        // apart, never taken over (choice 6).
        val waiting = mutableSetOf<String>()
        backup.works.forEachIndexed { index, work ->
            val source = when {
                work.origin == KAVITA -> requireNotNull(work.source)
                waiting.add(work.path) -> RESTORED
                else -> "$RESTORED:${work.versionId}"
            }
            restoreWork(work, source, index.toLong())
        }
        // The reader's settings: the general ones, and each work's own and mode, once per work, as a
        // work's editions all carry the same.
        if (backup.textLook != TextLookChoices.NONE) writeGeneralLook(backup.textLook)
        for (work in backup.works.distinctBy { it.id }) {
            work.textLook?.let { writeOwnLook(work.id, it) }
            work.textMode?.let { mode ->
                database.textLookQueries.ensureWork(work.id)
                database.textLookQueries.saveMode(mode.wire, work.id)
            }
            work.imageMode?.let { mode ->
                database.imageLookQueries.ensureWork(work.id)
                database.imageLookQueries.saveWork(mode.wire, work.id)
            }
        }
        if (backup.imageMode != ImageModeChoice.AUTOMATIC) {
            database.imageLookQueries.ensureGeneral()
            database.imageLookQueries.saveGeneral(backup.imageMode.wire)
        }
        true
    }

    /**
     * Throws [IllegalArgumentException] for a backup this app could not have written: what the
     * database cannot check by itself, and what would break the app later, as a chain of editions
     * that never ends. A previous edition is checked here too: its key is checked only at commit,
     * and a commit refused there would leave the transaction open.
     */
    fun requireRestorable(backup: Backup) {
        require(backup.servers.size <= 1) { "The backup has ${backup.servers.size} Kavita servers; the app keeps one" }
        require(backup.servers.none { it.id.startsWith(DISCONNECTED_PREFIX) }) { "A Kavita server id uses the reserved disconnected prefix" }
        val servers = backup.servers.map { it.id }.toSet()
        for (work in backup.works) {
            when (work.origin) {
                LOCAL -> require(work.source == null) { "Local work ${work.id} names a source" }
                KAVITA -> requireKavita(work, servers)
                else -> throw IllegalArgumentException("Work ${work.id} comes from ${work.origin}")
            }
            require(work.chapters.count { it.resume } <= 1) { "Work ${work.id} reopens in more than one chapter" }
            // The database finds any chapter; only this check keeps the mark inside its own work.
            work.readingState?.mark?.let { mark ->
                require(work.chapters.any { it.id == mark.chapterId }) { "Work ${work.id} marks its state in a chapter not in it" }
            }
            require(work.alternatives.map { it.reason }.toSet().size == work.alternatives.size) {
                "Work ${work.id} keeps two positions aside for the same reason"
            }
            val next = work.chapters.associate { it.id to it.replacedBy }
            for (chapter in work.chapters) {
                if (chapter.replacedBy == null) continue
                require(!chapter.present) { "Previous edition ${chapter.id} is shown as present" }
                // Each previous edition leads to a current one: currentEdition follows the chain.
                val seen = mutableSetOf(chapter.id)
                var id = chapter.replacedBy
                while (id != null) {
                    require(id in next) { "A previous edition in work ${work.id} names a chapter not in it" }
                    require(seen.add(id)) { "The editions of chapter ${chapter.id} go round in a circle" }
                    id = next.getValue(id)
                }
            }
        }
        val knownAccounts = buildSet {
            backup.servers.mapNotNullTo(this) { it.accountId }
            backup.works.filter { it.origin == KAVITA }
                .mapNotNullTo(this) { it.source?.let(::disconnectedAccountId) }
        }
        require(knownAccounts.size <= 1) { "The backup mixes Kavita accounts: $knownAccounts" }
    }

    // What sending a position to Kavita needs (syncItem). Connected works name a server in the
    // backup; kept disconnected works carry `disconnected:<accountId>:<versionId>`.
    private fun requireKavita(work: BackupWork, servers: Set<String>) {
        val source = requireNotNull(work.source) { "Kavita work ${work.id} has no source" }
        val validSource = source in servers || isWellFormedDisconnectedSource(source, work.versionId)
        require(validSource) { "Kavita work ${work.id} names a server not in the backup" }
        require(work.path.toIntOrNull() != null && work.remoteLibraryId != null) { "Kavita work ${work.id} has no series or library" }
        require(work.chapters.all { it.path.toIntOrNull() != null && it.remoteVolumeId != null }) {
            "A chapter of Kavita work ${work.id} has no id or volume"
        }
    }

    private fun restoreWork(work: BackupWork, source: String, sortIndex: Long) {
        database.workQueries.insert(work.id, work.title, work.alternativeTitle, work.type.name, work.subtype?.name)
        database.workVersionQueries.restore(
            work.versionId, work.id, work.origin, source, work.path, if (work.present) 1L else 0L, sortIndex,
            work.remoteLibraryId?.toLong(),
        )
        work.chapters.forEachIndexed { index, chapter ->
            val progress = chapter.progress
            // The file on this device may not be the one read: what was read or hashed is confirmed on
            // its first opening here (choice 7).
            val protectsSomething = chapter.contentHash != null || progress != ChapterProgress.NEVER_OPENED
            database.chapterQueries.restore(
                chapter.id, work.versionId, chapter.path, chapter.name, chapter.kind.name, chapter.number,
                chapter.format.name, index.toLong(), if (chapter.present) 1L else 0L, chapter.contentHash,
                if (protectsSomething) 1L else 0L, chapter.replacedBy, chapter.pageCount?.toLong(), chapter.remoteFile,
                chapter.remoteVolumeId?.toLong(), chapter.tocKey,
            )
            if (progress != ChapterProgress.NEVER_OPENED) writeProgress(chapter.id, progress)
            chapter.agreement?.let {
                database.progressAgreementQueries.agree(
                    chapter.id, it.page.toLong(), it.bookScrollId, it.serverAt, if (it.ownReread) 1L else 0L, it.localCfi,
                )
            }
            chapter.outbox?.let {
                database.progressOutboxQueries.queue(
                    chapter.id, it.page.toLong(), it.bookScrollId, it.localCfi, it.state, it.queuedAt.toEpochMilli(),
                )
            }
        }
        work.chapters.singleOrNull { it.resume }?.let { database.workResumeQueries.save(work.versionId, it.id) }
        for (position in work.alternatives) {
            database.alternativePositionQueries.keep(
                work.versionId, position.reason, position.chapterId, position.page.toLong(), position.total.toLong(),
                position.at.toEpochMilli(), position.device,
            )
        }
        // After the chapters: the mark names one of them.
        work.readingState?.let { saved ->
            database.readingStateQueries.save(
                work.id, saved.state?.name, if (saved.automatic != null) 1L else 0L, saved.automatic?.from?.name,
                saved.automatic?.at?.toEpochMilli(), saved.mark?.chapterId, saved.mark?.fraction?.value?.toLong(),
            )
        }
    }

    companion object {
        val schema: SqlSchema<QueryResult.Value<Unit>> = KamayoqDatabase.Schema

        const val KAVITA = "kavita"
        const val PREVIOUS = "PREVIOUS"
        const val CONFLICT = "CONFLICT"

        private const val LOCAL = "local"

        // The source of restored local works until a folder is read: no folder address can be it,
        // as an address always has a scheme.
        private const val RESTORED = "restored"
        // Prefix for local works kept after stopping to watch a folder: `detached:<oldSource>`.
        // No folder address starts with this scheme, so it never collides with a real folder or
        // with another folder's detached works, and choosing the same folder again finds them back.
        private const val DETACHED_PREFIX = "detached:"

        private fun detachedSource(source: String): String = "$DETACHED_PREFIX$source"
        // Prefix for Kavita versions kept after disconnecting: `disconnected:<accountId>:<versionId>`,
        // or `disconnected::<versionId>` when the account was unknown, so the account survives
        // without a schema change and versions never collide on (origin, source, path).
        private const val DISCONNECTED_PREFIX = "disconnected:"
        private const val TO_SEND = "TO_SEND"
        private const val SENT_UNCONFIRMED = "SENT_UNCONFIRMED"

        private fun disconnectedPrefix(accountId: Int?): String =
            "$DISCONNECTED_PREFIX${accountId?.toString().orEmpty()}:"

        private fun disconnectedAccountId(source: String): Int? {
            if (!source.startsWith(DISCONNECTED_PREFIX)) return null
            val rest = source.removePrefix(DISCONNECTED_PREFIX)
            val separator = rest.indexOf(':')
            if (separator < 0) return null
            return rest.substring(0, separator).toIntOrNull()
        }

        // Disconnected works carry `disconnected:<accountId>:<versionId>`, with empty `<accountId>`
        // when the account was unknown.
        private fun isWellFormedDisconnectedSource(source: String, versionId: String): Boolean {
            if (!source.startsWith(DISCONNECTED_PREFIX)) return false
            val rest = source.removePrefix(DISCONNECTED_PREFIX)
            val separator = rest.indexOf(':')
            if (separator < 0) return false
            val accountText = rest.substring(0, separator)
            val versionText = rest.substring(separator + 1)
            if (versionText.isEmpty() || versionText != versionId) return false
            if (accountText.isEmpty()) return true
            val parsed = accountText.toIntOrNull() ?: return false
            return parsed >= 0 && parsed.toString() == accountText
        }

        private fun formatOf(content: UnitContent): ChapterFormat = when (content) {
            UnitContent.Archive -> ChapterFormat.ARCHIVE
            UnitContent.Epub, UnitContent.SplitEpub -> ChapterFormat.EPUB
            is UnitContent.ImageFolder -> ChapterFormat.IMAGE_FOLDER
        }

        private fun syncItem(
            id: String,
            path: String,
            volume: Long?,
            pages: Long?,
            series: String,
            library: Long?,
            agreedPage: Long?,
            serverAt: String?,
            outboxState: String?,
            outboxPage: Long?,
            format: String,
            agreedMarker: String?,
            agreedCfi: String?,
            outboxMarker: String?,
            outboxCfi: String?,
            isEdition: Boolean,
        ) = SyncItem(
            id, path.toInt(), checkNotNull(volume).toInt(), series.toInt(), checkNotNull(library).toInt(),
            checkNotNull(pages).toInt(), agreedPage?.toInt(), serverAt, outboxState, outboxPage?.toInt(),
            isEdition, ChapterFormat.valueOf(format) == ChapterFormat.EPUB, agreedMarker, agreedCfi, outboxMarker, outboxCfi,
        )

        private fun storedChapter(
            id: String,
            workId: String,
            path: String,
            name: String,
            kind: String,
            number: Double?,
            format: String,
            present: Long,
            needsContentCheck: Long,
            origin: String,
            tocKey: String,
            needsFreshDownload: Long,
        ) = StoredChapter(
            id, workId, path, name, UnitKind.valueOf(kind), number, ChapterFormat.valueOf(format),
            present = present == 1L,
            needsContentCheck = needsContentCheck == 1L,
            origin = origin,
            tocKey = tocKey,
            needsFreshDownload = needsFreshDownload == 1L,
        )

        // A path never holds a NUL, so a path and a key cannot run into each other.
        private fun place(path: String, tocKey: String) = if (tocKey.isEmpty()) path else "$path\u0000$tocKey"
    }
}
