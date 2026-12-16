package app.kamayoq.android

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.downloads.DownloadNetwork
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class DownloadWifiOnlyTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private val downloadCalls = CopyOnWriteArrayList<String>()

    @Volatile
    private var failDownloads = false

    private val client = object : KavitaClient() {
        override fun libraries(address: String, key: String): List<RemoteLibrary> =
            throw IOException("No network in this test")

        override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
            throw IOException("No network in this test")

        override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
            downloadCalls += chapterId
            if (failDownloads) throw IOException("Offline in this test")
            target.writeText("pages of $chapterId")
        }
    }

    private fun simulateCellular() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val network = checkNotNull(connectivity.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(network, capabilities)
    }

    private fun simulateMeteredWifi() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val network = checkNotNull(connectivity.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(network, capabilities)
    }

    private fun simulateUnmeteredWifi() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val network = checkNotNull(connectivity.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(connectivity).setNetworkCapabilities(network, capabilities)
    }

    private fun simulateOffline() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(connectivity).clearAllNetworks()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun openTab(label: Int) {
        val matcher = hasText(app.getString(label)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
    }

    private fun openSettings() {
        openTab(R.string.nav_settings)
        waitFor(app.getString(R.string.settings_title))
    }

    private fun scrollTo(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            val lists = compose.onAllNodes(hasScrollToIndexAction())
            if (lists.fetchSemanticsNodes().isNotEmpty()) {
                lists[0].performScrollToNode(matcher)
            }
        }
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
    }

    private fun kavitaWork(title: String, chapterCount: Int = 3): Pair<String, KavitaSync> {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val sync = KavitaSync(
            app.store,
            access,
            File(app.cacheDir, "wifi-only-cache"),
            client,
            downloadFolder = File(app.filesDir, "wifi-only-downloads"),
        )
        sync.connect("https://a.example", "key-of-a-1234")
        val chapters = (1..chapterCount).map { number ->
            ImportedChapter("9$number", "Cap. $number", UnitKind.CHAPTER, number.toDouble(), ChapterFormat.ARCHIVE, "20|100", 20, "Cap. $number.cbz", 7)
        }
        app.store.importKavita(checkNotNull(app.store.kavitaServer()).id, listOf(ImportedWork("12", title, WorkType.COMICS, null, 2, chapters)))
        val workId = app.store.works().single { it.title == title }.id
        return workId to sync
    }

    // Persistence of the device-local preference.

    @Test
    fun `dado a preferência de baixar só no Wi-Fi, quando mudo o valor, então começa desligada e guarda entre instâncias`() {
        val prefs = DownloadPreferences(app)
        assertFalse(prefs.wifiOnly())

        prefs.setWifiOnly(true)
        assertTrue(prefs.wifiOnly())
        assertTrue(DownloadPreferences(app).wifiOnly())

        prefs.setWifiOnly(false)
        assertFalse(DownloadPreferences(app).wifiOnly())
    }

    // Android network classification via NET_CAPABILITY_NOT_METERED.

    @Test
    fun `dado a rede ativa do Android como celular, quando consulto a rede de download, então classifica como medida`() {
        simulateCellular()

        assertEquals(DownloadNetwork.METERED, currentDownloadNetwork(app))
    }

    @Test
    fun `dado um Wi-Fi marcado como medido no Android, quando consulto a rede de download, então classifica como medida`() {
        simulateMeteredWifi()

        assertEquals(DownloadNetwork.METERED, currentDownloadNetwork(app))
    }

    @Test
    fun `dado um Wi-Fi sem medição no Android, quando consulto a rede de download, então classifica como sem medição`() {
        simulateUnmeteredWifi()

        assertEquals(DownloadNetwork.UNMETERED, currentDownloadNetwork(app))
    }

    @Test
    fun `dado nenhuma rede ativa no Android, quando consulto a rede de download, então classifica como sem rede`() {
        simulateOffline()

        assertEquals(DownloadNetwork.OFFLINE, currentDownloadNetwork(app))
    }

    // SettingsScreen switch: value shown underneath, accessibility role and target, toggle callback.

    @Test
    fun `dado Ajustes com Baixar só no Wi-Fi desligado, então mostra o interruptor desligado com o valor atual e alvo de ao menos 44 dp`() {
        var changed: Boolean? = null
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = false,
                    folderReadable = false,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    downloadWifiOnly = false,
                    onDownloadWifiOnlyChange = { changed = it },
                )
            }
        }

        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertHeightIsAtLeast(44.dp)
            .assertIsOff()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_off)).assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_on)).assertDoesNotExist()

        compose.onNode(toggle).performClick()

        assertEquals(true, changed)
    }

    @Test
    fun `dado Ajustes com Baixar só no Wi-Fi ligado, então mostra o interruptor ligado com o valor atual e envia desligado ao tocar`() {
        var changed: Boolean? = null
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = false,
                    folderReadable = false,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    downloadWifiOnly = true,
                    onDownloadWifiOnlyChange = { changed = it },
                )
            }
        }

        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle).assertIsOn()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_on)).assertExists()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_off)).assertDoesNotExist()

        compose.onNode(toggle).performClick()

        assertEquals(false, changed)
    }

    @Test
    fun `dado o app em Ajustes, quando ligo Baixar só no Wi-Fi, então guarda a preferência e continua ligado ao voltar aos Ajustes`() {
        val folder = FolderInMemory(app, listOf("Sakamoto Days"))
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }
        openSettings()

        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle).assertIsOff()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_off)).assertExists()

        compose.onNode(toggle).performClick()

        waitFor(app.getString(R.string.settings_download_wifi_only_on))
        compose.onNode(toggle).assertIsOn()
        assertTrue(DownloadPreferences(app).wifiOnly())

        openTab(R.string.nav_library)
        openSettings()
        scrollTo(toggle)
        compose.onNode(toggle).assertIsOn()
        compose.onNodeWithText(app.getString(R.string.settings_download_wifi_only_on)).assertExists()
    }

    // Work screen: explicit Download blocked on cellular, allowed on unmetered Wi-Fi.

    @Test
    fun `dado Baixar só no Wi-Fi ligado e rede celular, quando toco em Baixar na Obra, então não chama o download e mostra o aviso`() {
        simulateCellular()
        val (workId, sync) = kavitaWork("Gantz")
        compose.setContent {
            KamayoqTheme {
                WorkScreen(
                    store = app.store,
                    covers = app.covers,
                    kavitaSync = sync,
                    workId = workId,
                    listState = rememberLazyListState(),
                    progressVersion = 0,
                    news = emptyMap(),
                    readingSince = null,
                    onNoticed = {},
                    onOpenChapter = {},
                    onBack = {},
                    downloadWifiOnly = true,
                )
            }
        }
        waitFor("Cap. 1")

        compose.onNode(hasText(app.getString(R.string.download)) and !hasAnyAncestor(hasTestTag(SELECTION_BAR))).performClick()
        waitFor(app.getString(R.string.download_sheet_title))
        compose.onNode(hasText(app.getString(R.string.download_all))).performClick()

        waitFor(app.getString(R.string.download_wifi_only_blocked))
        assertEquals(emptyList<String>(), downloadCalls)
        assertEquals(listOf(false, false, false), app.store.chapters(workId).map { sync.isDownloaded(it) })
    }

    @Test
    fun `dado Baixar só no Wi-Fi ligado e rede celular, quando baixo pela seleção na Obra, então não chama o download e mostra o aviso`() {
        simulateCellular()
        val (workId, sync) = kavitaWork("Gantz")
        compose.setContent {
            KamayoqTheme {
                WorkScreen(
                    store = app.store,
                    covers = app.covers,
                    kavitaSync = sync,
                    workId = workId,
                    listState = rememberLazyListState(),
                    progressVersion = 0,
                    news = emptyMap(),
                    readingSince = null,
                    onNoticed = {},
                    onOpenChapter = {},
                    onBack = {},
                    downloadWifiOnly = true,
                )
            }
        }
        waitFor("Cap. 2")

        compose.onNode(hasText("Cap. 2")).performTouchInput { longClick() }
        compose.onNode(hasText(app.getString(R.string.download)) and hasAnyAncestor(hasTestTag(SELECTION_BAR))).performClick()

        waitFor(app.getString(R.string.download_wifi_only_blocked))
        assertEquals(emptyList<String>(), downloadCalls)
        assertEquals(listOf(false, false, false), app.store.chapters(workId).map { sync.isDownloaded(it) })
    }

    @Test
    fun `dado Baixar só no Wi-Fi ligado e rede sem medição, quando toco em Baixar na Obra, então baixa normalmente`() {
        simulateUnmeteredWifi()
        val (workId, sync) = kavitaWork("Gantz")
        compose.setContent {
            KamayoqTheme {
                WorkScreen(
                    store = app.store,
                    covers = app.covers,
                    kavitaSync = sync,
                    workId = workId,
                    listState = rememberLazyListState(),
                    progressVersion = 0,
                    news = emptyMap(),
                    readingSince = null,
                    onNoticed = {},
                    onOpenChapter = {},
                    onBack = {},
                    downloadWifiOnly = true,
                )
            }
        }
        waitFor("Cap. 1")

        compose.onNode(hasText(app.getString(R.string.download)) and !hasAnyAncestor(hasTestTag(SELECTION_BAR))).performClick()
        waitFor(app.getString(R.string.download_sheet_title))
        compose.onNode(hasText(app.getString(R.string.download_all))).performClick()

        waitFor(app.resources.getQuantityString(R.plurals.download_started, 3, 3))
        compose.waitUntil(10_000) { app.store.chapters(workId).all { sync.isDownloaded(it) } }
        assertEquals(listOf("91", "92", "93"), downloadCalls)
    }

    // End-to-end through LibraryApp: Settings -> Work screen, Settings -> Arrived on Home, and reading unaffected.

    @Test
    fun `dado Baixar só no Wi-Fi ligado nos Ajustes e rede celular, quando peço Baixar na Obra pelo app, então não chama o download e mostra o aviso`() {
        simulateCellular()
        val (workId, sync) = kavitaWork("Gantz")
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, sync, "test-device", app.restores, app.covers)
        }
        openSettings()
        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle).performClick()
        waitFor(app.getString(R.string.settings_download_wifi_only_on))

        openTab(R.string.nav_library)
        waitFor("Gantz")
        compose.onNodeWithText("Gantz").performClick()
        waitFor("Cap. 1")
        compose.onNode(hasText(app.getString(R.string.download)) and !hasAnyAncestor(hasTestTag(SELECTION_BAR))).performClick()
        waitFor(app.getString(R.string.download_sheet_title))
        compose.onNode(hasText(app.getString(R.string.download_all))).performClick()

        waitFor(app.getString(R.string.download_wifi_only_blocked))
        assertEquals(emptyList<String>(), downloadCalls)
        assertEquals(listOf(false, false, false), app.store.chapters(workId).map { sync.isDownloaded(it) })
    }

    @Test
    fun `dado Baixar só no Wi-Fi ligado nos Ajustes e rede celular, quando toco em Baixar no Chegou do Início, então não chama o download e mostra o aviso`() {
        simulateCellular()
        val (workId, sync) = kavitaWork("Gantz", chapterCount = 1)
        app.store.setReadingState(workId, ReadingState.READING)
        val cap1 = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 1.cbz", 7)
        val cap2 = ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 2.cbz", 7)
        app.store.importKavita(
            checkNotNull(app.store.kavitaServer()).id,
            listOf(ImportedWork("12", "Gantz", WorkType.COMICS, null, 2, listOf(cap1, cap2))),
            at = Instant.now(),
        )
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, sync, "test-device", app.restores, app.covers)
        }
        openSettings()
        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle).performClick()
        waitFor(app.getString(R.string.settings_download_wifi_only_on))

        openTab(R.string.nav_home)
        waitFor(app.getString(R.string.home_arrived_title))
        compose.onNodeWithContentDescription(app.getString(R.string.home_arrived_show, "Gantz")).performClick()
        waitFor("Cap. 2")
        compose.onNodeWithContentDescription(app.getString(R.string.home_download, "Cap. 2")).performClick()

        waitFor(app.getString(R.string.download_wifi_only_blocked))
        assertEquals(emptyList<String>(), downloadCalls)
        assertFalse(sync.isDownloaded(app.store.chapters(workId).last()))
    }

    @Test
    fun `dado Baixar só no Wi-Fi ligado nos Ajustes e rede celular, quando abro um capítulo do Kavita para ler, então o app tenta buscar normalmente sem bloquear`() {
        simulateCellular()
        failDownloads = true
        val (_, sync) = kavitaWork("Gantz", chapterCount = 1)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores, app.covers)
        }
        openSettings()
        val toggle = hasText(app.getString(R.string.settings_download_wifi_only)) and isToggleable()
        scrollTo(toggle)
        compose.onNode(toggle).performClick()
        waitFor(app.getString(R.string.settings_download_wifi_only_on))

        openTab(R.string.nav_library)
        waitFor("Gantz")
        compose.onNodeWithText("Gantz").performClick()
        waitFor("Cap. 1")
        compose.onNodeWithText("Cap. 1").performClick()

        waitFor(app.getString(R.string.reader_download_failed))
        assertEquals(listOf("91"), downloadCalls)
        compose.onNodeWithText(app.getString(R.string.download_wifi_only_blocked)).assertDoesNotExist()
    }
}
