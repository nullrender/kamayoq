package app.kamayoq.android

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.library.BaseSubfolder
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FolderEntry
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.data.BackupResult
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import javax.crypto.KeyGenerator
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsValuesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val fixedNow = Instant.parse("2026-12-16T18:00:00Z")
    private val saoPaulo = ZoneId.of("America/Sao_Paulo")

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun openSettings() {
        val matcher = hasText(app.getString(R.string.nav_settings)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
        waitFor(app.getString(R.string.settings_title))
    }

    @Test
    fun `dado uma pasta com arquivos em Backups, então backupEntries lista os arquivos sem criar pastas`() {
        val tree = Uri.parse("content://test/tree/primary%3AKamayoq")
        val backups = listOf(
            FolderEntry("b1", "kamayoq_2026-12-10_08-15.json", isFolder = false, size = 100, modified = 1),
            FolderEntry("b2", "kamayoq_2026-12-15_19-40.json", isFolder = false, size = 120, modified = 2),
        )
        val folder = object : ChosenFolder(app) {
            override fun subfolderId(tree: Uri, subfolder: BaseSubfolder): String =
                error("Reading Settings must not create ${subfolder.folderName}")

            override fun children(tree: Uri, folderId: String): List<FolderEntry> = when (folderId) {
                rootId(tree) -> listOf(FolderEntry("backups-dir", "Backups", isFolder = true, size = 0, modified = 1))
                "backups-dir" -> backups
                else -> emptyList()
            }
        }

        assertEquals(backups, folder.backupEntries(tree))
    }

    // SettingsScreen: supporting line under Folder on this device.

    @Test
    fun `dado uma pasta escolhida e legível em Ajustes, então o nome dela aparece como linha de apoio`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = true,
                folderReadable = true,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                folderName = "Acervo de leitura",
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText("Acervo de leitura").assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_folder_none)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.folder_access_lost)).assertDoesNotExist()
    }

    @Test
    fun `dado nenhuma pasta escolhida em Ajustes, então mostra Nenhuma pasta escolhida`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText(app.getString(R.string.settings_folder_none)).assertExists()
    }

    @Test
    fun `dado acesso perdido à pasta em Ajustes, então mostra o mesmo aviso da Biblioteca`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = true,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                folderName = "Acervo de leitura",
                folderAccessLost = true,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText(app.getString(R.string.folder_access_lost)).assertExists()
        compose.onNodeWithText("Acervo de leitura").assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.settings_folder_none)).assertDoesNotExist()
    }

    @Test
    fun `dado acesso recusado à pasta em Ajustes, então mostra o mesmo aviso da Biblioteca`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                folderAccessRefused = true,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText(app.getString(R.string.folder_access_refused)).assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_folder_none)).assertDoesNotExist()
    }

    // SettingsScreen: supporting line under Kavita.

    @Test
    fun `dado o Kavita conectado e sincronizado há 3 h em Ajustes, então mostra o endereço e a última sincronização`() {
        val syncedAt = fixedNow.minus(Duration.ofHours(3))
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                kavitaConnected = true,
                kavitaAddress = "https://kavita.example",
                kavitaLastSyncAt = syncedAt,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        val expected = app.getString(
            R.string.settings_kavita_connected_synced,
            "https://kavita.example",
            elapsedText(app.resources, syncedAt, fixedNow),
        )
        compose.onNodeWithText(expected).assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_kavita_disconnected)).assertDoesNotExist()
    }

    @Test
    fun `dado o Kavita conectado ainda sem sincronização em Ajustes, então mostra o endereço`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                kavitaConnected = true,
                kavitaAddress = "https://kavita.example",
                kavitaLastSyncAt = null,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText("https://kavita.example").assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_kavita_disconnected)).assertDoesNotExist()
    }

    @Test
    fun `dado o Kavita desconectado sem obras mantidas em Ajustes, então mostra Não conectado`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                kavitaConnected = false,
                kavitaKeptWorks = 0,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText(app.getString(R.string.settings_kavita_disconnected)).assertExists()
    }

    @Test
    fun `dado o Kavita desconectado com uma obra mantida em Ajustes, então diz que uma obra ficou`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                kavitaConnected = false,
                kavitaKeptWorks = 1,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        val expected = app.resources.getQuantityString(R.plurals.settings_kavita_disconnected_kept, 1, 1)
        compose.onNodeWithText(expected).assertExists()
    }

    @Test
    fun `dado o Kavita desconectado com duas obras mantidas em Ajustes, então diz quantas obras ficaram`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = false,
                folderReadable = false,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                kavitaConnected = false,
                kavitaKeptWorks = 2,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        val expected = app.resources.getQuantityString(R.plurals.settings_kavita_disconnected_kept, 2, 2)
        compose.onNodeWithText(expected).assertExists()
    }

    // SettingsScreen: supporting line under Backup.

    @Test
    fun `dado nenhum backup escrito ainda em Ajustes, então mostra Nenhum backup ainda`() {
        compose.setContent {
            SettingsScreen(
                hasFolder = true,
                folderReadable = true,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                folderName = "Kamayoq",
                lastBackupAt = null,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        compose.onNodeWithText(app.getString(R.string.settings_backup_none)).assertExists()
    }

    @Test
    fun `dado um backup já escrito em Ajustes, então mostra a data do último backup`() {
        val backupAt = Instant.parse("2026-12-15T22:40:00Z")
        compose.setContent {
            SettingsScreen(
                hasFolder = true,
                folderReadable = true,
                backingUp = false,
                backupResult = null,
                backupPlace = "",
                onChooseFolder = {},
                onOpenKavita = {},
                onBackUp = {},
                folderName = "Kamayoq",
                lastBackupAt = backupAt,
                now = fixedNow,
                zone = saoPaulo,
            )
        }

        val expected = app.getString(R.string.settings_backup_last, backupDateText(backupAt, saoPaulo))
        compose.onNodeWithText(expected).assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_backup_none)).assertDoesNotExist()
    }

    // LibraryApp integration: real wiring into Settings.

    @Test
    fun `dado o app com pasta escolhida, quando abro Ajustes, então mostra o nome de exibição da pasta e não o caminho interno`() {
        val folder = FolderInMemory(app, listOf("Sakamoto Days")).apply { displayName = "Acervo de leitura" }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }

        openSettings()

        waitFor("Acervo de leitura")
        compose.onNodeWithText("content://", substring = true).assertDoesNotExist()
        compose.onNodeWithText("primary:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `dado o app sem pasta escolhida, quando abro Ajustes, então mostra Nenhuma pasta escolhida e Não conectado`() {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }

        openSettings()

        waitFor(app.getString(R.string.settings_folder_none))
        compose.onNodeWithText(app.getString(R.string.settings_kavita_disconnected)).assertExists()
    }

    @Test
    fun `dado o app cuja pasta perdeu o acesso, quando abro Ajustes, então mostra o aviso de acesso perdido`() {
        val folder = FolderInMemory(app, emptyList()).apply {
            displayName = "Acervo de leitura"
            readable = false
        }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }

        openSettings()

        waitFor(app.getString(R.string.folder_access_lost))
        compose.onNodeWithText("Acervo de leitura").assertDoesNotExist()
    }

    @Test
    fun `dado o Kavita conectado e sincronizado há 3 h no app, quando abro Ajustes, então mostra o endereço e a última sincronização`() {
        val syncedAt = Instant.now().minus(Duration.ofHours(3)).minus(Duration.ofMinutes(5))
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val client = object : KavitaClient() {
            override fun libraries(address: String, key: String): List<RemoteLibrary> = emptyList()
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, "settings-sync"), client, now = { syncedAt })
        sync.connect("https://kavita.example", "key-of-kavita-1234")
        sync.importNow()

        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, access, sync, "test-device", app.restores)
        }

        openSettings()

        val expected = app.getString(
            R.string.settings_kavita_connected_synced,
            "https://kavita.example",
            app.resources.getQuantityString(R.plurals.elapsed_hours, 3, 3),
        )
        waitFor(expected)
    }

    @Test
    fun `dado o Kavita desconectado mantendo duas obras no app, quando abro Ajustes, então mostra quantas obras ficaram`() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val client = object : KavitaClient() {
            override fun libraries(address: String, key: String): List<RemoteLibrary> = emptyList()
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, "settings-kept"), client)
        sync.connect("https://kavita.example", "key-of-kavita-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        app.store.markLibraries(server, listOf(2))
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 8)
        app.store.importKavita(
            server,
            listOf(
                ImportedWork("12", "Kaiju No. 8", WorkType.COMICS, null, 2, listOf(cap1)),
                ImportedWork("13", "Solo Leveling", WorkType.COMICS, null, 2, listOf(cap2)),
            ),
        )
        sync.disconnect(deleteWorks = false)

        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, access, sync, "test-device", app.restores)
        }

        openSettings()

        waitFor(app.resources.getQuantityString(R.plurals.settings_kavita_disconnected_kept, 2, 2))
    }

    @Test
    fun `dado arquivos de backup na pasta Backups, quando abro Ajustes, então mostra a data do arquivo mais novo`() {
        val folder = FolderInMemory(app, listOf("Sakamoto Days")).apply {
            backupFiles = listOf(
                FolderEntry("b1", "kamayoq_2026-12-10_08-15.json", isFolder = false, size = 100, modified = 1),
                FolderEntry("b2", "kamayoq_2026-12-15_19-40.json", isFolder = false, size = 120, modified = 2),
            )
        }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }

        openSettings()

        val newest = LocalDateTime.of(2026, 12, 15, 19, 40).atZone(ZoneId.systemDefault()).toInstant()
        waitFor(app.getString(R.string.settings_backup_last, backupDateText(newest)))
    }

    @Test
    fun `dado nenhum backup na pasta, quando um backup termina de gravar, então Ajustes passa de Nenhum backup ainda para a data dele`() {
        val backupAt = LocalDateTime.of(2026, 12, 16, 14, 45).atZone(ZoneId.systemDefault()).toInstant()
        val backups = Backups(MainScope(), app, now = { backupAt })
        val folder = FolderInMemory(app, listOf("Sakamoto Days"))
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }

        openSettings()
        waitFor(app.getString(R.string.settings_backup_none))

        compose.runOnUiThread {
            backups.start {
                // A real backup writes its file into the folder's Backups, which the line reads.
                folder.backupFiles = listOf(FolderEntry("b1", "kamayoq_2026-12-16_14-45.json", isFolder = false, size = 100, modified = 1))
                "Kamayoq" to BackupResult.Written("kamayoq_2026-12-16_14-45.json")
            }
        }

        waitFor(app.getString(R.string.settings_backup_last, backupDateText(backupAt)))
    }
}
