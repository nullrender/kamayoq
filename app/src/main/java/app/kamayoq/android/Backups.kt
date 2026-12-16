package app.kamayoq.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kamayoq.data.BackupResult
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The backup as the Library shows it: whether one is running, the last result and where it went.
 * It belongs to the app, not to one screen, so a recreated screen still shows the backup running
 * and gets its result.
 */
class Backups(
    private val scope: CoroutineScope,
    context: Context? = null,
    private val now: () -> Instant = Instant::now,
) {
    private val preferences = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var running by mutableStateOf(false)
        private set
    var result by mutableStateOf<BackupResult?>(null)
        private set

    // Where the last backup went, as the person sees the path: the base folder's own name first.
    var place by mutableStateOf("")
        private set

    /** When this app last wrote a verified backup, or null if none was recorded here yet. */
    var lastWrittenAt by mutableStateOf<Instant?>(
        preferences?.getString(KEY_LAST_WRITTEN_AT, null)?.let { runCatching { Instant.parse(it) }.getOrNull() },
    )
        private set

    /**
     * Runs [write], which gives the place (null when it could not be read) and the result. A second
     * call while one runs does nothing, as Mihon's manual backup (docs/research/one-backup-at-a-time.md).
     * Main thread only: [running] is read and set there, so two taps cannot both pass.
     */
    fun start(write: suspend () -> Pair<String?, BackupResult>) {
        if (running) return
        running = true
        result = null
        scope.launch {
            val (writtenTo, outcome) = write()
            writtenTo?.let { place = it }
            if (outcome is BackupResult.Written) {
                val at = now()
                preferences?.edit()?.putString(KEY_LAST_WRITTEN_AT, at.toString())?.apply()
                lastWrittenAt = at
            }
            result = outcome
            running = false
        }
    }

    private companion object {
        const val PREFS = "backups"
        const val KEY_LAST_WRITTEN_AT = "last_written_at"
    }
}
