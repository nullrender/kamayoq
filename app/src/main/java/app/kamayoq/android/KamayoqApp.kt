package app.kamayoq.android

import android.app.Application
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.WorkCovers
import java.io.File
import kotlinx.coroutines.MainScope

/**
 * What the whole app shares, made once when the app starts and not for each screen: a screen
 * recreated (the phone turned) finds the same chapter opener, whose copies in use stay known, and
 * the same backup (developer.android.com, "Manual dependency injection", the container in the
 * Application class).
 */
open class KamayoqApp : Application() {
    lateinit var store: LibraryStore
        private set
    lateinit var folder: ChosenFolder
        private set
    lateinit var opening: ChapterOpening
        private set
    lateinit var backups: Backups
        private set
    lateinit var restores: Restores
        private set
    lateinit var kavita: KavitaAccess
        private set
    lateinit var kavitaSync: KavitaSync
        private set
    lateinit var covers: WorkCovers
        private set
    lateinit var downloadPreferences: DownloadPreferences
        private set

    // Set instead of everything above when the library cannot open: only the failure screen runs.
    var failure: LibraryFailure? = null
        private set

    internal open fun openLibrary(): LibraryOpening = LibraryDatabase.open(this)

    override fun onCreate() {
        super.onCreate()
        when (val library = openLibrary()) {
            is LibraryOpening.Failed -> failure = library.failure
            is LibraryOpening.Opened -> start(library.store)
        }
    }

    private fun start(library: LibraryStore) {
        store = library
        folder = ChosenFolder(this)
        kavita = KavitaAccess(this)
        covers = WorkCovers(File(filesDir, "covers"))
        downloadPreferences = DownloadPreferences(this)
        kavitaSync = KavitaSync(store, kavita, File(cacheDir, "kavita"), covers = covers, downloadFolder = File(filesDir, "downloads"))
        opening = ChapterOpening(this, folder, store, kavitaSync::chapterFile)
        // Lives as long as the app: a backup started on a screen that goes away still ends.
        backups = Backups(MainScope(), this)
        // The same for a restore: its confirmation and result outlive a recreated screen.
        restores = Restores(MainScope())
    }
}
