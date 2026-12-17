package app.kamayoq.android

import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.kamayoq.core.kavita.KavitaProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.Publication
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ConflictComparison
import app.kamayoq.core.progress.ConflictPoint
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.ReadingStates
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.core.reader.FileTooLargeException
import app.kamayoq.core.reader.ImageModeDetection
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.ImageSignals
import app.kamayoq.core.reader.ImageSize
import app.kamayoq.core.reader.ReaderFlow
import app.kamayoq.core.reader.SplitReading
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.core.reader.TextReading
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.ProgressSaving
import app.kamayoq.data.SplitContents
import app.kamayoq.data.SplitOpening
import app.kamayoq.data.StoredAlternative
import app.kamayoq.data.StoredChapter
import app.kamayoq.data.WholeOpening
import app.kamayoq.data.kavita.KavitaSyncOutcome
import app.kamayoq.data.kavita.knownPlace
import app.kamayoq.data.kavita.placeHere
import app.kamayoq.data.splitOpening
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reading turn held across a failed reopen right after a conflict choice so Kavita is not sent
 * this device's choice before the Undo notice is dismissed or the screen leaves.
 */
private class HeldTurn(val chapterId: String, val token: Long) {
    private val finished = AtomicBoolean(false)

    fun finish(kavita: KavitaSync, turns: OpeningTurns) {
        if (finished.compareAndSet(false, true)) {
            kavita.finishReading(chapterId, token, turns)
        }
    }
}

/** Explicit outcome of the conflict-choice Undo notice, so a held turn only finishes on dismissal. */
private enum class ConflictNoticeOutcome {
    OPEN,
    DISMISSED,
    UNDONE,
}

private sealed interface Opening {
    val heldTurn: HeldTurn? get() = null

    data object Loading : Opening
    class Missing(override val heldTurn: HeldTurn? = null) : Opening
    class Failed(override val heldTurn: HeldTurn? = null) : Opening
    class DownloadFailed(override val heldTurn: HeldTurn? = null) : Opening
    data object FormatNotYet : Opening
    class TooLarge(val maxBytes: Long, override val heldTurn: HeldTurn? = null) : Opening
    /** [turn] is a Kavita book's reading turn, and [marker] the place there it opens at; both null for a local one. */
    class ReadyText(
        val text: OpenedText,
        val title: String,
        val progress: ChapterProgress,
        val round: Long,
        val turn: Long?,
        val marker: String?,
        val type: WorkType,
        val next: StoredChapter?,
        /** The work's chapters, in order, for the chapter's place and the one before it. */
        val order: List<String>,
        val workId: String,
        val settings: TextSettings,
        val mode: ReaderFlow?,
        val rows: List<ReaderChapterRow>?,
        val hintSeen: Boolean,
        val publication: Publication,
        val readingState: ReadingState?,
        val everyOtherRead: Boolean,
    ) : Opening

    /** A compiled novel: one file read across its chapters; [next] is the chapter after the file. */
    class ReadySplit(
        val text: OpenedText,
        val title: String,
        val split: SplitOpening,
        val round: Long,
        val type: WorkType,
        val next: StoredChapter?,
        val order: List<String>,
        val workId: String,
        val settings: TextSettings,
        val mode: ReaderFlow?,
        val rows: List<ReaderChapterRow>?,
        val hintSeen: Boolean,
        val publication: Publication,
        val readingState: ReadingState?,
        val everyOutsideRead: Boolean,
    ) : Opening

    /** In a book, [sections] says the pages are sections. */
    class Conflict(
        val chapterId: String,
        val localPage: Int,
        val localAt: Instant?,
        val conflict: KavitaSyncOutcome.Conflict,
        val turn: Long,
        val sections: Boolean = false,
    ) : Opening
    class Ready(
        val chapter: OpenedChapter,
        val title: String,
        val next: StoredChapter?,
        val previous: StoredAlternative?,
        val turn: Long,
        val round: Long,
        val mode: ImageModeSettings,
        /** The chapter before this one in the work, and this one's place among them. */
        val before: StoredChapter?,
        val place: ChapterPlace?,
        val rows: List<ReaderChapterRow>,
        val chapterName: String,
        val workTitle: String?,
        val rightToLeftHintSeen: Boolean,
        val type: WorkType,
        val publication: Publication,
        val readingState: ReadingState?,
        val everyOtherRead: Boolean,
    ) : Opening
}

/**
 * Holds what an opening returned from the moment it returns, shown on screen or not: the screen may
 * go away before it ever shows it. A newer one ends the older; once closed, anything arriving late
 * ends at once.
 */
internal class Owned<T : Any>(private val finish: (T) -> Unit) {
    private var held: T? = null
    private var heldRound = Int.MIN_VALUE
    private var closed = false

    /** [round] says which opening this is: one from an older round than the held one ends at once. */
    @Synchronized
    fun take(round: Int, opening: T) {
        if (closed || round < heldRound) {
            finish(opening)
            return
        }
        held?.let(finish)
        held = opening
        heldRound = round
    }

    @Synchronized
    fun close() {
        closed = true
        held?.let(finish)
        held = null
    }
}

/**
 * One opening at a time: an older one, even cancelled, ends its blocking work before a newer one
 * starts, so it never opens its file or takes its turn after the newer one. The app keeps one, in
 * [ChapterOpening].
 */
class OpeningTurns {
    private val mutex = Mutex()

    // Read and changed only under the mutex.
    private var latest = 0L

    /** [block] gets the round of this opening, for its saves. */
    suspend fun <T> open(block: (Long) -> T): T = mutex.withLock {
        val round = ++latest
        withContext(Dispatchers.IO) { block(round) }
    }

    // Saves run here, not in the screen's scope: leaving must not drop the last page it saw. Default,
    // not IO: the task starts on the caller's thread to take its place in line, and withContext(IO)
    // below only leaves that thread when the dispatcher it asks for differs from this one.
    private val saves = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Runs [block] only while the opening of [round] is the latest: a save of a screen that left,
     * held up in its blocking work, must not land on top of what a newer opening saved, and a newer
     * opening waits for a save under way before it reads the progress. Its place in line is taken
     * at the call, and it keeps it when the caller is cancelled: the screen may leave while its last
     * save waits, and that page must still be the one the chapter reopens on.
     */
    suspend fun ifLatest(round: Long, block: () -> Unit) {
        saves.async(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock { if (round == latest) withContext(Dispatchers.IO) { block() } }
        }.await()
    }

    /**
     * The same as [ifLatest] without waiting for it: the reader goes on watching the pages while a
     * slow save waits, so a page reached meanwhile is asked for too and is not lost on leaving. Nobody
     * waits for [block], so it must deal with its own failures; one it throws ends the app.
     */
    fun inLine(round: Long, block: () -> Unit): Job = saves.launch(start = CoroutineStart.UNDISPATCHED) {
        mutex.withLock { if (round == latest) withContext(Dispatchers.IO) { block() } }
    }

    /**
     * Returns once every save asked before it has ended: closing reads the position after them, so it
     * never takes the server's page and then sees an older save land on top.
     */
    suspend fun waitForSaves() = mutex.withLock {}

    /**
     * Runs [block] after any opening or save already in line, surviving caller cancellation so a
     * conflict write or Undo revert finishes before any close sync reads the store. Invalidates
     * earlier rounds by default; pass [invalidateRounds] = false when the open chapter stays
     * mounted and keeps saving.
     */
    internal suspend fun <T> afterSaves(invalidateRounds: Boolean = true, block: () -> T): T =
        saves.async(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock {
                if (invalidateRounds) ++latest
                withContext(Dispatchers.IO) { block() }
            }
        }.await()
}

/** Opens a chapter of a work for the Strip, and the next one from its end-of-chapter block. */
@Composable
internal fun ReaderHost(
    store: LibraryStore,
    opening: ChapterOpening,
    kavita: KavitaSync,
    tree: Uri?,
    deviceId: String,
    workId: String,
    chapterId: String,
    onOpenChapter: (String) -> Unit,
    onBack: () -> Unit,
    initialConflictUndo: PendingConflictUndo? = null,
    onConsumeConflictUndo: () -> Unit = {},
    onReturnToChapter: (String) -> Unit = onOpenChapter,
) {
    var state by remember(chapterId) { mutableStateOf<Opening>(Opening.Loading) }
    // Raised to open the chapter again after a choice that changes where it opens.
    var round by remember(chapterId) { mutableStateOf(0) }
    // Skips the server check on the immediate reopen after a conflict choice so Undo can still revert
    // a local choice before the reader's close sends it to Kavita.
    var skipNextConflictCheck by remember(chapterId) { mutableStateOf(false) }
    // In a compiled novel the reading moves on from the chapter that was opened. A screen made again
    // (the phone turned, the process killed) opens the file at the chapter being read, not at that one.
    var readingNow by rememberSaveable(chapterId) { mutableStateOf<String?>(null) }
    // And it goes on with the same opening: where the reading is counted from, and the chapters whose
    // complete read it already counted, or a look back would become a reading and a read count twice.
    var readFromNow by rememberSaveable(chapterId) { mutableStateOf<String?>(null) }
    var countedNow by rememberSaveable(chapterId) { mutableStateOf(arrayListOf<String>()) }
    val scope = rememberCoroutineScope()
    val notices = remember(chapterId) { SnackbarHostState() }
    val resources = LocalResources.current
    // Keyed by chapterId rather than state so an Undo from a notice that outlives a reopening
    // still updates the state shown by the new opening.
    var readingState by remember(chapterId) { mutableStateOf<ReadingState?>(null) }
    var marking by remember(state) { mutableStateOf(false) }
    fun markCompleted(turnsRound: Long) {
        if (marking) return
        marking = true
        scope.launch {
            var before: ReadingState? = null
            var ran = false
            try {
                // Behind the reader's saves so the end-of-chapter write finishes before the
                // person's choice reads the previous state and settles it.
                opening.turns.ifLatest(turnsRound) {
                    before = store.readingState(workId).state
                    if (before != ReadingState.COMPLETED) {
                        store.setReadingState(workId, ReadingState.COMPLETED)
                    }
                    ran = true
                }
            } finally {
                marking = false
            }
            if (!ran) return@launch
            readingState = ReadingState.COMPLETED
            if (before == ReadingState.COMPLETED) return@launch
            val message = resources.getString(R.string.state_changed, resources.getString(stateName(ReadingState.COMPLETED)))
            val answer = notices.showUndoNotice(message, resources.getString(R.string.undo))
            if (answer == SnackbarResult.ActionPerformed) {
                // The notice outlives a reopening of the same chapter, so Undo waits for whichever
                // round's saves are running instead of being dropped by the older round.
                opening.turns.waitForSaves()
                withContext(Dispatchers.IO) { store.setReadingState(workId, before) }
                readingState = before
            }
        }
    }
    fun thenReopen(change: () -> Unit) {
        state = Opening.Loading
        readingState = null
        scope.launch {
            withContext(Dispatchers.IO) { change() }
            round++
        }
    }
    // Only the conflict-choice Undo notice closes when the reader saves a new position; other
    // Undo notices keep P4 (Indefinite until acted on or dismissed).
    var conflictNoticeJob by remember(chapterId) { mutableStateOf<Job?>(null) }
    var conflictNoticeOutcome by remember(chapterId) { mutableStateOf<ConflictNoticeOutcome?>(null) }
    var openingJob by remember(chapterId) { mutableStateOf<Job?>(null) }
    var undoingConflict by remember(chapterId) { mutableStateOf(false) }
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnReturnToChapter by rememberUpdatedState(onReturnToChapter)
    val currentOnConsumeConflictUndo by rememberUpdatedState(onConsumeConflictUndo)
    LaunchedEffect(chapterId, initialConflictUndo) {
        val pending = initialConflictUndo?.takeIf { it.chapterId == chapterId } ?: return@LaunchedEffect
        currentOnConsumeConflictUndo()
        conflictNoticeJob?.cancel()
        conflictNoticeOutcome = ConflictNoticeOutcome.OPEN
        val noticeJob = scope.launch {
            val answer = try {
                notices.showUndoNotice(pending.message, resources.getString(R.string.undo))
            } finally {
                if (conflictNoticeJob === coroutineContext.job) conflictNoticeJob = null
            }
            when (answer) {
                SnackbarResult.ActionPerformed -> {
                    conflictNoticeOutcome = ConflictNoticeOutcome.UNDONE
                    val returnTo = pending.returnToChapterId
                    // When the choice kept the chapter already open, Undo only restores the
                    // conflict without reloading the reader or invalidating its save round.
                    val stayInChapter = returnTo == chapterId
                    if (!stayInChapter) {
                        undoingConflict = true
                        openingJob?.cancel()
                        state = Opening.Loading
                        readingState = null
                    }
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            opening.turns.afterSaves(invalidateRounds = !stayInChapter) {
                                store.undoConflictChoice(pending.undo)
                            }
                            when {
                                stayInChapter -> Unit
                                returnTo == null -> currentOnBack()
                                else -> currentOnReturnToChapter(returnTo)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (!stayInChapter) undoingConflict = false
                            throw e
                        }
                    }
                }
                SnackbarResult.Dismissed -> {
                    conflictNoticeOutcome = ConflictNoticeOutcome.DISMISSED
                }
            }
        }
        conflictNoticeJob = noticeJob
    }
    fun dismissConflictUndo() {
        scope.launch {
            if (conflictNoticeOutcome == ConflictNoticeOutcome.OPEN) {
                conflictNoticeOutcome = ConflictNoticeOutcome.DISMISSED
            }
            conflictNoticeJob?.cancel()
            conflictNoticeJob = null
        }
    }
    fun resolveConflict(conflictState: Opening.Conflict, side: ConflictSide) {
        if (state !is Opening.Conflict) return
        state = Opening.Loading
        readingState = null
        scope.launch {
            val undo = withContext(Dispatchers.IO) {
                kavita.resolveConflict(conflictState.chapterId, conflictState.conflict, side, conflictState.sections)
            }
            val chosenPage = if (side == ConflictSide.HERE) conflictState.localPage else conflictState.conflict.remotePage
            val place = conflictPositionText(resources, chosenPage, conflictState.conflict.pageCount, conflictState.sections)
            val message = resources.getString(
                if (side == ConflictSide.HERE) R.string.conflict_kept_here else R.string.conflict_used_kavita,
                place,
            )
            conflictNoticeJob?.cancel()
            conflictNoticeOutcome = ConflictNoticeOutcome.OPEN
            // Assigned before reopening so a fast failure knows the Undo window is open, and once
            // Undo is tapped the revert runs in scope where a late save cannot cancel it.
            val noticeJob = scope.launch {
                val answer = try {
                    notices.showUndoNotice(message, resources.getString(R.string.undo))
                } finally {
                    if (conflictNoticeJob === coroutineContext.job) conflictNoticeJob = null
                }
                when (answer) {
                    SnackbarResult.ActionPerformed -> {
                        conflictNoticeOutcome = ConflictNoticeOutcome.UNDONE
                        // Invalidate the in-flight reopen before waiting so it never paints the
                        // screen or releases a held turn ahead of the revert.
                        undoingConflict = true
                        openingJob?.cancel()
                        state = Opening.Loading
                        readingState = null
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                opening.turns.afterSaves { kavita.undoConflictChoice(undo) }
                                skipNextConflictCheck = false
                                round++
                            } finally {
                                undoingConflict = false
                            }
                        }
                    }
                    SnackbarResult.Dismissed -> {
                        conflictNoticeOutcome = ConflictNoticeOutcome.DISMISSED
                        state.heldTurn?.finish(kavita, opening.turns)
                    }
                }
            }
            conflictNoticeJob = noticeJob
            skipNextConflictCheck = true
            round++
        }
    }
    // Leaving the chapter, by Back, Next or the screen going away, lets its file close and its turn end.
    val owned = remember(chapterId) {
        Owned<Opening> { left ->
            when (left) {
                is Opening.Ready -> {
                    left.chapter.release()
                    kavita.finishReading(left.chapter.chapterId, left.turn, opening.turns)
                }
                is Opening.Conflict -> kavita.finishReading(left.chapterId, left.turn, opening.turns)
                is Opening.ReadyText -> {
                    left.text.release()
                    left.turn?.let { kavita.finishReading(left.text.chapterId, it, opening.turns) }
                }
                is Opening.ReadySplit -> left.text.release()
                else -> left.heldTurn?.finish(kavita, opening.turns)
            }
        }
    }
    DisposableEffect(owned) {
        onDispose { owned.close() }
    }
    LaunchedEffect(chapterId, round, undoingConflict) {
        if (undoingConflict) return@LaunchedEffect
        val thisRound = round
        val checkKavita = !skipNextConflictCheck
        skipNextConflictCheck = false
        val screen = coroutineContext.job
        openingJob = screen
        // Owned inside the work, before the result reaches the screen: leaving while it opens drops
        // the result with CancellationException, and leaving right after it never composes it.
        val opened = try {
            opening.turns.open { turnsRound ->
                openChapter(store, opening, kavita, tree, workId, readingNow ?: chapterId, turnsRound, checkKavita) { screen.isActive }.also { owned.take(thisRound, it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChapterMissingException) {
            Opening.Missing()
        } catch (e: FileTooLargeException) {
            Opening.TooLarge(e.maxBytes)
        } catch (e: ChapterDownloadException) {
            Log.e("Kamayoq", "Downloading a chapter failed", e)
            Opening.DownloadFailed()
        } catch (e: Exception) {
            Log.e("Kamayoq", "Opening a chapter failed", e)
            Opening.Failed()
        } finally {
            if (openingJob === screen) openingJob = null
        }
        if (undoingConflict) return@LaunchedEffect
        readingState = when (opened) {
            is Opening.ReadyText -> opened.readingState
            is Opening.ReadySplit -> opened.readingState
            is Opening.Ready -> opened.readingState
            else -> null
        }
        state = opened
        // Release a held turn only when the Undo notice was explicitly dismissed while reopening, never on Undo.
        if (conflictNoticeOutcome == ConflictNoticeOutcome.DISMISSED) opened.heldTurn?.finish(kavita, opening.turns)
    }
    when (val current = state) {
        // With Back: a long copy must not keep the person here.
        Opening.Loading -> ReaderMessage(stringResource(R.string.reader_opening), onBack, notices = notices)
        is Opening.Missing -> ReaderMessage(stringResource(R.string.reader_missing), onBack, notices = notices)
        is Opening.Failed -> ReaderMessage(stringResource(R.string.reader_failed), onBack, notices = notices)
        is Opening.DownloadFailed -> ReaderMessage(stringResource(R.string.reader_download_failed), onBack, notices = notices)
        Opening.FormatNotYet -> ReaderMessage(stringResource(R.string.reader_format_not_yet), onBack, notices = notices)
        is Opening.TooLarge -> ReaderMessage(stringResource(R.string.reader_too_large, current.maxBytes / (1024 * 1024)), onBack, notices = notices)
        is Opening.ReadyText -> {
            val reading = remember(current) { TextReading(current.progress, deviceId, current.marker) }
            val save = remember(current) {
                textSaving(store, opening.turns, current.round, current.text.chapterId, marker = { reading.marker }, onSaved = ::dismissConflictUndo)
            }
            // A novel is read chapter after chapter; a book's volume ends where it ends.
            val end = if (current.type == WorkType.NOVELS) {
                TextEnd.Chapter(current.next?.name) { current.next?.let { onOpenChapter(it.id) } }
            } else {
                TextEnd.Book
            }
            // A novel moves chapter by chapter from the bars too; a book's volume has no chapter beside it here.
            val novel = current.type == WorkType.NOVELS
            val at = current.order.indexOf(current.text.chapterId)
            val previous = current.order.getOrNull(at - 1).takeIf { novel }
            val offerMark = ReadingStates.offerMarkCompleted(
                readingState, current.type, current.publication,
                isLast = current.next == null,
                everyOtherRead = current.everyOtherRead,
            )
            TextReader(
                current.text.archive, current.title, reading, onSave = save, onBack = onBack, type = current.type, end = end,
                chapter = ChapterPlace(at + 1, current.order.size).takeIf { novel && at >= 0 },
                onPreviousChapter = previous?.let { { onOpenChapter(it) } },
                onNextChapter = current.next?.takeIf { novel }?.let { { onOpenChapter(it.id) } },
                chapterRows = current.rows,
                chapterId = current.text.chapterId,
                onOpenWorkChapter = onOpenChapter,
                pagesHint = !current.hintSeen,
                onPagesHintSeen = { keepHintSeen(store, opening.turns, current.round) },
                chosenFlow = current.mode,
                settings = current.settings,
                onSettings = { kept -> keepSettings(store, opening.turns, current.round, current.workId, kept) },
                onFlow = { kept -> keepMode(store, opening.turns, current.round, current.workId, kept) },
                onMarkCompleted = if (offerMark) { { markCompleted(current.round) } } else null,
                notices = notices,
            )
        }
        is Opening.ReadySplit -> {
            val ids = current.split.chapterIds
            val reading = remember(current) {
                SplitReading(
                    current.split.saved,
                    current.split.opened,
                    deviceId,
                    readFrom = readFromNow?.let(ids::indexOf)?.takeIf { it >= 0 } ?: current.split.opened,
                    counted = countedNow.map(ids::indexOf).filter { it >= 0 }.toSet(),
                )
            }
            // Earlier chapters of the same split file can be finished during this opening without reloading it.
            var everyInFileRead by remember(current) { mutableStateOf(everyEarlierInFileRead(reading, ids.size)) }
            val save = remember(current) { splitSaving(store, opening.turns, current.round, ids) }
            val session = remember(current) {
                SplitText(reading, current.split.chapters) { saves ->
                    readingNow = ids[saves.last().chapter]
                    readFromNow = ids[reading.readingFrom]
                    countedNow = ArrayList(reading.countedChapters.map(ids::get))
                    everyInFileRead = everyEarlierInFileRead(reading, ids.size)
                    save(saves)
                }
            }
            val end = TextEnd.Chapter(current.next?.name) { current.next?.let { onOpenChapter(it.id) } }
            val before = current.order.getOrNull(current.order.indexOf(ids.first()) - 1)
            val offerMark = ReadingStates.offerMarkCompleted(
                readingState, current.type, current.publication,
                isLast = current.next == null,
                everyOtherRead = current.everyOutsideRead && everyInFileRead,
            )
            TextReader(
                current.text.archive, current.title, session, onBack = onBack, type = current.type, end = end,
                chapterOf = { inFile ->
                    val id = inFile?.let(ids::getOrNull) ?: readingNow ?: ids[current.split.opened]
                    ChapterPlace(current.order.indexOf(id) + 1, current.order.size).takeIf { current.order.contains(id) }
                },
                onPreviousChapter = before?.let { { onOpenChapter(it) } },
                onNextChapter = current.next?.let { { onOpenChapter(it.id) } },
                chapterRows = current.rows,
                chapterIdOf = { inFile -> inFile?.let(ids::getOrNull) ?: readingNow ?: ids[current.split.opened] },
                onOpenWorkChapter = onOpenChapter,
                fileChapterOf = { id -> ids.indexOf(id).takeIf { it >= 0 } },
                pagesHint = !current.hintSeen,
                onPagesHintSeen = { keepHintSeen(store, opening.turns, current.round) },
                chosenFlow = current.mode,
                settings = current.settings,
                onSettings = { kept -> keepSettings(store, opening.turns, current.round, current.workId, kept) },
                onFlow = { kept -> keepMode(store, opening.turns, current.round, current.workId, kept) },
                onMarkCompleted = if (offerMark) { { markCompleted(current.round) } } else null,
                notices = notices,
            )
        }
        is Opening.Conflict -> {
            val remoteAt = remember(current.conflict.serverAt) { KavitaProgress.parseServerAt(current.conflict.serverAt) }
            val badges = remember(current) {
                ConflictComparison.compare(
                    here = ConflictPoint(at = current.localAt, place = current.localPage),
                    remote = ConflictPoint(at = remoteAt, place = current.conflict.remotePage),
                )
            }
            val herePlace = conflictPositionText(current.localPage, current.conflict.pageCount, current.sections)
            val remotePlace = conflictPositionText(current.conflict.remotePage, current.conflict.pageCount, current.sections)
            val unknownDate = stringResource(R.string.conflict_date_unknown)
            // Keep the screen empty behind the sheet so nothing of the chapter opens before a choice.
            Box(modifier = Modifier.fillMaxSize())
            ConflictSheet(
                here = ConflictOption(
                    side = ConflictSide.HERE,
                    position = herePlace,
                    date = current.localAt?.let { conflictDateText(it) } ?: unknownDate,
                    device = stringResource(R.string.conflict_device_this),
                    moreRecent = badges.moreRecent == ConflictSide.HERE,
                    furtherAhead = badges.furtherAhead == ConflictSide.HERE,
                ),
                remote = ConflictOption(
                    side = ConflictSide.REMOTE,
                    position = remotePlace,
                    date = remoteAt?.let { conflictDateText(it) } ?: unknownDate,
                    device = stringResource(R.string.conflict_device_other),
                    moreRecent = badges.moreRecent == ConflictSide.REMOTE,
                    furtherAhead = badges.furtherAhead == ConflictSide.REMOTE,
                ),
                book = current.sections,
                onConfirm = { side -> resolveConflict(current, side) },
                onDecideLater = onBack,
            )
        }
        is Opening.Ready -> {
            var noticeOpen by remember(current) { mutableStateOf(true) }
            val offerMark = ReadingStates.offerMarkCompleted(
                readingState, current.type, current.publication,
                isLast = current.next == null,
                everyOtherRead = current.everyOtherRead,
            )
            Box(modifier = Modifier.fillMaxSize()) {
                ImageReader(
                    store = store,
                    chapter = current.chapter,
                    turns = opening.turns,
                    round = current.round,
                    title = current.title,
                    nextChapterName = current.next?.name,
                    deviceId = deviceId,
                    modeSettings = current.mode,
                    place = current.place,
                    onModeSettings = { keepImageMode(store, opening.turns, current.round, workId, it) },
                    chapterRows = current.rows,
                    onOpenChapter = { id -> if (id != current.chapter.chapterId) onOpenChapter(id) },
                    chapterName = current.chapterName,
                    workTitle = current.workTitle,
                    rightToLeftHint = !current.rightToLeftHintSeen,
                    onRightToLeftHintSeen = { keepRightToLeftHintSeen(store, opening.turns, current.round) },
                    onPreviousChapter = current.before?.let { { onOpenChapter(it.id) } },
                    onNext = { current.next?.let { onOpenChapter(it.id) } },
                    onBack = onBack,
                    onMarkCompleted = if (offerMark) { { markCompleted(current.round) } } else null,
                    notices = notices,
                    onProgressSaved = ::dismissConflictUndo,
                )
                val previous = current.previous
                if (previous != null && noticeOpen) {
                    MovedNotice(
                        // At the top: the end of the chapter keeps its button and the save warning below.
                        modifier = Modifier.align(Alignment.TopCenter),
                        onGoBack = { thenReopen { store.useAlternative(workId, previous) } },
                        onClose = {
                            noticeOpen = false
                            scope.launch { withContext(Dispatchers.IO) { store.forgetAlternative(previous) } }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Saves each progress the text reader hands out for [chapterId], in the same line as the Strip's
 * saves, so leaving never drops the last place and a late save never lands on a newer opening. A
 * failed save is logged and the reading goes on. Shared with the test that kills the process.
 * [marker] gives Kavita's marker of the same place, read when the place is handed out.
 */
/** A novel's chapters for the reader's Chapters sheet; a book has none and keeps its contents. */
private fun chapterRows(store: LibraryStore, chapters: List<StoredChapter>, type: WorkType): List<ReaderChapterRow>? {
    if (type != WorkType.NOVELS) return null
    return chapters.map { chapter ->
        val progress = store.progress(chapter.id)
        val read = progress.readMark != null
        val share = (progress.position as? TextPosition)?.fraction?.value?.div(100)
        ReaderChapterRow(chapter.id, chapter.name, read, share?.takeIf { !read && it in 1..99 })
    }
}

private fun everyEarlierInFileRead(reading: SplitReading, chapterCount: Int): Boolean =
    (0 until chapterCount - 1).all { reading.progressOf(it).readMark != null }

/**
 * What the image reader's Automatic reads of a chapter: its images' sizes, the work's genre and tag
 * items from Kavita and from the archive's ComicInfo, and ComicInfo's Manga field.
 */
internal fun imageSignals(chapter: OpenedChapter, workWords: List<String>): ImageSignals = ImageSignals(
    sizes = chapter.pages.map { page ->
        val width = page.width
        val height = page.height
        if (width != null && height != null) ImageSize(width, height) else null
    },
    words = workWords + chapter.comicInfo.words,
    manga = chapter.comicInfo.manga,
)

/** A comic's chapters for the image reader's Chapters sheet, with how far a chapter begun goes. */
private fun imageChapterRows(store: LibraryStore, chapters: List<StoredChapter>): List<ReaderChapterRow> = chapters.map { chapter ->
    val progress = store.progress(chapter.id)
    val read = progress.readMark != null
    val percent = (progress.position as? StripPosition)?.let { it.page * 100 / it.totalPages }
    ReaderChapterRow(chapter.id, chapter.name, read, percent?.takeIf { !read && it in 1..99 })
}

/** The panel's settings, in the same line as the saves of the place, off the main thread. */
private fun keepSettings(store: LibraryStore, turns: OpeningTurns, round: Long, workId: String, settings: TextSettings) {
    turns.inLine(round) {
        try {
            store.saveTextSettings(workId, settings)
        } catch (e: Exception) {
            Log.e("Kamayoq", "Saving the reader's settings failed", e)
        }
    }
}

private fun keepImageMode(store: LibraryStore, turns: OpeningTurns, round: Long, workId: String, settings: ImageModeSettings) {
    turns.inLine(round) {
        try {
            store.saveImageMode(workId, settings)
        } catch (e: Exception) {
            Log.e("Kamayoq", "Saving the image reader's mode failed", e)
        }
    }
}

private fun keepRightToLeftHintSeen(store: LibraryStore, turns: OpeningTurns, round: Long) {
    turns.inLine(round) {
        try {
            store.markRightToLeftHintSeen()
        } catch (e: Exception) {
            Log.e("Kamayoq", "Saving that the hint of Pages right to left was seen failed", e)
        }
    }
}

private fun keepHintSeen(store: LibraryStore, turns: OpeningTurns, round: Long) {
    turns.inLine(round) {
        try {
            store.markPagesHintSeen()
        } catch (e: Exception) {
            Log.e("Kamayoq", "Saving that the Pages hint was seen failed", e)
        }
    }
}

private fun keepMode(store: LibraryStore, turns: OpeningTurns, round: Long, workId: String, flow: ReaderFlow) {
    turns.inLine(round) {
        try {
            store.saveTextMode(workId, flow)
        } catch (e: Exception) {
            Log.e("Kamayoq", "Saving the reader's mode failed", e)
        }
    }
}

internal fun textSaving(
    store: LibraryStore,
    turns: OpeningTurns,
    round: Long,
    chapterId: String,
    marker: () -> String? = { null },
    onSaved: () -> Unit = {},
): (ChapterProgress) -> Unit {
    val saving = ProgressSaving(store)
    return { progress ->
        val place = marker()
        turns.inLine(round) {
            val failure = saving.save(chapterId, progress, place)
            if (failure != null) Log.e("Kamayoq", "Saving the reading position failed", failure)
            else onSaved()
        }
    }
}

/**
 * The same as [textSaving] for a file read across its chapters: each move may change the reading of
 * several of them, saved in order, so the chapter being read is the last and the work reopens in it.
 */
internal fun splitSaving(
    store: LibraryStore,
    turns: OpeningTurns,
    round: Long,
    chapterIds: List<String>,
): (List<SplitReading.Saved>) -> Unit {
    val saving = ProgressSaving(store)
    return { saves ->
        turns.inLine(round) {
            for (saved in saves) {
                saving.save(chapterIds[saved.chapter], saved.progress)?.let { Log.e("Kamayoq", "Saving the reading position failed", it) }
            }
        }
    }
}

@Composable
private fun MovedNotice(modifier: Modifier, onGoBack: () -> Unit, onClose: () -> Unit) {
    Surface(modifier = modifier.fillMaxWidth().safeDrawingPadding(), tonalElevation = 3.dp) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.moved_notice), modifier = Modifier.announced())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onGoBack) { Text(stringResource(R.string.moved_go_back)) }
                TextButton(onClick = onClose) { Text(stringResource(R.string.moved_close)) }
            }
        }
    }
}

private fun failedAfterConflict(e: Exception, held: HeldTurn): Opening = when (e) {
    is ChapterMissingException -> Opening.Missing(held)
    is FileTooLargeException -> Opening.TooLarge(e.maxBytes, held)
    is ChapterDownloadException -> {
        Log.e("Kamayoq", "Downloading a chapter failed", e)
        Opening.DownloadFailed(held)
    }
    else -> {
        Log.e("Kamayoq", "Opening a chapter failed", e)
        Opening.Failed(held)
    }
}

private fun openChapter(
    store: LibraryStore,
    opening: ChapterOpening,
    kavita: KavitaSync,
    tree: Uri?,
    workId: String,
    chapterId: String,
    round: Long,
    checkKavita: Boolean = true,
    stillWanted: () -> Boolean,
): Opening {
    // The identifier kept by a recreated screen may be an edition that another one replaced.
    val (current, chapters) = store.openingOf(workId, chapterId)
    val chapter = chapters.firstOrNull { it.id == current } ?: return Opening.Missing()
    when (chapter.format) {
        ChapterFormat.EPUB -> {
            val next = chapters.getOrNull(chapters.indexOfFirst { it.id == chapter.id } + 1)
            return if (chapter.origin == LibraryStore.KAVITA) {
                openKavitaText(store, opening, kavita, tree, workId, chapter, round, checkKavita, stillWanted, next, chapters.map { it.id })
            } else {
                // The chapter after the file: in a compiled novel the ones in between are in it.
                val afterFile = chapters.dropWhile { it.path != chapter.path }.firstOrNull { it.path != chapter.path }
                openText(store, opening, tree, workId, chapter, round, stillWanted, turn = null, next = next, order = chapters.map { it.id }, afterFile = afterFile)
            }
        }
        ChapterFormat.PDF, ChapterFormat.OTHER_ARCHIVE -> return Opening.FormatNotYet
        ChapterFormat.ARCHIVE, ChapterFormat.IMAGE_FOLDER -> Unit
    }
    val turn = if (checkKavita) kavita.beforeOpening(chapter.id) else kavita.afterConflict(chapter.id)
    turn.conflict?.let { conflict ->
        val position = store.progress(chapter.id).position?.strip()
        return Opening.Conflict(
            chapter.id,
            KavitaProgress.toRemote(position, conflict.pageCount) ?: 0,
            position?.at,
            conflict,
            turn.token,
        )
    }
    val opened = try {
        opening.open(tree, chapter, stillWanted)
    } catch (e: Exception) {
        if (e is CancellationException || checkKavita) {
            // Nothing opened: the turn ends here.
            kavita.finishReading(chapter.id, turn.token, opening.turns)
            throw e
        }
        // Keep the turn held while the conflict Undo notice is up so this device's choice is not
        // sent to Kavita before Undo disappears.
        return failedAfterConflict(e, HeldTurn(chapter.id, turn.token))
    }
    try {
        // Found by path: when the file changed, the chapter read now has a new identifier.
        val index = chapters.indexOfFirst { it.path == chapter.path }
        val work = store.works().firstOrNull { it.id == workId }
        val details = store.details(workId)
        val title = listOfNotNull(work?.title, chapter.name).joinToString(" · ")
        // Only while the position is still the server's: reading here makes it this device's.
        val moved = store.progress(opened.chapterId).position?.device == KavitaProgress.DEVICE
        val previous = store.alternatives(workId)
            .firstOrNull { moved && it.reason == LibraryStore.PREVIOUS && it.chapterId == opened.chapterId }
        val rows = imageChapterRows(store, chapters)
        return Opening.Ready(
            opened, title, chapters.getOrNull(index + 1), previous, turn.token, round, store.imageMode(workId, ImageModeDetection.detect(imageSignals(opened, details.tags)).mode),
            before = chapters.getOrNull(index - 1),
            place = ChapterPlace(index + 1, chapters.size).takeIf { index >= 0 },
            rows = rows,
            chapterName = chapter.name,
            workTitle = work?.title,
            rightToLeftHintSeen = store.rightToLeftHintSeen(),
            type = work?.type ?: WorkType.COMICS,
            publication = details.publication,
            readingState = store.readingState(workId).state,
            everyOtherRead = rows.all { it.id == chapter.id || it.read },
        )
    } catch (e: Exception) {
        opened.release()
        if (e is CancellationException || checkKavita) {
            kavita.finishReading(opened.chapterId, turn.token, opening.turns)
            throw e
        }
        return failedAfterConflict(e, HeldTurn(opened.chapterId, turn.token))
    }
}

/** A book from Kavita takes a reading turn, as a CBZ chapter does: a conflict is asked before it opens. */
private fun openKavitaText(
    store: LibraryStore,
    opening: ChapterOpening,
    kavita: KavitaSync,
    tree: Uri?,
    workId: String,
    chapter: StoredChapter,
    round: Long,
    checkKavita: Boolean,
    stillWanted: () -> Boolean,
    next: StoredChapter?,
    order: List<String>,
): Opening {
    val turn = if (checkKavita) kavita.beforeOpening(chapter.id) else kavita.afterConflict(chapter.id)
    turn.conflict?.let { conflict ->
        val progress = store.progress(chapter.id)
        val position = progress.position as? TextPosition
        // The same place the sync compared: the end shows only when the end block queued it.
        val here = store.syncItem(chapter.id)?.placeHere(position, remoteHasRecord = true)
        return Opening.Conflict(chapter.id, here?.page ?: 0, position?.at, conflict, turn.token, sections = true)
    }
    return try {
        openText(store, opening, tree, workId, chapter, round, stillWanted, turn.token, next, order)
    } catch (e: Exception) {
        if (e is CancellationException || checkKavita) {
            // Nothing opened: the turn ends here.
            kavita.finishReading(chapter.id, turn.token, opening.turns)
            throw e
        }
        failedAfterConflict(e, HeldTurn(chapter.id, turn.token))
    }
}

/** [turn] is the reading turn of a Kavita book, ended when the reader leaves it; null for a local one. */
private fun openText(
    store: LibraryStore,
    opening: ChapterOpening,
    tree: Uri?,
    workId: String,
    chapter: StoredChapter,
    round: Long,
    stillWanted: () -> Boolean,
    turn: Long?,
    next: StoredChapter?,
    order: List<String>,
    afterFile: StoredChapter? = null,
): Opening {
    val text = opening.openText(tree, chapter, stillWanted)
    try {
        val stored = store.works().firstOrNull { it.id == workId }
        val work = stored?.title
        val type = stored?.type ?: WorkType.BOOKS
        val publication = store.details(workId).publication
        val readingState = store.readingState(workId).state
        // A local file to split is read across its chapters; the file itself says which they are now.
        var whole = text
        var name = chapter.name
        var nextNow = next
        if (turn == null && (chapter.tocKey.isNotEmpty() || FolderConvention.splitsByContents(chapter.path))) {
            when (val file = store.splitOpening(text.chapterId, SplitContents.of(text.archive))) {
                is SplitOpening -> {
                    val present = store.chapters(workId)
                    val rows = chapterRows(store, present, type)
                    val inFile = file.chapterIds.toSet()
                    val everyOutsideRead = rows?.all { it.id in inFile || it.read }
                        ?: present.all { it.id in inFile || store.progress(it.id).readMark != null }
                    return Opening.ReadySplit(
                        text, work ?: chapter.name, file, round, type, afterFile, order, workId, store.textSettings(workId), store.textMode(workId),
                        rows, store.pagesHintSeen(), publication, readingState, everyOutsideRead,
                    )
                }
                // A file that lost its division since the folder was read: one chapter took the
                // place of the ones it had, and the reading is that chapter's from here on, with its
                // name and the chapter after it as the work's chapters are now.
                is WholeOpening -> {
                    whole = OpenedText(file.chapterId, text.archive, text.release)
                    name = file.name
                    nextNow = file.next
                }
            }
        }
        // A loose book is a work of one volume with the same name: the name once is enough.
        val title = listOfNotNull(work, name.takeIf { it != work }).joinToString(" · ")
        val progress = store.progress(whole.chapterId)
        // The marker known for the saved place, queued here or agreed with Kavita: it opens a place
        // from Kavita, and goes with the place when the end block saves it with no move first.
        val marker = turn?.let { store.syncItem(whole.chapterId)?.knownPlace(progress.position as? TextPosition)?.marker }
        val present = store.chapters(workId)
        val rows = chapterRows(store, present, type)
        val everyOtherRead = rows?.all { it.id == whole.chapterId || it.read }
            ?: present.all { it.id == whole.chapterId || store.progress(it.id).readMark != null }
        return Opening.ReadyText(
            whole, title, progress, round, turn, marker, type, nextNow, order, workId, store.textSettings(workId), store.textMode(workId),
            rows, store.pagesHintSeen(), publication, readingState, everyOtherRead,
        )
    } catch (e: Exception) {
        text.release()
        throw e
    }
}
