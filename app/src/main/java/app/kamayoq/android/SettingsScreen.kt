package app.kamayoq.android

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kamayoq.core.downloads.DownloadPolicy
import app.kamayoq.core.reader.ImageModeChoice
import app.kamayoq.core.reader.PageTheme
import app.kamayoq.core.reader.TextLookChoices
import app.kamayoq.core.reader.TextSettings
import app.kamayoq.data.BackupResult
import app.kamayoq.data.HomeContent
import app.kamayoq.data.LocalFolderSummary
import app.kamayoq.data.StoredChapter
import app.kamayoq.data.kavita.KavitaDisconnectSummary
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Formats a backup date the same way the restore confirmation does, in the person's locale. */
internal fun backupDateText(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(zone)
        .format(at)

/** Outcome of disconnecting Kavita, kept across rotation for the result notice in Settings. */
internal enum class KavitaDisconnected { KEPT, DELETED }

/** Outcome of stopping to watch the local folder, kept across rotation for the result notice in Settings. */
internal enum class FolderStoppedWatching { KEPT, DELETED }

/**
 * Settings as far as the first slice goes: the folder, Kavita and the backup, out of the Library's
 * header. Slice 7 of the v1 interface gives this screen the structure of the AjustesApp board.
 */
@Composable
internal fun SettingsScreen(
    hasFolder: Boolean,
    folderReadable: Boolean,
    backingUp: Boolean,
    backupResult: BackupResult?,
    backupPlace: String,
    onChooseFolder: () -> Unit,
    onOpenKavita: () -> Unit,
    onBackUp: () -> Unit,
    kavitaConnected: Boolean = false,
    disconnectingKavita: Boolean = false,
    disconnectedOutcome: KavitaDisconnected? = null,
    disconnectSummary: KavitaDisconnectSummary? = null,
    deleteWorksOnDisconnect: Boolean = false,
    onAskDisconnectKavita: () -> Unit = {},
    onDeleteWorksChange: (Boolean) -> Unit = {},
    onConfirmDisconnectKavita: () -> Unit = {},
    onDismissDisconnectKavita: () -> Unit = {},
    folderName: String? = null,
    folderAccessLost: Boolean = false,
    folderAccessRefused: Boolean = false,
    kavitaAddress: String? = null,
    kavitaLastSyncAt: Instant? = null,
    kavitaKeptWorks: Int = 0,
    lastBackupAt: Instant? = null,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    onOpenAbout: () -> Unit = {},
    downloadWifiOnly: Boolean = DownloadPolicy.DEFAULT_WIFI_ONLY,
    onDownloadWifiOnlyChange: (Boolean) -> Unit = {},
    stoppingFolder: Boolean = false,
    stoppedFolderOutcome: FolderStoppedWatching? = null,
    stopFolderSummary: LocalFolderSummary? = null,
    deleteProgressOnStopFolder: Boolean = false,
    onAskStopWatchingFolder: () -> Unit = {},
    onDeleteProgressOnStopFolderChange: (Boolean) -> Unit = {},
    onConfirmStopWatchingFolder: () -> Unit = {},
    onDismissStopWatchingFolder: () -> Unit = {},
    textLook: TextLookChoices = TextLookChoices.NONE,
    imageMode: ImageModeChoice = ImageModeChoice.AUTOMATIC,
    onOpenReadingSettings: () -> Unit = {},
    onOpenTextSettings: () -> Unit = {},
    onOpenImageSettings: () -> Unit = {},
) {
    disconnectSummary?.let { summary ->
        KavitaDisconnectDialog(
            summary = summary,
            deleteWorks = deleteWorksOnDisconnect,
            disconnecting = disconnectingKavita,
            onDeleteWorksChange = onDeleteWorksChange,
            onConfirm = onConfirmDisconnectKavita,
            onDismiss = onDismissDisconnectKavita,
        )
    }
    stopFolderSummary?.let { summary ->
        StopWatchingFolderDialog(
            summary = summary,
            deleteProgress = deleteProgressOnStopFolder,
            stopping = stoppingFolder,
            onDeleteProgressChange = onDeleteProgressOnStopFolderChange,
            onConfirm = onConfirmStopWatchingFolder,
            onDismiss = onDismissStopWatchingFolder,
        )
    }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 16.dp)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
        )
        val folderError = folderAccessRefused || folderAccessLost
        val folderStatus = when {
            folderAccessRefused -> stringResource(R.string.folder_access_refused)
            folderAccessLost -> stringResource(R.string.folder_access_lost)
            !hasFolder -> stringResource(R.string.settings_folder_none)
            !folderName.isNullOrBlank() -> folderName
            else -> null
        }
        val resources = LocalResources.current
        val kavitaStatus = if (kavitaConnected) {
            kavitaAddress?.takeIf { it.isNotBlank() }?.let { address ->
                kavitaLastSyncAt?.let { syncedAt ->
                    stringResource(
                        R.string.settings_kavita_connected_synced,
                        address,
                        elapsedText(resources, syncedAt, now),
                    )
                } ?: address
            }
        } else if (kavitaKeptWorks > 0) {
            pluralStringResource(R.plurals.settings_kavita_disconnected_kept, kavitaKeptWorks, kavitaKeptWorks)
        } else {
            stringResource(R.string.settings_kavita_disconnected)
        }
        Group(R.string.settings_folder) {
            folderStatus?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    // Error contrast on background is 6.03:1 (light) and 11.20:1 (dark), both above 4.5:1.
                    color = if (folderError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onChooseFolder, enabled = !stoppingFolder) {
                Text(stringResource(if (hasFolder) R.string.change_folder else R.string.choose_folder))
            }
            if (hasFolder) {
                TextButton(
                    onClick = onAskStopWatchingFolder,
                    enabled = !stoppingFolder,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.folder_stop_watching))
                }
            }
            stoppedFolderOutcome?.let { outcome ->
                // No Undo: releasing the folder permission or deleting local progress cannot be reverted by itself.
                Text(
                    stringResource(
                        if (outcome == FolderStoppedWatching.DELETED) R.string.folder_stopped_watching_deleted
                        else R.string.folder_stopped_watching_kept,
                    ),
                    modifier = Modifier.announced(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Group(R.string.settings_kavita) {
            kavitaStatus?.let { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onOpenKavita) { Text(stringResource(R.string.kavita_connect)) }
            if (kavitaConnected) {
                TextButton(
                    onClick = onAskDisconnectKavita,
                    enabled = !disconnectingKavita,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.kavita_disconnect), color = MaterialTheme.colorScheme.error)
                }
            }
            disconnectedOutcome?.let { outcome ->
                // No Undo: once the key and server leave (and works if chosen), nothing brings them back by itself.
                Text(
                    stringResource(
                        if (outcome == KavitaDisconnected.DELETED) R.string.kavita_disconnected_deleted
                        else R.string.kavita_disconnected_kept,
                    ),
                    modifier = Modifier.announced(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        // A backup is written into the chosen folder, so it needs one that can be read.
        if (folderReadable) {
            Group(R.string.settings_backup) {
                val backupStatus = lastBackupAt?.let {
                    stringResource(R.string.settings_backup_last, backupDateText(it, zone))
                } ?: stringResource(R.string.settings_backup_none)
                Text(
                    backupStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BackupRow(backingUp, backupResult, backupPlace, onBackUp)
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        Group(R.string.settings_reading) {
            val effectiveText = TextSettings(textLook, own = null).effective()
            val textSummary = stringResource(
                R.string.settings_text_reader_summary,
                readingFontFullName(effectiveText.font),
                effectiveText.size,
                pageThemeSummaryName(effectiveText.theme),
            )
            val imageSummary = stringResource(
                R.string.settings_image_reader_summary,
                imageMode.name(),
            )
            ReadingSettingsRow(
                title = stringResource(R.string.settings_text_reader),
                summary = textSummary,
                onClick = onOpenTextSettings,
            )
            ReadingSettingsRow(
                title = stringResource(R.string.settings_image_reader),
                summary = imageSummary,
                onClick = onOpenImageSettings,
            )
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = downloadWifiOnly,
                    role = Role.Switch,
                    onValueChange = onDownloadWifiOnlyChange,
                )
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The whole row is the control: TalkBack reads one switch with its label, current
            // value and a 48 dp target.
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.settings_download_wifi_only),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(
                        if (downloadWifiOnly) R.string.settings_download_wifi_only_on
                        else R.string.settings_download_wifi_only_off,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = downloadWifiOnly, onCheckedChange = null)
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpenAbout)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.settings_about),
                style = MaterialTheme.typography.titleLarge,
            )
            Icon(
                KamayoqIcons.chevron,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun KavitaDisconnectDialog(
    summary: KavitaDisconnectSummary,
    deleteWorks: Boolean,
    disconnecting: Boolean,
    onDeleteWorksChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!disconnecting) onDismiss() },
        title = { Text(stringResource(R.string.kavita_disconnect_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.kavita_disconnect_base))
                if (summary.works == 0) {
                    Text(stringResource(R.string.kavita_disconnect_no_works))
                } else if (!deleteWorks) {
                    Text(pluralStringResource(R.plurals.kavita_disconnect_keeps_works, summary.works, summary.works))
                    if (summary.downloadedChapters > 0) {
                        Text(pluralStringResource(R.plurals.kavita_disconnect_keeps_downloads, summary.downloadedChapters, summary.downloadedChapters))
                    }
                } else {
                    Text(pluralStringResource(R.plurals.kavita_disconnect_deletes_works, summary.works, summary.works))
                    if (summary.downloadedChapters > 0) {
                        Text(pluralStringResource(R.plurals.kavita_disconnect_deletes_downloads, summary.downloadedChapters, summary.downloadedChapters))
                    }
                }
                if (summary.pendingProgress > 0) {
                    Text(pluralStringResource(R.plurals.kavita_disconnect_pending, summary.pendingProgress, summary.pendingProgress))
                }
                if (summary.works > 0 || summary.downloadedChapters > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = deleteWorks, role = Role.Checkbox, onValueChange = onDeleteWorksChange),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // The whole row is the control: TalkBack reads one checkbox with its label and a 48 dp target.
                        Checkbox(checked = deleteWorks, onCheckedChange = null)
                        Text(stringResource(R.string.kavita_disconnect_delete_choice))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !disconnecting,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    stringResource(if (deleteWorks) R.string.kavita_disconnect_confirm_delete else R.string.kavita_disconnect_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !disconnecting,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.kavita_disconnect_cancel))
            }
        },
    )
}

@Composable
private fun StopWatchingFolderDialog(
    summary: LocalFolderSummary,
    deleteProgress: Boolean,
    stopping: Boolean,
    onDeleteProgressChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!stopping) onDismiss() },
        title = { Text(stringResource(R.string.folder_stop_watching_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (summary.works == 0) {
                    Text(stringResource(R.string.folder_stop_watching_no_works))
                } else {
                    Text(pluralStringResource(R.plurals.folder_stop_watching_works, summary.works, summary.works))
                }
                if (!deleteProgress) {
                    if (summary.chaptersWithProgress > 0) {
                        Text(
                            pluralStringResource(
                                R.plurals.folder_stop_watching_keeps_progress_chapters,
                                summary.chaptersWithProgress,
                                summary.chaptersWithProgress,
                            ),
                        )
                    } else {
                        Text(stringResource(R.string.folder_stop_watching_keeps_progress))
                    }
                } else {
                    if (summary.chaptersWithProgress > 0) {
                        Text(
                            pluralStringResource(
                                R.plurals.folder_stop_watching_deletes_progress_chapters,
                                summary.chaptersWithProgress,
                                summary.chaptersWithProgress,
                            ),
                        )
                    } else {
                        Text(stringResource(R.string.folder_stop_watching_deletes_progress))
                    }
                }
                Text(stringResource(R.string.folder_stop_watching_files_stay))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = deleteProgress,
                            enabled = !stopping,
                            role = Role.Checkbox,
                            onValueChange = onDeleteProgressChange,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // The whole row is the control: TalkBack reads one checkbox with its label and a 48 dp target.
                    Checkbox(checked = deleteProgress, onCheckedChange = null, enabled = !stopping)
                    Text(stringResource(R.string.folder_stop_watching_delete_choice))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !stopping,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                val label = stringResource(
                    if (deleteProgress) R.string.folder_stop_watching_confirm_delete
                    else R.string.folder_stop_watching_confirm,
                )
                // Error color only when deleting progress: keeping progress is reversible by picking the folder again.
                if (deleteProgress) {
                    Text(label, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(label)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !stopping,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.folder_stop_watching_cancel))
            }
        },
    )
}

@Composable
private fun Group(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun ReadingSettingsRow(title: String, summary: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            KamayoqIcons.chevron,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun pageThemeSummaryName(theme: PageTheme): String = stringResource(
    when (theme) {
        PageTheme.AUTO -> R.string.reader_theme_automatic
        PageTheme.DARK -> R.string.reader_theme_dark
        PageTheme.BLACK -> R.string.reader_theme_black
        PageTheme.SEPIA -> R.string.reader_theme_sepia
        PageTheme.LIGHT -> R.string.reader_theme_light
    },
)

/** Home until slice 4 brings Continue reading, new chapters and recently added works. */
@Composable
internal fun HomeScreen(
    firstOpening: Boolean,
    restoreBusy: Boolean,
    onChooseFolder: () -> Unit,
    onOpenKavita: () -> Unit,
    onPickBackup: () -> Unit,
    content: HomeContent?,
    // Null until the Library's rows are read: Home does not say the app is empty before it knows.
    hasWorks: Boolean?,
    // False when something is stored (a Kavita server with no work marked): a restore would refuse it.
    canRestore: Boolean,
    onOpenLibrary: () -> Unit,
    onOpenWork: (String) -> Unit,
    onRead: (workId: String, chapterId: String) -> Unit,
    downloaded: Set<String>,
    canDownload: (StoredChapter) -> Boolean,
    onMarkRead: (workId: String, chapterId: String) -> Unit,
    onDownload: (workId: String, chapter: StoredChapter) -> Unit,
    notices: SnackbarHostState,
    // Kept above the screens, as the Library's are: the reader opened from here takes Home's place,
    // and Back must find the works it left open and the place in the list.
    opened: List<String>,
    onOpenedChange: (List<String>) -> Unit,
    listState: LazyListState,
) {
    // With no work at all, Home shows the ways in, as the first opening does: a folder chosen may be empty.
    if (firstOpening || (content != null && content.isEmpty && hasWorks == false)) {
        FirstOpening(restoreBusy, onChooseFolder, onOpenKavita, onPickBackup, canRestore, Modifier.fillMaxSize().safeDrawingPadding())
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(modifier = Modifier.fillMaxSize().safeDrawingPadding(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "header") {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp).semantics { heading() },
            )
        }
        // A section with nothing in it is left out (FEATURES, part 2).
        val continueReading = content?.continueReading.orEmpty()
        val arrived = content?.arrived.orEmpty()
        if (continueReading.isNotEmpty()) {
            item(key = "continue") { ContinueSection(continueReading, onOpenWork, onRead) }
        }
        if (arrived.isNotEmpty()) {
            item(key = "arrived-title") { HomeSectionTitle(R.string.home_arrived_title) }
            items(arrived, key = { "arrived-${it.work.id}" }) { group ->
                val open = group.work.id in opened
                ArrivedGroup(
                    item = group,
                    open = open,
                    onToggle = { onOpenedChange(if (open) opened - group.work.id else opened + group.work.id) },
                    downloaded = downloaded,
                    canDownload = canDownload,
                    onOpenWork = onOpenWork,
                    onRead = onRead,
                    onMarkRead = onMarkRead,
                    onDownload = onDownload,
                )
            }
        }
        val added = content?.added.orEmpty()
        if (added.isNotEmpty()) {
            item(key = "added-title") { HomeSectionTitle(R.string.home_added_title) }
            items(added, key = { "added-${it.work.id}" }) { AddedRow(it, onOpenWork) }
        }
        // Every section empty: Home says why and what to do (FEATURES, part 2). Nothing before the
        // first reading of the store and of the Library's rows, so the screen never says empty about
        // what it has not read.
        if (content != null && content.isEmpty && hasWorks == true) {
            item(key = "empty") {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.home_empty_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.announced())
                    Text(stringResource(R.string.home_empty_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onOpenLibrary, modifier = Modifier.sizeIn(minHeight = 48.dp)) { Text(stringResource(R.string.home_go_library)) }
                }
            }
        }
    }
    // Over the screen's foot, where a notice with Undo does not move what is under the finger.
    SnackbarHost(notices, modifier = Modifier.align(Alignment.BottomCenter))
    }
}
