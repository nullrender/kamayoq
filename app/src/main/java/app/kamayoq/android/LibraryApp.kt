package app.kamayoq.android

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.kamayoq.core.backup.BackupFormat
import app.kamayoq.core.downloads.DownloadDecision
import app.kamayoq.core.downloads.DownloadPolicy
import app.kamayoq.core.library.BaseFolder
import app.kamayoq.core.library.IgnoreReason
import app.kamayoq.core.library.IgnoredFile
import app.kamayoq.core.library.StateFilter
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.ReadingPosition
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.data.BackupExport
import app.kamayoq.data.BackupRestore
import app.kamayoq.data.BackupResult
import app.kamayoq.data.ConflictChoiceUndo
import app.kamayoq.data.HomeContent
import app.kamayoq.data.home
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.LocalFolderSummary
import app.kamayoq.data.RestoreResult
import app.kamayoq.data.StoredAlternative
import app.kamayoq.data.StoredChapter
import app.kamayoq.data.StoredWork
import app.kamayoq.data.WorkCovers
import app.kamayoq.data.kavita.KavitaDisconnectSummary
import app.kamayoq.data.kavita.StoredKavitaKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "Kamayoq"

/** A work's line in the Library; [newCount] counts its chapters new since the last visit (FEATURES, part 2). */
internal data class WorkRow(val work: StoredWork, val chapterCount: Int, val state: ReadingState? = null, val newCount: Int = 0)

private data class StoreStatus(
    val empty: Boolean,
    val kavitaAddress: String?,
    val kavitaLastSyncAt: Instant?,
    val keptWorks: Int,
)

private data class LoadedCrossChapterConflict(
    val workId: String,
    val hereChapter: StoredChapter,
    val herePosition: ReadingPosition?,
    val hereOrder: Int,
    val remote: StoredAlternative,
    val remoteOrder: Int,
)

private sealed interface ReaderConfirmState {
    data object Pending : ReaderConfirmState
    class Written(val undo: ConflictChoiceUndo) : ReaderConfirmState
    data object Applied : ReaderConfirmState
    data object Cancelled : ReaderConfirmState
}

private class ReaderConflictConfirmation(
    val job: Job,
    val state: AtomicReference<ReaderConfirmState>,
)

private fun loadCrossChapterConflict(store: LibraryStore, workId: String): LoadedCrossChapterConflict? {
    val crossing = store.openConflicts()[workId] ?: return null
    val here = store.resumeChapter(workId)?.takeIf { it.present } ?: return null
    val chapters = store.chapters(workId)
    return LoadedCrossChapterConflict(
        workId = workId,
        hereChapter = here,
        herePosition = store.progress(here.id).position,
        hereOrder = chapters.indexOfFirst { it.id == here.id }.coerceAtLeast(0),
        remote = crossing,
        remoteOrder = chapters.indexOfFirst { it.id == crossing.chapterId }.coerceAtLeast(0),
    )
}

private fun conflictUndoMessage(resources: Resources, side: ConflictSide, chosenPlace: String): String =
    resources.getString(
        if (side == ConflictSide.HERE) R.string.conflict_kept_here else R.string.conflict_used_kavita,
        chosenPlace,
    )

private suspend fun resolveCrossChapterConflict(
    store: LibraryStore,
    resources: Resources,
    conflict: LoadedCrossChapterConflict,
    side: ConflictSide,
    chosenPlace: String,
    returnToChapterId: String? = null,
): PendingConflictUndo {
    val undo = withContext(Dispatchers.IO) {
        store.resolveCrossChapterConflict(conflict.hereChapter.id, conflict.remote, side)
    }
    val chosenChapterId = if (side == ConflictSide.HERE) conflict.hereChapter.id else conflict.remote.chapterId
    return PendingConflictUndo(chosenChapterId, conflictUndoMessage(resources, side, chosenPlace), undo, returnToChapterId)
}

/**
 * The first percurso's screens: choose the folder, see its works, see a work's chapters and the
 * files the folder convention left out. The folder is read again each time the app opens.
 */
@Composable
fun LibraryApp(
    store: LibraryStore,
    folder: ChosenFolder,
    opening: ChapterOpening,
    backups: Backups,
    kavita: KavitaAccess,
    kavitaSync: KavitaSync,
    deviceId: String,
    restores: Restores,
    covers: WorkCovers? = null,
    downloadPreferences: DownloadPreferences? = null,
) {
    val scope = rememberCoroutineScope()
    var tree by remember { mutableStateOf(folder.saved()) }
    var accessLost by remember { mutableStateOf(false) }
    var accessRefused by remember { mutableStateOf(false) }
    var folderIsLibrary by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var scanFailed by remember { mutableStateOf(false) }
    var kavitaFailed by remember { mutableStateOf(false) }
    // The address of a restored server whose key must be typed again.
    var kavitaKeyFor by remember { mutableStateOf<String?>(null) }
    var kavitaConnected by remember { mutableStateOf(false) }
    var kavitaAddress by remember { mutableStateOf<String?>(null) }
    var kavitaLastSyncAt by remember { mutableStateOf<Instant?>(null) }
    var kavitaKeptWorks by remember { mutableStateOf(0) }
    var folderName by remember { mutableStateOf<String?>(null) }
    var folderBackupAt by remember { mutableStateOf<Instant?>(null) }
    var foregroundCount by remember { mutableStateOf(0) }
    var confirmingDisconnect by rememberSaveable { mutableStateOf(false) }
    var deleteWorksOnDisconnect by rememberSaveable { mutableStateOf(false) }
    var disconnectSummary by remember { mutableStateOf<KavitaDisconnectSummary?>(null) }
    var disconnectingKavita by remember { mutableStateOf(false) }
    var disconnectedOutcome by rememberSaveable { mutableStateOf<KavitaDisconnected?>(null) }
    var confirmingStopFolder by rememberSaveable { mutableStateOf(false) }
    var deleteProgressOnStopFolder by rememberSaveable { mutableStateOf(false) }
    var stopFolderSummary by remember { mutableStateOf<LocalFolderSummary?>(null) }
    var stoppingFolder by remember { mutableStateOf(false) }
    var stoppedFolderOutcome by rememberSaveable { mutableStateOf<FolderStoppedWatching?>(null) }
    // A restore is offered only while nothing is stored (docs/decisions/backup-restore-2026-11-18.md).
    var empty by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<WorkRow>?>(null) }
    val reads = remember { FreshestReads() }
    var ignored by rememberSaveable(stateSaver = IGNORED_SAVER) { mutableStateOf<List<IgnoredFile>>(emptyList()) }
    var openWorkId by rememberSaveable { mutableStateOf<String?>(null) }
    // One-shot request from Home's Continue card or strip to open the Work screen with the conflict sheet up.
    var openConflictSheet by rememberSaveable { mutableStateOf(false) }
    // Work whose cross-chapter conflict sheet was opened by tapping a disputed chapter in Home's Arrived.
    var homeConflictWorkId by rememberSaveable { mutableStateOf<String?>(null) }
    var homeConflict by remember { mutableStateOf<LoadedCrossChapterConflict?>(null) }
    // Cross-chapter conflict sheet opened when the reader moves into one of the two disputed chapters.
    var readerConflictOpen by rememberSaveable { mutableStateOf(false) }
    var readerConflict by remember { mutableStateOf<LoadedCrossChapterConflict?>(null) }
    var readerChapterCheck by remember { mutableStateOf<Job?>(null) }
    // Kept separate from readerChapterCheck so a chapter tap waits for confirmation instead of cancelling it.
    var readerConflictConfirm by remember { mutableStateOf<ReaderConflictConfirmation?>(null) }
    var pendingConflictUndo by remember { mutableStateOf<PendingConflictUndo?>(null) }
    var showIgnored by rememberSaveable { mutableStateOf(false) }
    var showKavita by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showReadingSettings by rememberSaveable { mutableStateOf(false) }
    var generalTextLook by remember { mutableStateOf(TextLookChoices.NONE) }
    var generalImageMode by remember { mutableStateOf(ImageModeChoice.AUTOMATIC) }
    // Serializes general reading default saves off the main thread in tap order.
    val readingDefaultsLock = remember { Mutex() }
    var readingDefaultsVersion by remember { mutableStateOf(0L) }
    var collapsed by rememberSaveable(stateSaver = COLLAPSED_SAVER) { mutableStateOf(emptySet<WorkType>()) }
    // Kept above the screens, so a work opened from the results comes back to them.
    var searching by rememberSaveable { mutableStateOf(false) }
    // Home is where the app opens (decision of 19/11/2026, with slice 4).
    var tab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var query by rememberSaveable { mutableStateOf("") }
    var stateFilter by rememberSaveable { mutableStateOf(StateFilter.ALL) }
    var readingChapterId by rememberSaveable { mutableStateOf<String?>(null) }
    // True while the reader shown was opened from Home: closing it goes back there.
    var readerFromHome by rememberSaveable { mutableStateOf(false) }
    var homeContent by remember { mutableStateOf<HomeContent?>(null) }
    // The works whose new chapters are open on Home, and Home's place in its list; Arrived starts folded.
    // An ArrayList, as the saved state of a rotation takes it.
    var homeOpened by rememberSaveable { mutableStateOf<List<String>>(ArrayList()) }
    val homeList = rememberLazyListState()
    // The chapters of Arrived already on the device, the works belonging to the connected Kavita, and Home's own notices.
    var homeDownloaded by remember { mutableStateOf(emptySet<String>()) }
    var homeConnectedWorks by remember { mutableStateOf(emptySet<String>()) }
    val homeNotices = remember { SnackbarHostState() }
    // When the reader last opened, in milliseconds: a change of state the app made since then is
    // told on the Work screen as the reader closes (FEATURES, part 3: always with a notice).
    var readingSince by rememberSaveable { mutableStateOf<Long?>(null) }
    // Saved across rotation while the reader is open from Home, so an automatic state change is
    // still told once the reader closes back on Home (FEATURES, part 3).
    var homeReadingWork by rememberSaveable { mutableStateOf<String?>(null) }
    var homeReadingSince by rememberSaveable { mutableStateOf<Long?>(null) }
    // Raised when the reader closes, so the work's chapters show the new progress.
    var progressVersion by remember { mutableStateOf(0) }
    // Kept here, above the screens: a screen that leaves takes its list position with it, and Back
    // must find it again (AGENTS.md).
    val libraryList = rememberLazyListState()
    // Where the list was before a search: the results move it, and closing the search brings it back.
    var listIndexBefore by rememberSaveable { mutableStateOf(0) }
    var listOffsetBefore by rememberSaveable { mutableStateOf(0) }
    var listToRestore by remember { mutableStateOf(false) }
    val chapterList = rememberSaveable(openWorkId, saver = LazyListState.Saver) { LazyListState() }
    // The chapters new at the visit of the Work screen shown now, by id, with when each arrived. Kept
    // while the work stays open, so they still say "new" on the way back from the reader.
    var news by rememberSaveable(stateSaver = NEWS_SAVER) { mutableStateOf(WorkNews.NONE) }
    // The visit being written. It outlives a Back pressed at once, and the lists read after it wait
    // for it: read before, Home and the Library would still show what the visit took away.
    var visitWrite by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    // Falls back to device preferences when callers such as tests omit the Application instance.
    val downloads = remember(downloadPreferences, context) {
        downloadPreferences ?: DownloadPreferences(context.applicationContext)
    }
    var downloadWifiOnly by remember(downloads) { mutableStateOf(downloads.wifiOnly()) }

    fun saveGeneralTextLook(look: TextLookChoices) {
        readingDefaultsVersion++
        generalTextLook = look
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            readingDefaultsLock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        store.saveGeneralTextLook(look)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Saving the general text reader defaults failed", e)
                    }
                }
            }
        }
    }

    fun saveGeneralImageMode(mode: ImageModeChoice) {
        readingDefaultsVersion++
        generalImageMode = mode
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            readingDefaultsLock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        store.saveGeneralImageMode(mode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Saving the general image reader defaults failed", e)
                    }
                }
            }
        }
    }

    fun backUp(current: Uri) {
        // The app's context: the backup may outlive this screen.
        val app = context.applicationContext
        backups.start {
            val (place, result) = try {
                withContext(Dispatchers.IO) {
                    // The name first: once a backup is written, nothing after it may fail.
                    val place = folder.name(current)
                    place to BackupExport(store, BackupsFolder(app, folder, current))
                        .run(appVersion(app), Instant.now(), ZoneId.systemDefault())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The folder's name or the database could not be read, or a backup that did not
                // match could not be deleted.
                null to BackupResult.WriteFailed(e)
            }
            if (result is BackupResult.WriteFailed) Log.e(TAG, "Writing the backup failed", result.cause)
            place to result
        }
    }

    // Every list read from the store goes through these two: reads that end out of order would
    // otherwise leave an older list on screen (FreshestReads).
    fun readRows() = reads.begin() to loadRows(store)
    fun show(read: Pair<Long, List<WorkRow>>) {
        if (reads.accept(read.first)) rows = read.second
    }

    suspend fun refresh(current: Uri) {
        // A reading that ends after a newer one started changes nothing, on screen or in the store.
        val round = folder.readings.incrementAndGet()
        val latest = { folder.readings.get() == round }
        scanning = true
        scanFailed = false
        try {
            val (left, loaded) = withContext(Dispatchers.IO) {
                // A folder no longer chosen keeps its works and progress, out of the list (rule E1).
                store.keepOnlyFolder(current.toString(), latest)
                val left = LibraryScan.run(folder, current, store, latest) { opening.contents(current, it) }
                left to readRows()
            }
            if (!latest()) return
            ignored = left
            show(loaded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Reading the chosen folder failed", e)
            if (latest()) {
                // The folder just left is already out of the store: a list kept from before would
                // show works that open empty. Said after the list is read again, so the message
                // never sits next to that list.
                show(withContext(Dispatchers.IO) { readRows() })
                scanFailed = true
            }
        } finally {
            if (latest()) scanning = false
        }
    }

    // The works stay as the last reading that worked: a server out of reach takes nothing away.
    suspend fun importKavita() {
        kavitaFailed = false
        try {
            val waiting = withContext(Dispatchers.IO) { kavitaSync.waitingForKey() }
            kavitaKeyFor = waiting
            // Nothing can be read without the key: the Library asks for it instead of saying Kavita failed.
            if (waiting != null) return
            show(withContext(Dispatchers.IO) {
                kavitaSync.importNow()
                readRows()
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Reading Kavita failed", e)
            // A read that failed right before disconnecting must not leave an error banner behind.
            if (withContext(Dispatchers.IO) { store.kavitaServer() != null }) kavitaFailed = true
        }
    }

    fun disconnectKavita(deleteWorks: Boolean) {
        if (disconnectingKavita) return
        disconnectingKavita = true
        scope.launch {
            try {
                val (loaded, isEmptyNow, keptWorks) = withContext(Dispatchers.IO) {
                    kavitaSync.disconnect(deleteWorks)
                    Triple(readRows(), store.isEmpty(), store.disconnectedKavitaWorkCount())
                }
                kavita.keyDraft.value = ""
                kavita.addressDraft.value = ""
                kavitaConnected = false
                kavitaAddress = null
                kavitaLastSyncAt = null
                kavitaKeptWorks = keptWorks
                kavitaFailed = false
                kavitaKeyFor = null
                confirmingDisconnect = false
                deleteWorksOnDisconnect = false
                disconnectSummary = null
                disconnectedOutcome = if (deleteWorks) KavitaDisconnected.DELETED else KavitaDisconnected.KEPT
                empty = isEmptyNow
                show(loaded)
            } finally {
                disconnectingKavita = false
            }
        }
    }

    fun stopWatchingFolder(deleteProgress: Boolean) {
        if (stoppingFolder) return
        stoppingFolder = true
        val current = tree
        // Invalidate any folder reading already running so it writes nothing on top of this stop.
        folder.readings.incrementAndGet()
        scope.launch {
            try {
                val (loaded, isEmptyNow) = withContext(Dispatchers.IO) {
                    val watched = current ?: folder.saved()
                    // Commit the store change before releasing the folder permission so a database
                    // error never leaves the folder forgotten with its works still present.
                    store.stopWatchingFolder(deleteProgress, source = watched?.toString())
                    folder.forget()
                    readRows() to store.isEmpty()
                }
                tree = null
                accessLost = false
                accessRefused = false
                folderIsLibrary = false
                scanning = false
                scanFailed = false
                ignored = emptyList()
                folderName = null
                folderBackupAt = null
                confirmingStopFolder = false
                deleteProgressOnStopFolder = false
                stopFolderSummary = null
                stoppedFolderOutcome = if (deleteProgress) FolderStoppedWatching.DELETED else FolderStoppedWatching.KEPT
                empty = isEmptyNow
                show(loaded)
            } finally {
                stoppingFolder = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { chosen ->
        if (chosen != null) {
            scope.launch {
                // A person may pick the Library folder itself; saving it would create an empty Library/Library inside it.
                val wrongLevel = try {
                    withContext(Dispatchers.IO) {
                        BaseFolder.looksLikeLibrary(
                            folder.name(chosen),
                            folder.children(chosen, folder.rootId(chosen)),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Checking whether the chosen folder is Library failed", e)
                    false
                }
                if (wrongLevel) {
                    accessRefused = false
                    folderIsLibrary = true
                    return@launch
                }
                try {
                    folder.choose(chosen)
                } catch (e: SecurityException) {
                    // This used to close the app.
                    Log.e(TAG, "Android kept no access to the chosen folder", e)
                    folderIsLibrary = false
                    accessRefused = true
                    return@launch
                }
                if (chosen != tree) {
                    folderName = null
                    folderBackupAt = null
                }
                tree = chosen
                accessLost = false
                accessRefused = false
                folderIsLibrary = false
                stoppedFolderOutcome = null
                refresh(chosen)
            }
        }
    }

    // Any type: a backup copied by cable or a cloud drive may not come as JSON, and the content decides (choice 10).
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file == null) return@rememberLauncherForActivityResult
        val resolver = context.applicationContext.contentResolver
        restores.open {
            withContext(Dispatchers.IO) {
                BackupRestore(store).open { resolver.openInputStream(file) ?: throw IOException("No input for $file") }
            }
        }
    }

    val restoreResult = restores.result
    // A sync may finish after the screen that asked for it is gone, and it changes what any screen shows.
    val kavitaChanges by kavitaSync.changes.collectAsState()
    // Any change to the works may end the empty app, or begin it: a restore whose works are all
    // out of the list and a Kavita server connected change no row.
    LaunchedEffect(rows, restoreResult, showKavita, kavitaChanges, tab) {
        val status = withContext(Dispatchers.IO) {
            val server = store.kavitaServer()
            StoreStatus(
                empty = store.isEmpty(),
                kavitaAddress = server?.address,
                kavitaLastSyncAt = if (server != null) kavitaSync.lastSyncAt() else null,
                keptWorks = store.disconnectedKavitaWorkCount(),
            )
        }
        empty = status.empty
        kavitaConnected = status.kavitaAddress != null
        kavitaAddress = status.kavitaAddress
        kavitaLastSyncAt = status.kavitaLastSyncAt
        kavitaKeptWorks = status.keptWorks
        if (status.kavitaAddress != null) disconnectedOutcome = null
    }
    // Folder display name and Backups listing stay off the main thread and never create subfolders.
    // backups.lastWrittenAt only triggers a fresh listing after a write; the shown date comes from Backups/.
    LaunchedEffect(tab, tree, accessLost, accessRefused, backups.lastWrittenAt, foregroundCount) {
        val current = tree
        if (current == null || accessLost || accessRefused) {
            folderName = null
            folderBackupAt = null
            return@LaunchedEffect
        }
        if (tab != AppTab.SETTINGS) return@LaunchedEffect
        val (name, latestBackup) = withContext(Dispatchers.IO) {
            val displayName = try {
                folder.name(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reading the chosen folder's name failed", e)
                null
            }
            val latest = try {
                BackupFormat.latestBackup(folder.backupEntries(current), ZoneId.systemDefault())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Listing backups in the chosen folder failed", e)
                null
            }
            displayName to latest
        }
        folderName = name
        folderBackupAt = latestBackup
    }
    LaunchedEffect(tab, readingChapterId, restoreResult, foregroundCount) {
        if (tab != AppTab.SETTINGS) return@LaunchedEffect
        val versionAtStart = readingDefaultsVersion
        opening.turns.waitForSaves()
        val (loadedText, loadedImage) = readingDefaultsLock.withLock {
            withContext(Dispatchers.IO) {
                store.generalTextLook() to store.generalImageMode()
            }
        }
        // Only apply if no edit happened in Settings while reading from the store.
        if (readingDefaultsVersion == versionAtStart) {
            generalTextLook = loadedText
            generalImageMode = loadedImage
        }
    }
    LaunchedEffect(confirmingDisconnect) {
        if (confirmingDisconnect && disconnectSummary == null) {
            val summary = withContext(Dispatchers.IO) { kavitaSync.disconnectSummary() }
            if (confirmingDisconnect) disconnectSummary = summary
        }
    }
    LaunchedEffect(confirmingStopFolder, tree) {
        val current = tree
        if (confirmingStopFolder && current == null) {
            // A screen recreated after stopWatchingFolder already forgot the folder must not reopen its dialog.
            confirmingStopFolder = false
            deleteProgressOnStopFolder = false
            stopFolderSummary = null
            return@LaunchedEffect
        }
        if (confirmingStopFolder && stopFolderSummary == null && current != null) {
            val summary = withContext(Dispatchers.IO) { store.localFolderSummary(current.toString()) }
            if (confirmingStopFolder) stopFolderSummary = summary
        }
    }

    LaunchedEffect(restoreResult) {
        when (val taken = restores.takeResult()) {
            is RestoreResult.Failed -> Log.e(TAG, "Restoring the backup failed", taken.cause)
            is RestoreResult.Unreadable -> Log.e(TAG, "The backup picked could not be read as one", taken.cause)
            is RestoreResult.ReadFailed -> Log.e(TAG, "Reading the backup picked failed", taken.cause)
            is RestoreResult.Restored -> {
                show(withContext(Dispatchers.IO) { readRows() })
                importKavita()
                // A folder already chosen is read again at once: its works meet the restored ones by path.
                tree?.let { if (folder.canRead(it)) refresh(it) }
            }
            RestoreResult.NotEmpty, null -> Unit
        }
    }

    LaunchedEffect(Unit) {
        val stored = withContext(Dispatchers.IO) {
            opening.clearLeftovers()
            readRows()
        }
        // The reading of the folder runs at the same time and may have ended first, with fresher works.
        show(stored)
    }

    // At every return, not only when the screen is made: Back only sends the app to the background
    // since Android 12, and the product design wants the folder read each time the app opens.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        foregroundCount++
        scope.launch { importKavita() }
        if (stoppingFolder) return@LifecycleEventEffect
        val saved = tree ?: return@LifecycleEventEffect
        if (folder.canRead(saved)) scope.launch { refresh(saved) } else accessLost = true
    }

    // A state chosen on the Work screen, or changed by reading, shows in the Library's chips on return.
    LaunchedEffect(openWorkId) {
        if (openWorkId == null && rows != null) {
            visitWrite?.join()
            // The reader opened from Home closes into the Library's reading too: after its last saves.
            opening.turns.waitForSaves()
            show(withContext(Dispatchers.IO) { readRows() })
        }
    }

    LaunchedEffect(kavitaChanges) {
        if (kavitaChanges > 0) {
            show(withContext(Dispatchers.IO) { readRows() })
            progressVersion++
        }
    }

    // Opening a work's page is the visit that makes its new chapters ordinary unread ones; the
    // reader opened from elsewhere is not (FEATURES, part 2).
    val visiting = openWorkId?.takeIf { readingChapterId == null }
    LaunchedEffect(visiting) {
        val id = visiting ?: return@LaunchedEffect
        if (news.workId == id) return@LaunchedEffect
        val write = scope.async(Dispatchers.IO) { store.visitWork(id, Instant.now()) }
        visitWrite = write
        news = WorkNews(id, write.await())
    }
    LaunchedEffect(openWorkId) {
        if (openWorkId == null) {
            news = WorkNews.NONE
            // A change made after the work is left was not made while its reader was open.
            readingSince = null
            openConflictSheet = false
        }
    }

    // Read again whenever Home shows: what any other screen did may change it, and a download that ends.
    val downloadsNow by kavitaSync.downloads.collectAsState()
    LaunchedEffect(tab, rows, openWorkId, readingChapterId, progressVersion, downloadsNow, kavitaConnected) {
        if (tab != AppTab.HOME || openWorkId != null) return@LaunchedEffect
        visitWrite?.join()
        // The reader's last saves wait in their turn: read before them, Home would show the place before.
        opening.turns.waitForSaves()
        val (content, there, connected) = withContext(Dispatchers.IO) {
            val read = store.home()
            val downloaded = read.arrived.flatMap { it.chapters }.map { it.chapter }.filter(kavitaSync::isDownloaded).map { it.id }.toSet()
            Triple(read, downloaded, store.connectedKavitaWorkIds())
        }
        homeContent = content
        homeDownloaded = there
        homeConnectedWorks = connected
    }
    val homeResources = LocalResources.current
    LaunchedEffect(homeConflictWorkId, progressVersion, tab, openWorkId) {
        val id = homeConflictWorkId
        if (id == null || tab != AppTab.HOME || openWorkId != null) {
            homeConflictWorkId = null
            homeConflict = null
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) { loadCrossChapterConflict(store, id) }
        if (loaded == null) {
            homeConflictWorkId = null
            homeConflict = null
        } else {
            homeConflict = loaded
        }
    }
    LaunchedEffect(readerConflictOpen, openWorkId, readingChapterId) {
        val id = openWorkId
        if (!readerConflictOpen || id == null || readingChapterId == null) {
            readerConflictOpen = false
            readerConflict = null
            return@LaunchedEffect
        }
        if (readerConflict?.workId == id) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { loadCrossChapterConflict(store, id) }
        if (loaded == null) {
            readerConflictOpen = false
            readerConflict = null
        } else {
            readerConflict = loaded
        }
    }
    LaunchedEffect(tab, openWorkId, readingChapterId) {
        if (tab != AppTab.HOME || openWorkId != null || readingChapterId != null) return@LaunchedEffect
        val work = homeReadingWork ?: return@LaunchedEffect
        val since = homeReadingSince ?: return@LaunchedEffect
        opening.turns.waitForSaves()
        val loaded = withContext(Dispatchers.IO) { store.readingState(work) }
        homeReadingWork = null
        homeReadingSince = null
        val change = loaded.automatic
        if (change != null && change.at.toEpochMilli() >= since) {
            // Launched on the screen's scope so a navigation or state change does not cancel the notice.
            scope.launch {
                val message = homeResources.getString(R.string.state_auto_notice, homeResources.getString(stateName(loaded.state)))
                val answer = homeNotices.showUndoNotice(message, homeResources.getString(R.string.undo))
                if (answer == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { store.undoAutomatic(work, change) }
                    progressVersion++
                    show(withContext(Dispatchers.IO) { readRows() })
                }
            }
        }
    }
    // A marking said with Undo, as on the Work screen. The Library's rows count the new chapters and
    // show the state, which a marking may change by itself: they are read again too.
    fun markFromHome(work: String, chapter: String) {
        scope.launch {
            val change = withContext(Dispatchers.IO) { store.markRead(work, listOf(chapter), Instant.now()) }
            progressVersion++
            if (change.changed == 0) return@launch
            show(withContext(Dispatchers.IO) { readRows() })
            val answer = homeNotices.showUndoNotice(
                homeResources.getQuantityString(R.plurals.marked_read, change.changed, change.changed),
                homeResources.getString(R.string.undo),
            )
            if (answer == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) { store.undoMarks(change) }
                progressVersion++
                show(withContext(Dispatchers.IO) { readRows() })
            }
        }
    }
    fun downloadFromHome(work: String, chapter: StoredChapter) {
        scope.launch {
            if (DownloadPolicy.check(downloadWifiOnly, currentDownloadNetwork(context)) == DownloadDecision.WIFI_REQUIRED) {
                homeNotices.currentSnackbarData?.dismiss()
                homeNotices.showSnackbar(homeResources.getString(R.string.download_wifi_only_blocked), duration = SnackbarDuration.Long)
                return@launch
            }
            val (count, here) = withContext(Dispatchers.IO) { kavitaSync.download(work, listOf(chapter)) to kavitaSync.isDownloaded(chapter) }
            homeNotices.currentSnackbarData?.dismiss()
            homeNotices.showSnackbar(homeDownloadNotice(homeResources, count, here), duration = SnackbarDuration.Long)
        }
    }

    val workId = openWorkId
    val chapterId = readingChapterId
    val currentTree = tree
    when {
        workId != null && chapterId != null -> {
            val close: () -> Unit = {
                readerChapterCheck?.cancel()
                readerChapterCheck = null
                val confirm = readerConflictConfirm
                readerConflictConfirm = null
                confirm?.job?.cancel()
                val undoToRevert = (confirm?.state?.getAndSet(ReaderConfirmState.Cancelled) as? ReaderConfirmState.Written)?.undo
                    ?: pendingConflictUndo?.takeIf { it.returnToChapterId != null }?.undo
                if (undoToRevert != null) {
                    // Enqueue inside OpeningTurns ahead of finishReading() and waitForSaves() below so
                    // closing never reads or syncs a choice whose Undo notice was never shown.
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        opening.turns.afterSaves(invalidateRounds = false) {
                            store.undoConflictChoice(undoToRevert)
                        }
                    }
                }
                readerConflictOpen = false
                readerConflict = null
                pendingConflictUndo = null
                readingChapterId = null
                // The reader opened from Home goes back to Home, not to the Work screen (FEATURES, part 1).
                if (readerFromHome) {
                    readerFromHome = false
                    openWorkId = null
                }
                // The Work screen reads the chapters again on this; after the reader's last saves.
                scope.launch {
                    opening.turns.waitForSaves()
                    progressVersion++
                }
            }
            val activeReaderConflict = readerConflict?.takeIf { readerConflictOpen && it.workId == workId }
            val dismissReaderConflict: () -> Unit = {
                readerConflictOpen = false
                readerConflict = null
            }
            BackHandler(onBack = close)
            ReaderHost(
                store = store,
                opening = opening,
                kavita = kavitaSync,
                tree = currentTree,
                deviceId = deviceId,
                workId = workId,
                chapterId = chapterId,
                onOpenChapter = { requested ->
                    readerChapterCheck?.cancel()
                    val confirm = readerConflictConfirm
                    readerChapterCheck = scope.launch {
                        if (confirm != null) {
                            confirm.job.join()
                            if (confirm.state.get() === ReaderConfirmState.Applied) return@launch
                        }
                        opening.turns.waitForSaves()
                        val loaded = withContext(Dispatchers.IO) { loadCrossChapterConflict(store, workId) }
                        if (openWorkId != workId || readingChapterId != chapterId) return@launch
                        if (loaded != null && (requested == loaded.hereChapter.id || requested == loaded.remote.chapterId)) {
                            readerConflict = loaded
                            readerConflictOpen = true
                        } else {
                            pendingConflictUndo = null
                            readerConflictOpen = false
                            readerConflict = null
                            readingChapterId = requested
                        }
                    }
                },
                onBack = close,
                initialConflictUndo = pendingConflictUndo,
                onConsumeConflictUndo = { pendingConflictUndo = null },
                onReturnToChapter = { target ->
                    readerChapterCheck?.cancel()
                    readerChapterCheck = null
                    readerConflictOpen = false
                    readerConflict = null
                    pendingConflictUndo = null
                    readingChapterId = target
                },
            )
            if (activeReaderConflict != null) {
                CrossChapterConflictSheet(
                    hereChapter = activeReaderConflict.hereChapter,
                    herePosition = activeReaderConflict.herePosition,
                    hereOrder = activeReaderConflict.hereOrder,
                    remote = activeReaderConflict.remote,
                    remoteOrder = activeReaderConflict.remoteOrder,
                    onConfirm = { side, chosenPlace ->
                        readerChapterCheck?.cancel()
                        dismissReaderConflict()
                        val chosenChapterId =
                            if (side == ConflictSide.HERE) activeReaderConflict.hereChapter.id else activeReaderConflict.remote.chapterId
                        val message = conflictUndoMessage(homeResources, side, chosenPlace)
                        val state = AtomicReference<ReaderConfirmState>(ReaderConfirmState.Pending)
                        // Write and mid-write revert share the OpeningTurns mutex so close() and
                        // KavitaSync.finishReading() never observe an intermediate chosen state. The
                        // write keeps the open chapter's round: pages read while it waits are real
                        // reading and must land, even when the choice is cancelled or undone.
                        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            val confirmJob = coroutineContext.job
                            try {
                                withContext(NonCancellable) {
                                    val written = opening.turns.afterSaves(invalidateRounds = false) {
                                        if (!confirmJob.isActive || state.get() === ReaderConfirmState.Cancelled) {
                                            return@afterSaves null
                                        }
                                        val undo = store.resolveCrossChapterConflict(
                                            activeReaderConflict.hereChapter.id,
                                            activeReaderConflict.remote,
                                            side,
                                        )
                                        val record = ReaderConfirmState.Written(undo)
                                        if (!confirmJob.isActive || !state.compareAndSet(ReaderConfirmState.Pending, record)) {
                                            store.undoConflictChoice(undo)
                                            return@afterSaves null
                                        }
                                        record
                                    } ?: return@withContext
                                    if (confirmJob.isActive && openWorkId == workId && readingChapterId == chapterId &&
                                        state.compareAndSet(written, ReaderConfirmState.Applied)
                                    ) {
                                        pendingConflictUndo = PendingConflictUndo(
                                            chosenChapterId,
                                            message,
                                            written.undo,
                                            returnToChapterId = chapterId,
                                        )
                                        readingChapterId = chosenChapterId
                                    } else if (state.getAndSet(ReaderConfirmState.Cancelled) === written) {
                                        opening.turns.afterSaves(invalidateRounds = false) {
                                            store.undoConflictChoice(written.undo)
                                        }
                                        progressVersion++
                                    }
                                }
                            } finally {
                                if (readerConflictConfirm?.job === confirmJob) readerConflictConfirm = null
                            }
                        }
                        if (job.isActive) readerConflictConfirm = ReaderConflictConfirmation(job, state)
                    },
                    onDecideLater = dismissReaderConflict,
                )
            }
        }
        workId != null -> {
            BackHandler {
                openWorkId = null
                openConflictSheet = false
            }
            WorkScreen(
                store = store,
                covers = covers,
                kavitaSync = kavitaSync,
                workId = workId,
                listState = chapterList,
                progressVersion = progressVersion,
                news = news.chapters.takeIf { news.workId == workId }.orEmpty(),
                readingSince = readingSince,
                onNoticed = { readingSince = null },
                onOpenChapter = {
                    pendingConflictUndo = null
                    readingSince = System.currentTimeMillis()
                    readingChapterId = it
                },
                onBack = {
                    openWorkId = null
                    openConflictSheet = false
                },
                waitForSaves = { opening.turns.waitForSaves() },
                downloadWifiOnly = downloadWifiOnly,
                openConflict = openConflictSheet,
                onConflictOpened = { openConflictSheet = false },
                onOpenChapterAfterConflict = { chapter, undo ->
                    pendingConflictUndo = undo
                    readingSince = System.currentTimeMillis()
                    readingChapterId = chapter
                },
            )
        }
        showIgnored -> {
            BackHandler { showIgnored = false }
            IgnoredScreen(ignored, onBack = { showIgnored = false })
        }
        showAbout -> {
            BackHandler { showAbout = false }
            val version = remember(context) { appVersion(context) }
            AboutScreen(
                versionName = version,
                onBack = { showAbout = false },
            )
        }
        showReadingSettings -> {
            ReadingSettingsScreen(
                textLook = generalTextLook,
                onTextLookChange = { saveGeneralTextLook(it) },
                imageMode = generalImageMode,
                onImageModeChange = { saveGeneralImageMode(it) },
                systemDark = isSystemInDarkTheme(),
                onBack = { showReadingSettings = false },
            )
        }
        showKavita -> {
            val closeKavita: () -> Unit = {
                kavita.keyDraft.value = ""
                kavita.addressDraft.value = ""
                showKavita = false
                // A key saved there ends the request for it, and the restored works can be read now.
                scope.launch { importKavita() }
            }
            BackHandler(onBack = closeKavita)
            // Off the main thread: the Android docs warn that Keystore calls may take a while.
            // The address comes from the same file as the key: the two were saved as one pair.
            val saved by produceState<Pair<StoredKavitaKey, String>?>(null) {
                val stored = withContext(Dispatchers.IO) {
                    val (key, address) = kavita.savedForm()
                    // After a restore nothing is saved yet: the address is the restored server's, and
                    // only the key is asked again (choice 12).
                    key to address.ifEmpty { store.kavitaServer()?.address.orEmpty() }
                }
                // Filled as a pair, and only when nothing was typed: half of one with half of another
                // would send a key to an address it was not made for.
                val (key, address) = stored
                if (kavita.keyDraft.value.isEmpty() && kavita.addressDraft.value.isEmpty()) {
                    kavita.addressDraft.value = address
                    if (key is StoredKavitaKey.Present) kavita.keyDraft.value = key.key
                }
                value = stored
            }
            saved?.let { (storedKey, address) ->
                KavitaScreen(
                    initialAddress = address,
                    storedKey = storedKey,
                    connect = { address, key -> withContext(Dispatchers.IO) { kavitaSync.connect(address, key) } },
                    onBack = closeKavita,
                    keyDraft = kavita.keyDraft,
                    libraries = kavitaSync,
                    addressDraft = kavita.addressDraft,
                )
            }
        }
        else -> {
            val dismissDisconnectKavita: () -> Unit = {
                confirmingDisconnect = false
                deleteWorksOnDisconnect = false
                disconnectSummary = null
            }
            val dismissStopWatchingFolder: () -> Unit = {
                confirmingStopFolder = false
                deleteProgressOnStopFolder = false
                stopFolderSummary = null
            }
            // Back from the Library or Settings goes to Home, the place the app opens on.
            BackHandler(enabled = tab != AppTab.HOME) { tab = AppTab.HOME }
            // Back closes the search first, as it closes a sheet (AGENTS.md).
            BackHandler(enabled = tab == AppTab.LIBRARY && searching) {
                searching = false
                query = ""
                listToRestore = true
            }
            // Back closes an open confirmation in Settings first, keeping Settings open (AGENTS.md).
            BackHandler(enabled = tab == AppTab.SETTINGS && confirmingDisconnect) {
                if (!disconnectingKavita) dismissDisconnectKavita()
            }
            BackHandler(enabled = tab == AppTab.SETTINGS && confirmingStopFolder) {
                if (!stoppingFolder) dismissStopWatchingFolder()
            }
            // After the screen has the whole list again, not before: scrolling the list of results
            // would stop at its last one.
            LaunchedEffect(searching) {
                if (!searching && listToRestore) {
                    listToRestore = false
                    libraryList.scrollToItem(listIndexBefore, listOffsetBefore)
                }
            }
            val folderReadable = tree != null && !accessLost && !accessRefused
            // The content ends above the bar instead of passing under it: on a short screen the
            // bar would cover a work, and a tap meant for the work would reach the bar.
            Column(modifier = Modifier.fillMaxSize()) {
                // The bar takes the navigation bar's inset; the screens above it must not add it again.
                Box(modifier = Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                    when (tab) {
                        // The empty app shows its ways in here too; what they lead to happens in the
                        // Library, where the folder is read and a restore is confirmed.
                        AppTab.HOME -> HomeScreen(
                            firstOpening = empty && tree == null,
                            restoreBusy = restores.reading || restores.restoring,
                            onChooseFolder = {
                                tab = AppTab.LIBRARY
                                picker.launch(null)
                            },
                            onOpenKavita = { showKavita = true },
                            onPickBackup = {
                                tab = AppTab.LIBRARY
                                backupPicker.launch(arrayOf("*/*"))
                            },
                            content = homeContent,
                            hasWorks = rows?.isNotEmpty(),
                            canRestore = empty,
                            onOpenLibrary = { tab = AppTab.LIBRARY },
                            onOpenWork = {
                                openConflictSheet = false
                                openWorkId = it
                            },
                            onOpenConflict = {
                                openConflictSheet = true
                                openWorkId = it
                            },
                            onOpenArrivedConflict = { homeConflictWorkId = it },
                            onRead = { work, chapter ->
                                pendingConflictUndo = null
                                openConflictSheet = false
                                readerFromHome = true
                                homeReadingWork = work
                                homeReadingSince = System.currentTimeMillis()
                                openWorkId = work
                                readingChapterId = chapter
                            },
                            downloaded = homeDownloaded,
                            canDownload = { it.workId in homeConnectedWorks && kavitaSync.canDownload(it) },
                            onMarkRead = ::markFromHome,
                            onDownload = ::downloadFromHome,
                            notices = homeNotices,
                            opened = homeOpened,
                            onOpenedChange = { homeOpened = ArrayList(it) },
                            listState = homeList,
                        )
                        AppTab.SETTINGS -> {
                            SettingsScreen(
                                hasFolder = tree != null,
                                folderReadable = folderReadable,
                                backingUp = backups.running,
                                backupResult = backups.result,
                                backupPlace = backups.place,
                                onChooseFolder = { picker.launch(null) },
                                onOpenKavita = { showKavita = true },
                                onBackUp = { currentTree?.let(::backUp) },
                                kavitaConnected = kavitaConnected,
                                disconnectingKavita = disconnectingKavita,
                                disconnectedOutcome = disconnectedOutcome,
                                disconnectSummary = disconnectSummary.takeIf { confirmingDisconnect },
                                deleteWorksOnDisconnect = deleteWorksOnDisconnect,
                                onAskDisconnectKavita = {
                                    if (!disconnectingKavita) {
                                        deleteWorksOnDisconnect = false
                                        disconnectSummary = null
                                        confirmingDisconnect = true
                                    }
                                },
                                onDeleteWorksChange = { deleteWorksOnDisconnect = it },
                                onConfirmDisconnectKavita = { disconnectKavita(deleteWorksOnDisconnect) },
                                onDismissDisconnectKavita = dismissDisconnectKavita,
                                folderName = folderName,
                                folderAccessLost = accessLost,
                                folderAccessRefused = accessRefused,
                                folderIsLibrary = folderIsLibrary,
                                kavitaAddress = kavitaAddress,
                                kavitaLastSyncAt = kavitaLastSyncAt,
                                kavitaKeptWorks = kavitaKeptWorks,
                                lastBackupAt = folderBackupAt,
                                onOpenAbout = { showAbout = true },
                                downloadWifiOnly = downloadWifiOnly,
                                onDownloadWifiOnlyChange = { enabled ->
                                    downloads.setWifiOnly(enabled)
                                    downloadWifiOnly = enabled
                                },
                                stoppingFolder = stoppingFolder,
                                stoppedFolderOutcome = stoppedFolderOutcome,
                                stopFolderSummary = stopFolderSummary.takeIf { confirmingStopFolder },
                                deleteProgressOnStopFolder = deleteProgressOnStopFolder,
                                onAskStopWatchingFolder = {
                                    if (!stoppingFolder) {
                                        deleteProgressOnStopFolder = false
                                        stopFolderSummary = null
                                        confirmingStopFolder = true
                                    }
                                },
                                onDeleteProgressOnStopFolderChange = { deleteProgressOnStopFolder = it },
                                onConfirmStopWatchingFolder = { stopWatchingFolder(deleteProgressOnStopFolder) },
                                onDismissStopWatchingFolder = dismissStopWatchingFolder,
                                textLook = generalTextLook,
                                imageMode = generalImageMode,
                                onOpenReadingSettings = { showReadingSettings = true },
                            )
                        }
                        AppTab.LIBRARY -> LibraryScreen(
                            rows = rows,
                            ignoredCount = ignored.size,
                            hasFolder = tree != null,
                            accessLost = accessLost,
                            accessRefused = accessRefused,
                            folderIsLibrary = folderIsLibrary,
                            scanning = scanning,
                            scanFailed = scanFailed,
                            kavitaFailed = kavitaFailed,
                            kavitaKeyFor = kavitaKeyFor,
                            canRestore = empty,
                            restores = restores,
                            listState = libraryList,
                            collapsed = collapsed,
                            onToggleSection = { type -> collapsed = if (type in collapsed) collapsed - type else collapsed + type },
                            onPickBackup = { backupPicker.launch(arrayOf("*/*")) },
                            onConfirmRestore = { restores.confirm { backup -> withContext(Dispatchers.IO) { BackupRestore(store).apply(backup) } } },
                            onChooseFolder = { picker.launch(null) },
                            onOpenWork = {
                                openConflictSheet = false
                                openWorkId = it
                            },
                            onOpenIgnored = { showIgnored = true },
                            onOpenKavita = { showKavita = true },
                            searching = searching,
                            query = query,
                            onOpenSearch = {
                                listIndexBefore = libraryList.firstVisibleItemIndex
                                listOffsetBefore = libraryList.firstVisibleItemScrollOffset
                                searching = true
                            },
                            onQueryChange = { query = it },
                            stateFilter = stateFilter,
                            onStateFilter = { stateFilter = it },
                            onCloseSearch = {
                                searching = false
                                query = ""
                                listToRestore = true
                            },
                        )
                    }
                }
                AppBar(current = tab, onSelect = { tab = it })
            }
            val activeHomeConflict = homeConflict?.takeIf { it.workId == homeConflictWorkId && tab == AppTab.HOME }
            if (activeHomeConflict != null) {
                CrossChapterConflictSheet(
                    hereChapter = activeHomeConflict.hereChapter,
                    herePosition = activeHomeConflict.herePosition,
                    hereOrder = activeHomeConflict.hereOrder,
                    remote = activeHomeConflict.remote,
                    remoteOrder = activeHomeConflict.remoteOrder,
                    onConfirm = { side, chosenPlace ->
                        homeConflictWorkId = null
                        homeConflict = null
                        scope.launch {
                            val pending = resolveCrossChapterConflict(store, homeResources, activeHomeConflict, side, chosenPlace)
                            pendingConflictUndo = pending
                            openConflictSheet = false
                            readerFromHome = true
                            homeReadingWork = activeHomeConflict.workId
                            homeReadingSince = System.currentTimeMillis()
                            openWorkId = activeHomeConflict.workId
                            readingChapterId = pending.chapterId
                        }
                    },
                    onDecideLater = {
                        homeConflictWorkId = null
                        homeConflict = null
                    },
                )
            }
        }
    }
}

/** For a message that appears or changes by itself: TalkBack reads it out. */
internal fun Modifier.announced(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/**
 * Shows a notice with Undo until the person acts on it or closes it: a timed notice with an action
 * can disappear before someone using TalkBack or reading slowly reaches it. Dismisses any notice
 * already on screen so the new one is not held behind an indefinite one.
 */
internal suspend fun SnackbarHostState.showUndoNotice(message: String, undoLabel: String): SnackbarResult {
    currentSnackbarData?.dismiss()
    return showSnackbar(
        message = message,
        actionLabel = undoLabel,
        withDismissAction = true,
        duration = SnackbarDuration.Indefinite,
    )
}

/** The chapters new at the visit of [workId]'s page, with when each arrived. */
internal data class WorkNews(val workId: String?, val chapters: Map<String, Instant>) {
    companion object {
        val NONE = WorkNews(null, emptyMap())
    }
}

// The work, then each chapter and its time: a recreated screen must not visit again, or the news would go.
private val NEWS_SAVER = listSaver<WorkNews, String>(
    save = { news -> listOf(news.workId.orEmpty()) + news.chapters.flatMap { (id, at) -> listOf(id, at.toEpochMilli().toString()) } },
    restore = { texts ->
        WorkNews(
            texts.first().ifEmpty { null },
            texts.drop(1).chunked(2).associate { (id, at) -> id to Instant.ofEpochMilli(at.toLong()) },
        )
    },
)

// Two texts per file: a recreated screen keeps the list even if the next reading fails.
private val IGNORED_SAVER = listSaver<List<IgnoredFile>, String>(
    save = { files -> files.flatMap { listOf(it.path, it.reason.name) } },
    restore = { texts -> texts.chunked(2).map { (path, reason) -> IgnoredFile(path, IgnoreReason.valueOf(reason)) } },
)

private fun loadRows(store: LibraryStore): List<WorkRow> =
    store.works().map { WorkRow(it, store.chapters(it.id).size, store.readingState(it.id).state, store.newChapters(it.id).size) }

/** The installed version, such as `0.1.0-r102`, shown in About and written in the backup. */
internal fun appVersion(context: Context): String {
    val manager = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        manager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        manager.getPackageInfo(context.packageName, 0)
    }
    return checkNotNull(info.versionName) { "The app has no version name" }
}

@Composable
private fun LibraryScreen(
    rows: List<WorkRow>?,
    ignoredCount: Int,
    hasFolder: Boolean,
    accessLost: Boolean,
    accessRefused: Boolean,
    folderIsLibrary: Boolean,
    scanning: Boolean,
    scanFailed: Boolean,
    kavitaFailed: Boolean,
    kavitaKeyFor: String?,
    canRestore: Boolean,
    restores: Restores,
    listState: LazyListState,
    collapsed: Set<WorkType>,
    onToggleSection: (WorkType) -> Unit,
    onPickBackup: () -> Unit,
    onConfirmRestore: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenWork: (String) -> Unit,
    onOpenIgnored: () -> Unit,
    onOpenKavita: () -> Unit,
    searching: Boolean,
    query: String,
    onOpenSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    stateFilter: StateFilter,
    onStateFilter: (StateFilter) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        if (searching) {
            SearchBar(query, onQueryChange, onCloseSearch)
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.library_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                SearchButton(onOpenSearch)
            }
        }
        if (kavitaFailed) {
            Text(
                stringResource(R.string.kavita_read_failed),
                modifier = Modifier.padding(16.dp).announced(),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (kavitaKeyFor != null) {
            Text(
                stringResource(R.string.kavita_key_again, kavitaKeyFor),
                modifier = Modifier.padding(16.dp).announced(),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // The empty app with no folder offers the restore among its ways in, below.
        val firstOpening = canRestore && !hasFolder
        // Here until the Settings screen exists (its place there: Settings › Backup).
        RestoreRow(canRestore && !firstOpening, restores, hasFolder, onPickBackup, onConfirmRestore)
        // Without a readable folder only Kavita's works can open; the local ones wait, stored.
        val kavitaRows = rows.orEmpty().filter { it.work.origin == LibraryStore.KAVITA }
        when {
            accessRefused -> {
                Notice(R.string.folder_access_refused, onChooseFolder)
                WorkList(kavitaRows, 0, listState, collapsed, query, onToggleSection, onOpenWork, onOpenIgnored, stateFilter, onStateFilter)
            }
            folderIsLibrary -> {
                Notice(R.string.folder_is_library, onChooseFolder)
                // The warning is about the new choice; a readable folder chosen before keeps its works in the list.
                val visibleRows = if (hasFolder && !accessLost) rows.orEmpty() else kavitaRows
                val visibleIgnored = if (hasFolder && !accessLost) ignoredCount else 0
                WorkList(visibleRows, visibleIgnored, listState, collapsed, query, onToggleSection, onOpenWork, onOpenIgnored, stateFilter, onStateFilter)
            }
            firstOpening -> FirstOpening(
                restoreBusy = restores.reading || restores.restoring,
                onChooseFolder = onChooseFolder,
                onOpenKavita = onOpenKavita,
                onPickBackup = onPickBackup,
                canRestore = canRestore,
            )
            !hasFolder -> {
                Notice(R.string.no_folder, onChooseFolder)
                WorkList(kavitaRows, 0, listState, collapsed, query, onToggleSection, onOpenWork, onOpenIgnored, stateFilter, onStateFilter)
            }
            accessLost -> {
                Notice(R.string.folder_access_lost, onChooseFolder)
                WorkList(kavitaRows, 0, listState, collapsed, query, onToggleSection, onOpenWork, onOpenIgnored, stateFilter, onStateFilter)
            }
            else -> {
                if (scanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    Text(
                        stringResource(R.string.reading_folder),
                        modifier = Modifier.padding(16.dp).announced(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (scanFailed) {
                    Text(
                        stringResource(R.string.reading_folder_failed),
                        modifier = Modifier.padding(16.dp).announced(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (!scanning && rows != null && rows.isEmpty()) {
                    Text(
                        stringResource(R.string.no_works_found),
                        modifier = Modifier.padding(16.dp).announced(),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                WorkList(rows.orEmpty(), ignoredCount, listState, collapsed, query, onToggleSection, onOpenWork, onOpenIgnored, stateFilter, onStateFilter)
            }
        }
    }
}

@Composable
internal fun BackupRow(backingUp: Boolean, result: BackupResult?, place: String, onBackUp: () -> Unit) {
    Column {
        TextButton(onClick = onBackUp, enabled = !backingUp) { Text(stringResource(R.string.back_up)) }
        val message = when {
            backingUp -> stringResource(R.string.backup_writing)
            result is BackupResult.Written -> result.fileName?.let { stringResource(R.string.backup_written, place, it) }
                // The folder did not say the file's name; the one asked for may not be the real one.
                ?: stringResource(R.string.backup_written_unnamed, place)
            result is BackupResult.WriteFailed -> stringResource(R.string.backup_write_failed)
            result == BackupResult.Mismatch -> stringResource(R.string.backup_mismatch)
            else -> null
        }
        if (message != null) Text(message, modifier = Modifier.announced(), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RestoreRow(
    offered: Boolean,
    restores: Restores,
    hasFolder: Boolean,
    onPick: () -> Unit,
    onConfirm: () -> Unit,
) {
    val result = restores.result
    val busy = restores.reading || restores.restoring
    if (offered || busy || result != null) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            if (offered) TextButton(onClick = onPick, enabled = !busy) { Text(stringResource(R.string.restore_backup)) }
            val message = when {
                restores.reading -> R.string.restore_reading
                restores.restoring -> R.string.restore_running
                result is RestoreResult.Restored -> if (hasFolder) R.string.restore_done else R.string.restore_done_choose_folder
                result == RestoreResult.NotEmpty -> R.string.restore_not_empty
                result is RestoreResult.Unreadable -> R.string.restore_unreadable
                result is RestoreResult.ReadFailed -> R.string.restore_read_failed
                result is RestoreResult.Failed -> R.string.restore_failed
                else -> null
            }
            if (message != null) Text(stringResource(message), modifier = Modifier.announced(), style = MaterialTheme.typography.bodyMedium)
        }
    }
    // Asked even on an empty app: the date and the number of works say whether it is the right file.
    restores.offer?.let { backup ->
        val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
            .format(backup.exportedAt)
        AlertDialog(
            onDismissRequest = restores::cancel,
            title = { Text(stringResource(R.string.restore_confirm_title)) },
            text = { Text(stringResource(R.string.restore_confirm_text, date, backup.works.count { it.present })) },
            confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.restore_confirm)) } },
            dismissButton = { TextButton(onClick = restores::cancel) { Text(stringResource(R.string.restore_cancel)) } },
        )
    }
}

@Composable
private fun Notice(@StringRes text: Int, onChooseFolder: () -> Unit) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onChooseFolder) { Text(stringResource(R.string.choose_folder)) }
    }
}

@Composable
private fun IgnoredScreen(ignored: List<IgnoredFile>, onBack: () -> Unit) {
    Screen(title = stringResource(R.string.ignored_files_title), onBack = onBack) {
        LazyColumn {
            items(ignored, key = { it.path }) { file ->
                val reason = when (file.reason) {
                    IgnoreReason.UNSUPPORTED_FORMAT -> R.string.reason_unsupported_format
                    IgnoreReason.UNEXPECTED_PLACE -> R.string.reason_unexpected_place
                }
                ListItem(
                    headlineContent = { Text(file.path) },
                    supportingContent = { Text(stringResource(reason)) },
                )
            }
        }
    }
}

@Composable
internal fun Screen(
    title: String,
    onBack: () -> Unit,
    notices: SnackbarHostState? = null,
    actions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp).sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.back))
                }
                Spacer(modifier = Modifier.weight(1f))
                actions()
            }
            if (title.isNotEmpty()) {
                Text(
                    title,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            content()
        }
        // Over the screen's foot, where a notice with Undo does not move what is under the finger.
        notices?.let { SnackbarHost(it, modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding()) }
    }
}
