package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteLibrary
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.BasisPoints
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.SyncItem
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

// Slice 8, step 3: the conflict bottom sheet in the reader and on the Work screen.
@RunWith(RobolectricTestRunner::class)
class ConflictSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localAt = Instant.parse("2026-10-10T23:14:00Z")

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(description: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(label: String, timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty() }

    private fun showReaderControls() {
        val label = text(R.string.reader_show_controls)
        compose.onNode(
            SemanticsMatcher("has the action '$label'") {
                it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == label
            },
        ).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun tap(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
        compose.onNode(matcher).performClick()
    }

    private fun tapText(label: String) = tap(hasText(label))

    private fun optionCard(sideRes: Int): SemanticsMatcher =
        hasText(text(sideRes), substring = true) and isSelectable()

    private fun pressBack() = compose.runOnUiThread {
        // ModalBottomSheet runs inside its own ComponentDialog window, which receives Back before the Activity.
        val dialog = ShadowDialog.getLatestDialog()
        if (dialog != null && dialog.isShowing && dialog is OnBackPressedDispatcherOwner) {
            dialog.onBackPressedDispatcher.onBackPressed()
        } else {
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
    }

    // Material 3 accessibility: a snackbar with Undo must not auto-dismiss while untouched.
    private fun passThirtySeconds() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.mainClock.advanceTimeBy(30_000L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    private fun writeCbz(target: File, pages: Int) {
        ZipOutputStream(target.outputStream()).use { zip ->
            for (index in 1..pages) {
                zip.putNextEntry(ZipEntry("%03d.png".format(index)))
                zip.write(byteArrayOf(0))
                zip.closeEntry()
            }
        }
    }

    private fun sampleHereOption(): ConflictOption = ConflictOption(
        side = ConflictSide.HERE,
        position = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20)),
        date = conflictDateText(localAt),
        device = text(R.string.conflict_device_this),
        moreRecent = true,
        furtherAhead = false,
    )

    private fun sampleRemoteOption(): ConflictOption = ConflictOption(
        side = ConflictSide.REMOTE,
        position = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_end)),
        date = conflictDateText(remoteAt),
        device = text(R.string.conflict_device_other),
        moreRecent = false,
        furtherAhead = true,
    )

    private fun setupReaderComicConflict(
        cacheName: String,
        serveFile: Boolean,
        queueLocalOutbox: Boolean = false,
        onSaveProgress: () -> Unit = {},
    ): Pair<String, String> {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        var serverPage = 12
        val client = object : KavitaClient() {
            override fun progress(address: String, key: String, chapterId: Int) =
                RemoteProgress(serverPage, "2026-10-08T15:00:00")

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                serverPage = page
                onSaveProgress()
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                if (serveFile) writeCbz(target, pages = 40) else throw IOException("No network")
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita(server, listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Obra dividida" }
        val stored = app.store.chapters(work.id).single()
        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        if (queueLocalOutbox) app.store.queueProgress(stored.id, 3, localAt)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor("Obra dividida")
        compose.onNodeWithText("Obra dividida").performClick()
        waitFor("Cap. 1")
        return work.id to stored.id
    }

    private fun setupReaderBookConflict(
        cacheName: String,
        remotePage: Int = 3,
        pageCount: Int = 5,
        remoteMarker: String? = "//body/p[4]",
        onSaveProgress: () -> Unit = {},
    ): Pair<String, String> {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        var serverPage = remotePage
        var serverMarker = remoteMarker
        val client = object : KavitaClient() {
            override fun progress(address: String, key: String, chapterId: Int) =
                RemoteProgress(serverPage, "2026-10-08T15:00:00", serverMarker)

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                serverPage = page
                serverMarker = marker
                onSaveProgress()
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) =
                throw IOException("No network")
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapter = ImportedChapter("93", "Vol. 1", UnitKind.VOLUME, null, ChapterFormat.EPUB, "$pageCount|100", pageCount, "Livro.epub", 7)
        app.store.importKavita(server, listOf(ImportedWork("14", "Livro dividido", WorkType.BOOKS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Livro dividido" }
        val stored = app.store.chapters(work.id).single()
        val here = TextPosition(1, pageCount, "epubcfi(/6/4!/4/2/1:0)", checkNotNull(BasisPoints.fromFraction(0.3)), localAt, "phone-a")
        app.store.saveProgress(stored.id, ChapterProgress(null, here, 0), marker = "//body/p[2]")
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor("Livro dividido")
        compose.onNodeWithText("Livro dividido").performClick()
        waitFor("Vol. 1")
        return work.id to stored.id
    }

    private fun setupWorkCrossChapterConflict(): Triple<String, String, String> {
        val chapters = listOf(
            ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 3.cbz", 7),
            ImportedChapter("94", "Cap. 1430", UnitKind.CHAPTER, 1430.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1430.cbz", 7),
        )
        app.store.importKavita(
            "server-1",
            listOf(ImportedWork("12", "Release That Witch", WorkType.COMICS, null, 2, chapters)),
        )
        val work = app.store.works().single { it.title == "Release That Witch" }
        val (ch3, ch1430) = app.store.chapters(work.id)
        app.store.saveProgress(ch3.id, ChapterProgress(null, StripPosition(4, 20, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(ch3.id)
        // Kavita stopped mid-chapter (not at the end), so Continue lands on Cap. 1430 by the 20/11 rule.
        app.store.adoptRemote(ch1430.id, 19, 40, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(ch1430.id, localMoved = true, before = before)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor("Release That Witch")
        compose.onNodeWithText("Release That Witch").performClick()
        return Triple(work.id, ch3.id, ch1430.id)
    }

    // ConflictSheet composable: both options with date, device, badges, nothing preselected, book hint, dismiss.

    @Test
    fun `dado a folha do conflito aberta, então mostra as duas posições com data, aparelho e marcas de informação, nada pré-marcado e botão principal desativado`() {
        val here = sampleHereOption()
        val remote = sampleRemoteOption()
        val chosen = mutableListOf<ConflictSide>()
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(here = here, remote = remote, onConfirm = { chosen += it }, onDecideLater = {})
            }
        }

        compose.onNodeWithText(text(R.string.conflict_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conflict_hint)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conflict_hint_book)).assertDoesNotExist()

        compose.onAllNodes(isSelectable()).assertCountEquals(2)
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(here.position, substring = true))
            .assert(hasText(here.date, substring = true))
            .assert(hasText(here.device, substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remote.position, substring = true))
            .assert(hasText(remote.date, substring = true))
            .assert(hasText(remote.device, substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))

        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.conflict_decide_later)).assertIsDisplayed().assertIsEnabled()
        assertEquals(emptyList<ConflictSide>(), chosen)

        compose.onNode(hasContentDescription(text(R.string.sheet_handle)), useUnmergedTree = true)
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `dado a folha do conflito sem escolha, quando toco em uma posição, então ela fica marcada e o botão principal muda para Continuar daqui e confirma`() {
        val chosen = mutableListOf<ConflictSide>()
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(
                    here = sampleHereOption(),
                    remote = sampleRemoteOption(),
                    onConfirm = { chosen += it },
                    onDecideLater = {},
                )
            }
        }

        tap(optionCard(R.string.conflict_side_kavita))

        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsSelected()
        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsDisplayed().assertIsEnabled()

        tapText(text(R.string.conflict_continue_here))

        assertEquals(listOf(ConflictSide.REMOTE), chosen)
    }

    @Test
    fun `dado a folha do conflito sem escolha, quando escolho este aparelho e confirmo, então confirma este aparelho`() {
        val chosen = mutableListOf<ConflictSide>()
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(
                    here = sampleHereOption(),
                    remote = sampleRemoteOption(),
                    onConfirm = { chosen += it },
                    onDecideLater = {},
                )
            }
        }

        tap(optionCard(R.string.conflict_side_here))

        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsSelected()
        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsDisplayed().assertIsEnabled()

        tapText(text(R.string.conflict_continue_here))

        assertEquals(listOf(ConflictSide.HERE), chosen)
    }

    @Test
    fun `dado a folha do conflito de livro, então mostra seções, fim do livro e avisa que a outra posição não fica guardada`() {
        val here = ConflictOption(
            side = ConflictSide.HERE,
            position = text(R.string.position_section, 2, 3),
            date = conflictDateText(localAt),
            device = text(R.string.conflict_device_this),
        )
        val remote = ConflictOption(
            side = ConflictSide.REMOTE,
            position = text(R.string.position_book_end),
            date = conflictDateText(remoteAt),
            device = text(R.string.conflict_device_other),
        )
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(
                    here = here,
                    remote = remote,
                    book = true,
                    onConfirm = {},
                    onDecideLater = {},
                )
            }
        }

        compose.onNodeWithText(text(R.string.conflict_hint_book)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conflict_hint)).assertDoesNotExist()
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_section, 2, 3), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_book_end), substring = true))
    }

    @Test
    fun `dado a folha do conflito aberta, quando toco em Decidir depois, então fecha sem confirmar escolha`() {
        var confirmed: ConflictSide? = null
        var decidedLater = false
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(
                    here = sampleHereOption(),
                    remote = sampleRemoteOption(),
                    onConfirm = { confirmed = it },
                    onDecideLater = { decidedLater = true },
                )
            }
        }

        tapText(text(R.string.conflict_decide_later))

        assertTrue(decidedLater)
        assertNull(confirmed)
    }

    @Test
    fun `dado a folha do conflito aberta, quando aperto Voltar do Android, então fecha como Decidir depois sem confirmar escolha`() {
        var confirmed: ConflictSide? = null
        var decidedLater = false
        compose.setContent {
            KamayoqTheme {
                ConflictSheet(
                    here = sampleHereOption(),
                    remote = sampleRemoteOption(),
                    onConfirm = { confirmed = it },
                    onDecideLater = { decidedLater = true },
                )
            }
        }
        compose.onNodeWithText(text(R.string.conflict_title)).assertIsDisplayed()

        pressBack()
        compose.waitForIdle()

        assertTrue(decidedLater)
        assertNull(confirmed)
    }

    @Test
    fun `dado uma data em UTC, quando formato para a folha do conflito em fuso local, então mostra a hora local da leitura`() {
        val utc = conflictDateText(localAt, ZoneId.of("UTC"))
        val saoPaulo = conflictDateText(localAt, ZoneId.of("America/Sao_Paulo"))

        assertNotEquals(utc, saoPaulo)
    }

    // ReaderHost: same-chapter conflict (comic and book), Decide later keeps conflict, Undo restores conflict.

    @Test
    fun `dado um conflito no leitor, quando abro o capítulo, então a folha mostra posições com data, aparelho e marcas, nada pré-marcado, e Decidir depois mantém o conflito`() {
        val (workId, chapterId) = setupReaderComicConflict("conflict-sheet-later", serveFile = false)

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_title))

        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_page, 4, 40), substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_page, 13, 40), substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        waitFor("Cap. 1")
        assertEquals(3, app.store.progress(chapterId).position?.strip()?.page)
        assertTrue(app.store.alternatives(workId).isEmpty())

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
    }

    @Test
    fun `dado um conflito no leitor, quando escolho a posição do Kavita e confirmo, então aparece o aviso com Desfazer e Desfazer volta ao conflito como estava`() {
        val (workId, chapterId) = setupReaderComicConflict("conflict-sheet-undo", serveFile = true)

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_title))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()

        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.progress(chapterId).position?.strip()?.page == 12 }
        val notice = text(R.string.conflict_used_kavita, text(R.string.position_page, 13, 40))
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) { app.store.progress(chapterId).position?.strip()?.page == 3 }
        assertTrue(app.store.alternatives(workId).isEmpty())
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
    }

    @Test
    fun `dado um conflito no leitor, quando escolho Neste aparelho e confirmo, então mantém a posição local, mostra aviso com Desfazer e Desfazer volta ao conflito`() {
        val (workId, chapterId) = setupReaderComicConflict("conflict-sheet-here-undo", serveFile = true, queueLocalOutbox = true)

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) {
            app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.page == 12 } &&
                app.store.syncItem(chapterId)?.agreedPage == 12
        }
        assertEquals(3, app.store.progress(chapterId).position?.strip()?.page)
        assertNull(app.store.syncItem(chapterId)?.outboxState)
        val notice = text(R.string.conflict_kept_here, text(R.string.position_page, 4, 40))
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.alternatives(workId).isEmpty() && app.store.syncItem(chapterId)?.agreedPage == null
        }
        assertEquals(3, app.store.progress(chapterId).position?.strip()?.page)
        assertEquals(3, app.store.syncItem(chapterId)?.outboxPage)
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
    }

    @Test
    fun `dado um conflito cujo download falha depois de escolher Neste aparelho, então o aviso com Desfazer aparece na tela de falha sem enviar ao Kavita e Desfazer volta ao conflito`() {
        var savedToKavita = 0
        val (workId, chapterId) = setupReaderComicConflict(
            "conflict-sheet-download-failed",
            serveFile = false,
            onSaveProgress = { savedToKavita++ },
        )

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_here))
        tapText(text(R.string.conflict_continue_here))

        waitFor(text(R.string.reader_download_failed))
        val notice = text(R.string.conflict_kept_here, text(R.string.position_page, 4, 40))
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()
        assertEquals(0, savedToKavita)

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.alternatives(workId).isEmpty() && app.store.syncItem(chapterId)?.agreedPage == null
        }
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        assertEquals(0, savedToKavita)
    }

    @Test
    fun `dado o aviso com Desfazer depois da escolha no leitor, quando a leitura avança uma página, então o aviso fecha e mantém a leitura nova`() {
        val (_, chapterId) = setupReaderComicConflict("conflict-sheet-advance", serveFile = true)

        compose.onNodeWithText("Cap. 1").performClick()
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_kavita))
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.progress(chapterId).position?.strip()?.page == 12 }
        val notice = text(R.string.conflict_used_kavita, text(R.string.position_page, 13, 40))
        waitFor(notice)
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(13)

        compose.waitUntil(10_000) { app.store.progress(chapterId).position?.strip()?.page == 13 }
        waitUntilGone(notice)
        compose.onNodeWithText(text(R.string.undo)).assertDoesNotExist()
    }

    @Test
    fun `dado um conflito num livro do Kavita, quando abro o volume, então a folha mostra as seções com data e aparelho e avisa que a outra posição não fica guardada`() {
        setupReaderBookConflict("book-conflict-sheet")

        compose.onNodeWithText("Vol. 1").performClick()
        waitFor(text(R.string.conflict_title))

        compose.onNodeWithText(text(R.string.conflict_hint_book)).assertIsDisplayed()
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_section, 2, 5), substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_section, 4, 5), substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
    }

    @Test
    fun `dado um conflito num livro do Kavita no fim do livro, quando abro o volume, então a folha mostra seção e fim do livro sem pré-seleção`() {
        setupReaderBookConflict("book-conflict-end", remotePage = 3, pageCount = 3, remoteMarker = null)

        compose.onNodeWithText("Vol. 1").performClick()
        waitFor(text(R.string.conflict_title))

        compose.onNodeWithText(text(R.string.conflict_hint_book)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conflict_hint)).assertDoesNotExist()
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_section, 2, 3), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(text(R.string.position_book_end), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
    }

    @Test
    fun `dado um conflito num livro do Kavita, quando escolho No Kavita e confirmo, então aplica a seção e o marcador e Desfazer volta ao conflito`() {
        val (_, chapterId) = setupReaderBookConflict("book-conflict-remote-undo")

        compose.onNodeWithText("Vol. 1").performClick()
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { (app.store.progress(chapterId).position as? TextPosition)?.section == 3 }
        assertEquals("//body/p[4]", app.store.agreedMarker(chapterId))
        assertNull(app.store.syncItem(chapterId)?.outboxState)
        waitFor(text(R.string.reader_download_failed))
        val notice = text(R.string.conflict_used_kavita, text(R.string.position_section, 4, 5))
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) { (app.store.progress(chapterId).position as? TextPosition)?.section == 1 }
        assertNull(app.store.agreedMarker(chapterId))
        assertEquals("//body/p[2]", app.store.syncItem(chapterId)?.outboxMarker)
        assertEquals("epubcfi(/6/4!/4/2/1:0)", (app.store.progress(chapterId).position as? TextPosition)?.cfi)
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
    }

    @Test
    fun `dado um conflito num livro do Kavita, quando escolho Neste aparelho e confirmo, então mantém a seção local sem enviar antes do Desfazer e Desfazer volta ao conflito`() {
        var savedToKavita = 0
        val (_, chapterId) = setupReaderBookConflict(
            "book-conflict-here-undo",
            onSaveProgress = { savedToKavita++ },
        )

        compose.onNodeWithText("Vol. 1").performClick()
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.agreedMarker(chapterId) == "//body/p[4]" }
        assertEquals(1, (app.store.progress(chapterId).position as? TextPosition)?.section)
        assertEquals("//body/p[2]", app.store.syncItem(chapterId)?.outboxMarker)
        waitFor(text(R.string.reader_download_failed))
        val notice = text(R.string.conflict_kept_here, text(R.string.position_section, 2, 5))
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()
        assertEquals(0, savedToKavita)

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) { app.store.agreedMarker(chapterId) == null }
        assertEquals(1, (app.store.progress(chapterId).position as? TextPosition)?.section)
        assertEquals("//body/p[2]", app.store.syncItem(chapterId)?.outboxMarker)
        assertEquals(0, savedToKavita)
        waitFor(text(R.string.conflict_choose_position))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
        compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
        compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
    }

    private fun setupGatedReaderComicConflict(
        cacheName: String,
        serveFile: Boolean,
        downloadStarted: CountDownLatch,
        releaseDownload: CountDownLatch,
        secondProgressStarted: CountDownLatch,
        releaseSecondProgress: CountDownLatch,
        serverPage: AtomicInteger,
        savedToKavita: AtomicInteger,
    ): Pair<String, String> {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val progressCalls = AtomicInteger(0)
        val client = object : KavitaClient() {
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress {
                if (progressCalls.incrementAndGet() == 2) {
                    secondProgressStarted.countDown()
                    releaseSecondProgress.await(10, TimeUnit.SECONDS)
                }
                return RemoteProgress(serverPage.get(), "2026-10-08T15:00:00")
            }

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                serverPage.set(page)
                savedToKavita.incrementAndGet()
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                downloadStarted.countDown()
                releaseDownload.await(10, TimeUnit.SECONDS)
                if (serveFile) writeCbz(target, pages = 40) else throw IOException("No network")
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita(server, listOf(ImportedWork("12", "Obra dividida", WorkType.COMICS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Obra dividida" }
        val stored = app.store.chapters(work.id).single()
        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor("Obra dividida")
        compose.onNodeWithText("Obra dividida").performClick()
        waitFor("Cap. 1")
        return work.id to stored.id
    }

    @Test
    fun `dado uma reabertura pós-escolha que falha enquanto carrega, quando toco Desfazer antes da falha, então não pinta a falha nem envia ao Kavita e volta ao conflito`() {
        val downloadStarted = CountDownLatch(1)
        val releaseDownload = CountDownLatch(1)
        val secondProgressStarted = CountDownLatch(1)
        val releaseSecondProgress = CountDownLatch(1)
        val serverPage = AtomicInteger(12)
        val savedToKavita = AtomicInteger(0)
        try {
            val (workId, chapterId) = setupGatedReaderComicConflict(
                cacheName = "conflict-undo-loading-failed",
                serveFile = false,
                downloadStarted = downloadStarted,
                releaseDownload = releaseDownload,
                secondProgressStarted = secondProgressStarted,
                releaseSecondProgress = releaseSecondProgress,
                serverPage = serverPage,
                savedToKavita = savedToKavita,
            )

            compose.onNodeWithText("Cap. 1").performClick()
            waitFor(text(R.string.conflict_title))

            tap(optionCard(R.string.conflict_side_here))
            tapText(text(R.string.conflict_continue_here))

            compose.waitUntil(10_000) { downloadStarted.count == 0L }
            val notice = text(R.string.conflict_kept_here, text(R.string.position_page, 4, 40))
            waitFor(notice)

            tapText(text(R.string.undo))
            waitUntilGone(notice)
            compose.waitForIdle()

            releaseDownload.countDown()
            compose.waitUntil(10_000) { secondProgressStarted.count == 0L }
            compose.waitForIdle()

            compose.onNodeWithText(text(R.string.reader_download_failed)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.reader_opening)).assertIsDisplayed()
            assertEquals(0, savedToKavita.get())

            releaseSecondProgress.countDown()
            waitFor(text(R.string.conflict_choose_position))
            compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
            compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
            compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
            assertEquals(0, savedToKavita.get())
            assertEquals(12, serverPage.get())
            assertEquals(3, app.store.progress(chapterId).position?.strip()?.page)
            assertTrue(app.store.alternatives(workId).isEmpty())
            assertNull(app.store.syncItem(chapterId)?.agreedPage)
        } finally {
            releaseDownload.countDown()
            releaseSecondProgress.countDown()
        }
    }

    @Test
    fun `dado uma reabertura pós-escolha em andamento, quando toco Desfazer antes de abrir, então não abre na posição escolhida e volta ao conflito`() {
        val downloadStarted = CountDownLatch(1)
        val releaseDownload = CountDownLatch(1)
        val secondProgressStarted = CountDownLatch(1)
        val releaseSecondProgress = CountDownLatch(1)
        val serverPage = AtomicInteger(12)
        val savedToKavita = AtomicInteger(0)
        try {
            val (workId, chapterId) = setupGatedReaderComicConflict(
                cacheName = "conflict-undo-loading-success",
                serveFile = true,
                downloadStarted = downloadStarted,
                releaseDownload = releaseDownload,
                secondProgressStarted = secondProgressStarted,
                releaseSecondProgress = releaseSecondProgress,
                serverPage = serverPage,
                savedToKavita = savedToKavita,
            )

            compose.onNodeWithText("Cap. 1").performClick()
            waitFor(text(R.string.conflict_title))

            tap(optionCard(R.string.conflict_side_kavita))
            tapText(text(R.string.conflict_continue_here))

            compose.waitUntil(10_000) { downloadStarted.count == 0L }
            val notice = text(R.string.conflict_used_kavita, text(R.string.position_page, 13, 40))
            waitFor(notice)

            tapText(text(R.string.undo))
            waitUntilGone(notice)
            compose.waitForIdle()

            releaseDownload.countDown()
            compose.waitUntil(10_000) { secondProgressStarted.count == 0L }
            compose.waitForIdle()

            compose.onAllNodes(hasScrollToIndexAction()).assertCountEquals(0)
            compose.onNodeWithText(text(R.string.reader_download_failed)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.reader_opening)).assertIsDisplayed()

            releaseSecondProgress.countDown()
            waitFor(text(R.string.conflict_choose_position))
            compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()
            compose.onNode(optionCard(R.string.conflict_side_here)).assertIsNotSelected()
            compose.onNode(optionCard(R.string.conflict_side_kavita)).assertIsNotSelected()
            assertEquals(3, app.store.progress(chapterId).position?.strip()?.page)
            assertTrue(app.store.alternatives(workId).isEmpty())
            assertNull(app.store.syncItem(chapterId)?.agreedPage)
        } finally {
            releaseDownload.countDown()
            releaseSecondProgress.countDown()
        }
    }

    // WorkScreen: cross-chapter conflict (case 5), Decide later keeps conflict, Undo restores conflict.

    @Test
    fun `dado um conflito entre capítulos na Obra, quando abro a folha, então mostra os dois capítulos com posição, data, aparelho e marcas, nada pré-marcado, e Decidir depois mantém o conflito`() {
        val (workId, ch3Id, ch1430Id) = setupWorkCrossChapterConflict()

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        compose.onNodeWithText(text(R.string.continue_reading, "Cap. 3")).assertDoesNotExist()

        tapText(text(R.string.conflict_where_to_continue))
        waitFor(text(R.string.conflict_title))

        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remotePlace, substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(ch3Id, app.store.resumeChapter(workId)?.id)
        assertTrue(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id })
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando escolho o capítulo do Kavita e confirmo, então aparece o aviso com Desfazer e Desfazer volta ao conflito como estava`() {
        val (workId, ch3Id, ch1430Id) = setupWorkCrossChapterConflict()

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        tapText(text(R.string.conflict_where_to_continue))
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(workId)?.id == ch1430Id }
        waitUntilGone(text(R.string.conflict_continue_here))
        waitFor(text(R.string.continue_reading, "Cap. 1430"))
        assertFalse(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT })

        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(workId)?.id == ch3Id &&
                app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id }
        }
        waitFor(text(R.string.conflict_where_to_continue))
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando escolho Neste aparelho e confirmo, então mantém o capítulo daqui, guarda o do Kavita em posição anterior e Desfazer volta ao conflito`() {
        val (workId, ch3Id, ch1430Id) = setupWorkCrossChapterConflict()

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        tapText(text(R.string.conflict_where_to_continue))
        waitFor(text(R.string.conflict_title))

        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.alternatives(workId).none { it.reason == LibraryStore.CONFLICT } }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertEquals(ch3Id, app.store.resumeChapter(workId)?.id)
        assertTrue(app.store.alternatives(workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == ch1430Id && it.page == 19 })
        waitFor(text(R.string.continue_reading, "Cap. 3"))

        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        tapText(text(R.string.undo))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(workId)?.id == ch3Id &&
                app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id }
        }
        assertFalse(app.store.alternatives(workId).any { it.reason == LibraryStore.PREVIOUS })
        waitFor(text(R.string.conflict_where_to_continue))
    }

    // Slice 8, step 7: tapping either disputed chapter in the Work list opens the conflict sheet before the reader.

    @Test
    fun `dado um conflito entre capítulos na Obra, quando toco no capítulo deste aparelho na lista, então abre a folha do conflito antes do leitor e Decidir depois mantém o conflito`() {
        val (workId, ch3Id, ch1430Id) = setupWorkCrossChapterConflict()

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        val chapterRow = hasText("Cap. 3") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        compose.onNodeWithText(text(R.string.reader_opening)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_download_failed)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_missing)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_failed)).assertDoesNotExist()

        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remotePlace, substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text(R.string.conflict_where_to_continue)))
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(ch3Id, app.store.resumeChapter(workId)?.id)
        assertTrue(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id })
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando toco no capítulo do Kavita na lista, então abre a folha do conflito antes do leitor e Decidir depois mantém o conflito`() {
        val (workId, ch3Id, ch1430Id) = setupWorkCrossChapterConflict()

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        val chapterRow = hasText("Cap. 1430") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        compose.onNodeWithText(text(R.string.reader_opening)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_download_failed)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_missing)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.reader_failed)).assertDoesNotExist()

        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        compose.onNode(optionCard(R.string.conflict_side_here))
            .assertIsNotSelected()
            .assert(hasText(herePlace, substring = true))
            .assert(hasText(conflictDateText(localAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_this), substring = true))
            .assert(hasText(text(R.string.conflict_badge_recent), substring = true))
        compose.onNode(optionCard(R.string.conflict_side_kavita))
            .assertIsNotSelected()
            .assert(hasText(remotePlace, substring = true))
            .assert(hasText(conflictDateText(remoteAt), substring = true))
            .assert(hasText(text(R.string.conflict_device_other), substring = true))
            .assert(hasText(text(R.string.conflict_badge_ahead), substring = true))
        compose.onNodeWithText(text(R.string.conflict_choose_position)).assertIsNotEnabled()

        tapText(text(R.string.conflict_decide_later))
        waitUntilGone(text(R.string.conflict_decide_later))
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text(R.string.conflict_where_to_continue)))
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(ch3Id, app.store.resumeChapter(workId)?.id)
        assertTrue(app.store.alternatives(workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == ch1430Id })
    }

    private data class WorkCrossChapterSetup(
        val workId: String,
        val hereChapterId: String,
        val remoteChapterId: String,
    )

    private fun setupReadableWorkCrossChapterConflict(cacheName: String): WorkCrossChapterSetup {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        val pagesByRemoteId = mapOf("92" to 30, "93" to 20, "94" to 40)
        val client = object : KavitaClient() {
            // Failing the library listing leaves the pre-imported work untouched on start.
            override fun libraries(address: String, key: String): List<RemoteLibrary> =
                throw IOException("No network")

            // Offline progress check lets the chosen chapter open without triggering a same-chapter conflict.
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress =
                throw IOException("No network")

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = pagesByRemoteId[chapterId] ?: 30)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, cacheName), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapters = listOf(
            ImportedChapter("92", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 7),
            ImportedChapter("93", "Cap. 3", UnitKind.CHAPTER, 3.0, ChapterFormat.ARCHIVE, "20|100", 20, "Cap. 3.cbz", 7),
            ImportedChapter("94", "Cap. 1430", UnitKind.CHAPTER, 1430.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1430.cbz", 7),
        )
        app.store.importKavita(
            server,
            listOf(ImportedWork("12", "Release That Witch", WorkType.COMICS, null, 2, chapters)),
        )
        val work = app.store.works().single { it.title == "Release That Witch" }
        val (_, ch3, ch1430) = app.store.chapters(work.id)
        app.store.saveProgress(ch3.id, ChapterProgress(null, StripPosition(4, 20, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(ch3.id)
        // Kavita stopped mid-chapter (not at the end), so Continue lands on Cap. 1430 by the 20/11 rule.
        app.store.adoptRemote(ch1430.id, 19, 40, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(ch1430.id, localMoved = true, before = before)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor(text(R.string.section_comics))
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Release That Witch"))
        compose.onNodeWithText("Release That Witch").performClick()
        return WorkCrossChapterSetup(work.id, ch3.id, ch1430.id)
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando toco num terceiro capítulo fora da disputa, então o leitor abre direto nele e ao voltar o conflito continua em Onde continuar`() {
        val setup = setupReadableWorkCrossChapterConflict("work-conflict-third-chapter")

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        val thirdRow = hasText("Cap. 1") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(thirdRow)
        compose.onNode(thirdRow).performClick()

        waitForDescription(text(R.string.reader_page_label, 1, 30))
        compose.onNodeWithText(text(R.string.conflict_title)).assertDoesNotExist()
        showReaderControls()
        waitFor("Release That Witch · Cap. 1", timeoutMs = 5_000)

        pressBack()

        waitUntilGone("Release That Witch · Cap. 1")
        // The work's list appears only once the work is loaded, and its conflict only after the kept positions are.
        compose.waitUntil(5_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        compose.onNodeWithText(text(R.string.conflict_where_to_continue)).assertIsDisplayed()
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT && it.chapterId == setup.remoteChapterId })
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando toco no capítulo deste aparelho na lista e escolho No Kavita, então o leitor abre no capítulo do Kavita com o aviso de Desfazer`() {
        val setup = setupReadableWorkCrossChapterConflict("work-conflict-tap-choose-kavita")

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        val chapterRow = hasText("Cap. 3") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_kavita))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.resumeChapter(setup.workId)?.id == setup.remoteChapterId }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertFalse(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.CONFLICT })
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.hereChapterId && it.page == 4 })

        waitForDescription(text(R.string.reader_page_label, 20, 40))
        val remotePlace = text(R.string.conflict_chapter_position, "Cap. 1430", text(R.string.position_page, 20, 40))
        val notice = text(R.string.conflict_used_kavita, remotePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        showReaderControls()
        waitFor("Release That Witch · Cap. 1430", timeoutMs = 5_000)
    }

    @Test
    fun `dado um conflito entre capítulos na Obra, quando toco no capítulo do Kavita na lista e escolho Neste aparelho, então o leitor abre no capítulo deste aparelho com o aviso de Desfazer`() {
        val setup = setupReadableWorkCrossChapterConflict("work-conflict-tap-choose-here")

        waitFor(text(R.string.conflict_where_to_continue), timeoutMs = 5_000)
        val chapterRow = hasText("Cap. 1430") and hasClickAction()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performClick()

        waitFor(text(R.string.conflict_title), timeoutMs = 5_000)
        tap(optionCard(R.string.conflict_side_here))
        compose.onNodeWithText(text(R.string.conflict_continue_here)).assertIsEnabled()
        tapText(text(R.string.conflict_continue_here))

        compose.waitUntil(10_000) { app.store.alternatives(setup.workId).none { it.reason == LibraryStore.CONFLICT } }
        waitUntilGone(text(R.string.conflict_continue_here))
        assertEquals(setup.hereChapterId, app.store.resumeChapter(setup.workId)?.id)
        assertTrue(app.store.alternatives(setup.workId).any { it.reason == LibraryStore.PREVIOUS && it.chapterId == setup.remoteChapterId && it.page == 19 })

        waitForDescription(text(R.string.reader_page_label, 5, 20))
        val herePlace = text(R.string.conflict_chapter_position, "Cap. 3", text(R.string.position_page, 5, 20))
        val notice = text(R.string.conflict_kept_here, herePlace)
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.undo)) and hasClickAction()).assertIsDisplayed()

        showReaderControls()
        waitFor("Release That Witch · Cap. 3", timeoutMs = 5_000)
    }
}
