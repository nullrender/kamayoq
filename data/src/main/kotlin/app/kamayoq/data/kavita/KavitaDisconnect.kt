package app.kamayoq.data.kavita

import app.kamayoq.data.LibraryStore
import app.kamayoq.data.WorkCovers

/** What the confirmation of disconnecting Kavita shows: the counts on this device right now. */
data class KavitaDisconnectSummary(
    val works: Int,
    val downloadedChapters: Int,
    val pendingProgress: Int,
)

/**
 * Disconnects the stored Kavita server and drops its key on this device. By default Kavita's works
 * and downloaded chapters stay; deleting them is a separate choice.
 */
class KavitaDisconnect(
    private val store: LibraryStore,
    private val files: KavitaChapterFiles,
    private val deleteKey: (deleteWorks: Boolean) -> Unit,
    private val covers: WorkCovers? = null,
) {
    constructor(
        store: LibraryStore,
        files: KavitaChapterFiles,
        deleteKey: () -> Unit,
        covers: WorkCovers? = null,
    ) : this(store, files, { _: Boolean -> deleteKey() }, covers)

    /** Counts Kavita's works, downloaded chapters and unsent progress for the confirmation. */
    fun summary(): KavitaDisconnectSummary = store.atOneMoment {
        val kavitaWorks = store.works().filter { it.origin == LibraryStore.KAVITA }
        val downloaded = kavitaWorks.sumOf { work -> store.chapters(work.id).count(files::isDownloaded) }
        KavitaDisconnectSummary(
            works = kavitaWorks.size,
            downloadedChapters = downloaded,
            pendingProgress = store.pendingKavitaProgress(),
        )
    }

    /**
     * Removes the Kavita server and key; when [deleteWorks] is true, removes Kavita's works,
     * their downloaded copies and their covers as well. Local works stay untouched.
     */
    fun run(deleteWorks: Boolean = false) {
        // Drop the key first so a crash midway never leaves credentials behind without a server.
        deleteKey(deleteWorks)
        val removedWorkIds = store.disconnectKavitaWorkIds(deleteWorks)
        if (deleteWorks) {
            files.deleteAll()
            covers?.let { coverStore -> removedWorkIds.forEach(coverStore::drop) }
        }
    }
}
