package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.data.kavita.KavitaChapterFiles
import app.kamayoq.data.kavita.KavitaClient
import app.kamayoq.data.kavita.StoredKavitaKey
import java.io.File
import java.io.IOException
import java.time.Instant
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsDisconnectTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    private fun openTab(label: Int) {
        val matcher = hasText(app.getString(label)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
    }

    private fun setupConnected(localTitles: List<String> = emptyList()): Pair<KavitaAccess, KavitaSync> {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val cache = File(app.cacheDir, "disconnect-cache")
        val downloads = File(app.filesDir, "disconnect-downloads")
        val client = object : KavitaClient() {
            override fun libraries(address: String, key: String): List<RemoteLibrary> = throw IOException("Offline")

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                target.writeText("chapter-$chapterId")
            }
        }
        val sync = KavitaSync(app.store, access, cache, client, downloadFolder = downloads)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        app.store.markLibraries(server, listOf(2))
        val kaijuChapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        val soloChapter = ImportedChapter("92", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 8)
        app.store.importKavita(
            server,
            listOf(
                ImportedWork("12", "Kaiju No. 8", WorkType.COMICS, null, 2, listOf(kaijuChapter)),
                ImportedWork("13", "Solo Leveling", WorkType.COMICS, null, 2, listOf(soloChapter)),
            ),
        )
        val storedChapter = app.store.chapters(app.store.works().single { it.title == "Kaiju No. 8" }.id).single()
        KavitaChapterFiles(client, cache, downloads).download(storedChapter, stillWanted = { true }) { "https://a.example" to "key-of-a-1234" }
        assertTrue(sync.isDownloaded(storedChapter))
        app.store.queueProgress(storedChapter.id, page = 12, at = Instant.parse("2026-12-16T12:00:00Z"))

        val folder = FolderInMemory(app, localTitles).apply { chosen = localTitles.isNotEmpty() }
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, access, sync, "test-device", app.restores) }
        return access to sync
    }

    @Test
    fun `dado o Kavita conectado, então Ajustes mostra Desconectar o Kavita, a confirmação traz os números e a escolha de apagar, e confirmar mantendo deixa as obras na Biblioteca`() {
        val (access, _) = setupConnected()

        openTab(R.string.nav_settings)
        waitFor(app.getString(R.string.kavita_disconnect))
        compose.onNodeWithText(app.getString(R.string.kavita_disconnect)).performClick()

        waitFor(app.getString(R.string.kavita_disconnect_title))
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.kavita_disconnect_keeps_works, 2, 2), substring = true).assertExists()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.kavita_disconnect_keeps_downloads, 1, 1), substring = true).assertExists()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.kavita_disconnect_pending, 1, 1), substring = true).assertExists()
        compose.onNodeWithText(app.getString(R.string.kavita_disconnect_delete_choice)).assertIsOff()

        compose.onNodeWithText(app.getString(R.string.kavita_disconnect_confirm)).performClick()

        waitUntilGone(app.getString(R.string.kavita_disconnect_title))
        waitFor(app.getString(R.string.kavita_disconnected_kept))
        compose.onNodeWithText(app.getString(R.string.undo)).assertDoesNotExist()
        waitUntilGone(app.getString(R.string.kavita_disconnect))
        assertNull(app.store.kavitaServer())
        assertEquals(StoredKavitaKey.Absent, access.storedKey())

        openTab(R.string.nav_library)
        waitFor("Kaiju No. 8")
        compose.onNodeWithText("Solo Leveling").assertExists()
    }

    @Test
    fun `dado o Kavita conectado e uma obra da pasta, quando confirmo desconectar marcando apagar, então as obras do Kavita saem da Biblioteca e a obra da pasta fica`() {
        setupConnected(localTitles = listOf("Sakamoto Days"))

        openTab(R.string.nav_settings)
        waitFor(app.getString(R.string.kavita_disconnect))
        compose.onNodeWithText(app.getString(R.string.kavita_disconnect)).performClick()

        waitFor(app.getString(R.string.kavita_disconnect_title))
        compose.onNodeWithText(app.getString(R.string.kavita_disconnect_delete_choice)).performClick()
        compose.onNodeWithText(app.getString(R.string.kavita_disconnect_delete_choice)).assertIsOn()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.kavita_disconnect_deletes_works, 2, 2), substring = true).assertExists()
        compose.onNodeWithText(app.resources.getQuantityString(R.plurals.kavita_disconnect_deletes_downloads, 1, 1), substring = true).assertExists()

        compose.onNodeWithText(app.getString(R.string.kavita_disconnect_confirm_delete)).performClick()

        waitUntilGone(app.getString(R.string.kavita_disconnect_title))
        waitFor(app.getString(R.string.kavita_disconnected_deleted))
        compose.onNodeWithText(app.getString(R.string.undo)).assertDoesNotExist()

        openTab(R.string.nav_library)
        waitFor("Sakamoto Days")
        compose.onNodeWithText("Kaiju No. 8").assertDoesNotExist()
        compose.onNodeWithText("Solo Leveling").assertDoesNotExist()
    }

    @Test
    fun `dado o Kavita desconectado, então a Obra de uma obra do Kavita não oferece Baixar`() {
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita("server-1", listOf(ImportedWork("12", "Kaiju No. 8", WorkType.COMICS, null, 2, listOf(chapter))))
        assertNull(app.store.kavitaServer())
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }

        openTab(R.string.nav_library)
        waitFor("Kaiju No. 8")
        compose.onNodeWithText("Kaiju No. 8").performClick()
        waitFor("Cap. 1")

        compose.onNodeWithText(app.getString(R.string.download)).assertDoesNotExist()
        compose.onNodeWithText("Cap. 1").performTouchInput { longClick() }
        waitFor(app.resources.getQuantityString(R.plurals.selection_count, 1, 1))
        compose.onNodeWithText(app.getString(R.string.download)).assertDoesNotExist()
    }

    @Test
    fun `dado uma obra mantida não adotada e um Kavita conectado, então a Obra não oferece Baixar`() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4", accountId = 1) }) { secret }
        val cache = File(app.cacheDir, "unadopted-cache")
        val downloads = File(app.filesDir, "unadopted-downloads")
        val client = object : KavitaClient() {
            override fun libraries(address: String, key: String): List<RemoteLibrary> = throw IOException("Offline")
        }
        val sync = KavitaSync(app.store, access, cache, client, downloadFolder = downloads)
        sync.connect("https://a.example", "key-of-a-1234")
        val firstServer = checkNotNull(app.store.kavitaServer()).id
        app.store.markLibraries(firstServer, listOf(2))
        val kaijuChapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita(firstServer, listOf(ImportedWork("12", "Kaiju No. 8", WorkType.COMICS, null, 2, listOf(kaijuChapter))))

        sync.disconnect(deleteWorks = false)
        assertNull(app.store.kavitaServer())

        assertEquals(KavitaConnection.Connected("0.9.1.4", accountId = 1), sync.connect("https://a.example", "key-of-a-1234"))
        val reconnectedServer = checkNotNull(app.store.kavitaServer()).id
        app.store.markLibraries(reconnectedServer, listOf(3))
        val berserkChapter = ImportedChapter("201", "Cap. 10", UnitKind.CHAPTER, 10.0, ChapterFormat.ARCHIVE, "25|100", 25, "Cap. 10.cbz", 9)
        app.store.importKavita(reconnectedServer, listOf(ImportedWork("20", "Berserk", WorkType.COMICS, null, 3, listOf(berserkChapter))))

        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, access, sync, "test-device", app.restores) }

        openTab(R.string.nav_library)
        waitFor("Berserk")
        compose.onNodeWithText("Berserk").performClick()
        waitFor("Cap. 10")
        waitFor(app.getString(R.string.download))
        compose.onNodeWithText(app.getString(R.string.back)).performClick()

        waitFor("Kaiju No. 8")
        compose.onNodeWithText("Kaiju No. 8").performClick()
        waitFor("Cap. 1")
        compose.waitForIdle()

        compose.onNodeWithText(app.getString(R.string.download)).assertDoesNotExist()
        compose.onNodeWithText("Cap. 1").performTouchInput { longClick() }
        waitFor(app.resources.getQuantityString(R.plurals.selection_count, 1, 1))
        compose.onNodeWithText(app.getString(R.string.download)).assertDoesNotExist()
    }
}
