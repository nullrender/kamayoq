package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.KavitaConnection
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.strip
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.SyncItem
import app.kamayoq.data.kavita.KavitaClient
import java.io.File
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Slice 8, step 4: the "Other position" row on the Work screen shows its reading date and disappears once reading moves past both positions.
@RunWith(RobolectricTestRunner::class)
class OtherPositionWorkTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val remoteAt = Instant.parse("2026-10-08T15:00:00Z")
    private val localAt = Instant.parse("2026-10-10T23:14:00Z")
    private val laterAt = Instant.parse("2026-10-11T10:30:00Z")

    private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun waitFor(label: String, timeoutMs: Long = 30_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(label: String, timeoutMs: Long = 10_000) =
        compose.waitUntil(timeoutMs) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty() }

    private fun tap(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
        compose.onNode(matcher).performClick()
    }

    private fun tapText(label: String) = tap(hasText(label))

    private fun pressBack() = compose.runOnUiThread {
        compose.activity.onBackPressedDispatcher.onBackPressed()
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

    private fun openWork(title: String, firstChapterName: String) {
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor(title)
        compose.onNodeWithText(title).performClick()
        waitFor(firstChapterName)
    }

    private fun setupTwoChapterWork(
        title: String,
        first: Pair<String, Int>,
        second: Pair<String, Int>,
    ): Triple<String, String, String> {
        val chapters = listOf(
            ImportedChapter("91", first.first, UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "${first.second}|100", first.second, "${first.first}.cbz", 7),
            ImportedChapter("92", second.first, UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "${second.second}|100", second.second, "${second.first}.cbz", 7),
        )
        app.store.importKavita("server-1", listOf(ImportedWork("12", title, WorkType.COMICS, null, 2, chapters)))
        val work = app.store.works().single { it.title == title }
        val (ch1, ch2) = app.store.chapters(work.id)
        return Triple(work.id, ch1.id, ch2.id)
    }

    private fun resolveCrossChapter(
        workId: String,
        hereChapterId: String,
        herePage: Int,
        hereTotal: Int,
        remoteChapterId: String,
        remotePage: Int,
        remoteTotal: Int,
        side: ConflictSide,
    ) {
        app.store.saveProgress(hereChapterId, ChapterProgress(null, StripPosition(herePage, hereTotal, localAt, "phone-a"), 0))
        val before = app.store.resumeOf(hereChapterId)
        app.store.adoptRemote(remoteChapterId, remotePage, remoteTotal, "2026-10-08T15:00:00", remoteAt, LibraryStore.PREVIOUS, moveResume = false)
        app.store.settleResume(remoteChapterId, localMoved = true, before = before)
        val crossing = app.store.alternatives(workId).single { it.reason == LibraryStore.CONFLICT }
        app.store.resolveCrossChapterConflict(hereChapterId, crossing, side)
    }

    @Test
    fun `dado uma posição guardada de conflito no mesmo capítulo, quando abro a Obra, então a linha Outra posição mostra capítulo, página e a data de leitura com botão Usar`() {
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita("server-1", listOf(ImportedWork("12", "Obra com data", WorkType.COMICS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Obra com data" }
        val stored = app.store.chapters(work.id).single()
        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        app.store.keepLocal(stored.id, page = 12, pageCount = 40, serverAt = "2026-10-08T15:00:00", at = remoteAt)

        openWork("Obra com data", "Cap. 1")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 1",
            text(R.string.position_page, 13, 40),
            conflictDateText(remoteAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.other_position_use)).assertIsDisplayed()
    }

    @Test
    fun `dado uma posição guardada no fim de outro capítulo após resolver conflito, quando abro a Obra, então mostra fim do capítulo e a data, e tocar em Usar aplica a posição e remove a linha`() {
        val (workId, ch3Id, ch1430Id) = setupTwoChapterWork("Release That Witch", "Cap. 3" to 20, "Cap. 1430" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch3Id,
            herePage = 4,
            hereTotal = 20,
            remoteChapterId = ch1430Id,
            remotePage = 40,
            remoteTotal = 40,
            side = ConflictSide.HERE,
        )

        openWork("Release That Witch", "Cap. 3")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 1430",
            text(R.string.position_end),
            conflictDateText(remoteAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()

        tapText(text(R.string.other_position_use))

        compose.waitUntil(10_000) {
            app.store.resumeChapter(workId)?.id == ch1430Id &&
                app.store.progress(ch1430Id).position?.strip()?.page == 40 &&
                app.store.alternatives(workId).isEmpty()
        }
        waitUntilGone(text(R.string.other_position_use))
    }

    @Test
    fun `dado um conflito entre capítulos resolvido pela posição mais adiantada, quando abro a Obra sem avançar ainda, então a posição anterior continua visível com a data`() {
        val (workId, ch912Id, ch928Id) = setupTwoChapterWork("Escravo das Sombras", "Cap. 912" to 20, "Cap. 928" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch912Id,
            herePage = 4,
            hereTotal = 20,
            remoteChapterId = ch928Id,
            remotePage = 15,
            remoteTotal = 40,
            side = ConflictSide.REMOTE,
        )

        openWork("Escravo das Sombras", "Cap. 912")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 912",
            text(R.string.position_page, 5, 20),
            conflictDateText(localAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.other_position_use)).assertIsDisplayed()
    }

    @Test
    fun `dado uma posição guardada à frente no mesmo capítulo, quando a leitura avança sem passar dela, então a linha Outra posição continua na Obra com a data`() {
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita("server-1", listOf(ImportedWork("12", "Obra no meio", WorkType.COMICS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Obra no meio" }
        val stored = app.store.chapters(work.id).single()
        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        app.store.keepLocal(stored.id, page = 12, pageCount = 40, serverAt = "2026-10-08T15:00:00", at = remoteAt)

        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(8, 40, laterAt, "phone-a"), 0))

        openWork("Obra no meio", "Cap. 1")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 1",
            text(R.string.position_page, 13, 40),
            conflictDateText(remoteAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.other_position_use)).assertIsDisplayed()
        assertEquals(1, app.store.alternatives(work.id).size)
    }

    @Test
    fun `dado uma posição guardada à frente no mesmo capítulo, quando a leitura no leitor passa das duas posições e volta à Obra, então a linha Outra posição some`() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val access = KavitaAccess(app, { _, _ -> KavitaConnection.Connected("0.9.1.4") }) { secret }
        var serverPage = 12
        val client = object : KavitaClient() {
            override fun progress(address: String, key: String, chapterId: Int) =
                RemoteProgress(serverPage, "2026-10-08T15:00:00")

            override fun saveProgress(address: String, key: String, item: SyncItem, page: Int, marker: String?) {
                serverPage = page
            }

            override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
                writeCbz(target, pages = 40)
            }
        }
        val sync = KavitaSync(app.store, access, File(app.cacheDir, "other-position-past-both"), client)
        sync.connect("https://a.example", "key-of-a-1234")
        val server = checkNotNull(app.store.kavitaServer()).id
        val chapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7)
        app.store.importKavita(server, listOf(ImportedWork("12", "Obra superada", WorkType.COMICS, null, 2, listOf(chapter))))
        val work = app.store.works().single { it.title == "Obra superada" }
        val stored = app.store.chapters(work.id).single()
        app.store.saveProgress(stored.id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        app.store.keepLocal(stored.id, page = 12, pageCount = 40, serverAt = "2026-10-08T15:00:00", at = remoteAt)
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, sync::chapterFile)
        compose.setContent {
            KamayoqTheme {
                LibraryApp(app.store, folder, opening, app.backups, app.kavita, sync, "test-device", app.restores)
            }
        }
        compose.goToLibrary(app)
        waitFor("Obra superada")
        compose.onNodeWithText("Obra superada").performClick()
        waitFor(text(R.string.other_position_use))

        compose.onNodeWithText("Cap. 1").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(13)
        compose.waitUntil(10_000) { app.store.progress(stored.id).position?.strip()?.page == 13 }

        pressBack()
        waitFor("Cap. 1")
        compose.waitForIdle()

        assertTrue(app.store.alternatives(work.id).isEmpty())
        compose.onNodeWithText(text(R.string.other_position_use)).assertDoesNotExist()
    }

    @Test
    fun `dado uma posição guardada à frente em outro capítulo, quando a leitura avança nesse capítulo sem passar dela, então a linha Outra posição continua na Obra com a data`() {
        val (workId, ch1Id, ch2Id) = setupTwoChapterWork("Obra em avanço", "Cap. 1" to 40, "Cap. 2" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch1Id,
            herePage = 3,
            hereTotal = 40,
            remoteChapterId = ch2Id,
            remotePage = 12,
            remoteTotal = 40,
            side = ConflictSide.HERE,
        )

        app.store.saveProgress(ch2Id, ChapterProgress(null, StripPosition(8, 40, laterAt, "phone-a"), 0))

        openWork("Obra em avanço", "Cap. 1")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 2",
            text(R.string.position_page, 13, 40),
            conflictDateText(remoteAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.other_position_use)).assertIsDisplayed()
        assertEquals(1, app.store.alternatives(workId).size)
    }

    @Test
    fun `dado uma posição guardada à frente em outro capítulo, quando a leitura passa dela, então a linha Outra posição some da Obra`() {
        val (workId, ch1Id, ch2Id) = setupTwoChapterWork("Obra ultrapassada", "Cap. 1" to 40, "Cap. 2" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch1Id,
            herePage = 3,
            hereTotal = 40,
            remoteChapterId = ch2Id,
            remotePage = 12,
            remoteTotal = 40,
            side = ConflictSide.HERE,
        )

        app.store.saveProgress(ch2Id, ChapterProgress(null, StripPosition(13, 40, laterAt, "phone-a"), 0))

        openWork("Obra ultrapassada", "Cap. 1")
        compose.waitForIdle()

        assertTrue(app.store.alternatives(workId).isEmpty())
        compose.onNodeWithText(text(R.string.other_position_use)).assertDoesNotExist()
    }

    @Test
    fun `dado uma posição guardada atrás em outro capítulo, quando a leitura volta sem passar da posição atual, então a linha Outra posição continua na Obra com a data`() {
        val (workId, ch912Id, ch928Id) = setupTwoChapterWork("Escravo das Sombras", "Cap. 912" to 20, "Cap. 928" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch912Id,
            herePage = 4,
            hereTotal = 20,
            remoteChapterId = ch928Id,
            remotePage = 15,
            remoteTotal = 40,
            side = ConflictSide.REMOTE,
        )

        // Moving past the saved Cap. 912 page 5 without moving past the current Cap. 928 page 16 does not pass both.
        app.store.saveProgress(ch912Id, ChapterProgress(null, StripPosition(6, 20, laterAt, "phone-a"), 0))

        openWork("Escravo das Sombras", "Cap. 912")

        val expected = text(
            R.string.other_position_dated,
            "Cap. 912",
            text(R.string.position_page, 5, 20),
            conflictDateText(localAt),
        )
        waitFor(expected, timeoutMs = 5_000)
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.other_position_use)).assertIsDisplayed()
        assertEquals(1, app.store.alternatives(workId).size)
    }

    @Test
    fun `dado uma posição guardada atrás em outro capítulo, quando a leitura avança além da posição atual, então a linha Outra posição some da Obra`() {
        val (workId, ch912Id, ch928Id) = setupTwoChapterWork("Escravo das Sombras", "Cap. 912" to 20, "Cap. 928" to 40)
        resolveCrossChapter(
            workId = workId,
            hereChapterId = ch912Id,
            herePage = 4,
            hereTotal = 20,
            remoteChapterId = ch928Id,
            remotePage = 15,
            remoteTotal = 40,
            side = ConflictSide.REMOTE,
        )

        app.store.saveProgress(ch928Id, ChapterProgress(null, StripPosition(16, 40, laterAt, "phone-a"), 0))

        openWork("Escravo das Sombras", "Cap. 912")
        compose.waitForIdle()

        assertTrue(app.store.alternatives(workId).isEmpty())
        compose.onNodeWithText(text(R.string.other_position_use)).assertDoesNotExist()
    }

    @Test
    fun `dado uma posição guardada no capítulo atual, quando a leitura avança para o capítulo seguinte, então a linha Outra posição some da Obra`() {
        val (workId, ch1Id, ch2Id) = setupTwoChapterWork("Obra no próximo", "Cap. 1" to 40, "Cap. 2" to 40)
        app.store.saveProgress(ch1Id, ChapterProgress(null, StripPosition(3, 40, localAt, "phone-a"), 0))
        app.store.keepLocal(ch1Id, page = 12, pageCount = 40, serverAt = "2026-10-08T15:00:00", at = remoteAt)

        app.store.saveProgress(ch2Id, ChapterProgress(null, StripPosition(1, 40, laterAt, "phone-a"), 0))

        openWork("Obra no próximo", "Cap. 1")
        compose.waitForIdle()

        assertTrue(app.store.alternatives(workId).isEmpty())
        compose.onNodeWithText(text(R.string.other_position_use)).assertDoesNotExist()
    }
}
