package app.kamayoq.android

import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.ContentCheck
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.Publication
import app.kamayoq.core.library.PublicationStatus
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkDetails
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.StoredReadingState
import app.kamayoq.data.kavita.KavitaChapterFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

// Slice 6 of the v1 interface: the block after a chapter's last image (DESIGN, "Leitor de imagem", 5).
@RunWith(RobolectricTestRunner::class)
class ImageEndBlockTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()
    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    private val rows = listOf(
        ReaderChapterRow("c1", "Capítulo 1", read = true, percent = null),
        ReaderChapterRow("c2", "Capítulo 2", read = false, percent = null),
    )

    /** One image in Pages, so a touch on the right reaches the block. */
    private fun atTheEnd(
        next: String?,
        onNext: () -> Unit = {},
        onBack: () -> Unit = {},
        onMarkCompleted: (() -> Unit)? = null,
    ) {
        val chapter = OpenedChapter("c2", listOf(PageImage(100, 150) { ByteArrayInputStream(ByteArray(0)) }), ChapterProgress.NEVER_OPENED) {}
        compose.setContent {
            ImageReader(
                app.store, chapter, OpeningTurns(), 0, "Teto x Egen · Capítulo 2", next, "test-device", detectedAs(ImageMode.PAGES_LEFT_TO_RIGHT),
                onNext, onBack,
                chapterRows = rows,
                chapterName = "Capítulo 2",
                workTitle = "Teto x Egen",
                onMarkCompleted = onMarkCompleted,
            )
        }
        compose.onRoot().performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        compose.waitForIdle()
    }

    private fun onePageCbz(): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            zip.putNextEntry(ZipEntry("01.png"))
            zip.write(byteArrayOf(0))
            zip.closeEntry()
        }
    }.toByteArray()

    private fun waitFor(label: String) =
        compose.waitUntil(30_000) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `dado o fim de um capítulo com outro depois, então o bloco diz qual terminou e qual vem, e o botão abre o próximo`() {
        var next = false
        atTheEnd("Capítulo 3", onNext = { next = true })

        compose.onNodeWithText(text(R.string.reader_image_chapter_finished, "Capítulo 2").uppercase(Locale.getDefault())).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.reader_image_up_next)).assertIsDisplayed()
        compose.onNodeWithText("Capítulo 3").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.reader_image_read_next)).performClick()

        assertTrue(next)
    }

    @Test
    fun `dado o último capítulo disponível, então o bloco diz isso, nomeia a obra e volta à obra`() {
        var back = false
        atTheEnd(null, onBack = { back = true })

        compose.onNodeWithText(text(R.string.reader_image_last_available)).assertIsDisplayed()
        compose.onNodeWithText("Teto x Egen").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.reader_back_to_work)).performClick()

        assertTrue(back)
    }

    @Test
    fun `dado o bloco de fim, quando toco em Capítulos, então a lista da obra abre sem sair do leitor`() {
        atTheEnd("Capítulo 3")

        compose.onNodeWithText(text(R.string.reader_chapters)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Capítulo 1").assertIsDisplayed()
    }

    // Gemini's review of slice 6, finding 7: in Pages the end block neither scrolled nor kept to the
    // screen's edges, so in landscape or with a large font its buttons could fall off the screen.
    @Test
    fun `dado o bloco de fim em Páginas numa tela baixa com a letra grande, então rolando se chega a Voltar à obra`() {
        val chapter = OpenedChapter("c2", listOf(PageImage(100, 150) { ByteArrayInputStream(ByteArray(0)) }), ChapterProgress.NEVER_OPENED) {}
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.height(320.dp)) {
                    ImageReader(
                        app.store, chapter, OpeningTurns(), 0, "Teto x Egen · Capítulo 2", "Capítulo 3", "test-device",
                        detectedAs(ImageMode.PAGES_LEFT_TO_RIGHT), {}, {},
                        chapterRows = rows, chapterName = "Capítulo 2", workTitle = "Teto x Egen",
                    )
                }
            }
        }
        // Inside the 320 dp the reader has, not the middle of the whole window.
        compose.onRoot().performTouchInput { click(Offset(width * 0.9f, 100.dp.toPx())) }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.reader_back_to_work)).performScrollTo().assertIsDisplayed()
    }

    // S24 test of r859 (27/11/2026): at the end of a Strip chapter with the controls shown, the bars
    // below covered the end block's buttons and the strip could not scroll further.
    @Test
    fun `dado o fim da Tira com os controles à mostra, então Voltar à obra fica acima das barras de baixo`() {
        val chapter = OpenedChapter("c2", listOf(PageImage(100, 150) { ByteArrayInputStream(ByteArray(0)) }), ChapterProgress.NEVER_OPENED) {}
        compose.setContent {
            ImageReader(
                app.store, chapter, OpeningTurns(), 0, "Teto x Egen · Capítulo 2", "Capítulo 3", "test-device",
                detectedAs(ImageMode.STRIP), {}, {},
                chapterRows = rows, chapterName = "Capítulo 2", workTitle = "Teto x Egen",
            )
        }
        compose.onRoot().performTouchInput { click(Offset(width / 2f, height / 2f)) }
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()

        val button = compose.onNodeWithText(text(R.string.reader_back_to_work)).fetchSemanticsNode().boundsInRoot
        val bars = compose.onNodeWithText(text(R.string.reader_mode)).fetchSemanticsNode().boundsInRoot
        val previous = compose.onNodeWithContentDescription(text(R.string.reader_previous_chapter)).fetchSemanticsNode().boundsInRoot
        val barsTop = minOf(bars.top, previous.top)
        assertTrue("Button ends at ${button.bottom}, bars start at $barsTop", button.bottom <= barsTop)
    }

    @Test
    fun `dado o último capítulo disponível com oferta de Marcar como Lido, então o botão aparece e tocar chama a ação`() {
        var marked = false
        atTheEnd(null, onMarkCompleted = { marked = true })

        compose.onNodeWithText(text(R.string.mark_completed)).assertIsDisplayed().performClick()

        assertTrue(marked)
    }

    @Test
    fun `dado o último capítulo disponível sem oferta de Marcar como Lido, então o botão não aparece`() {
        atTheEnd(null, onMarkCompleted = null)

        compose.onNodeWithText(text(R.string.mark_completed)).assertDoesNotExist()
    }

    @Test
    fun `dado um capítulo que não é o último, mesmo com a ação passada, então Marcar como Lido não aparece`() {
        atTheEnd("Capítulo 3", onMarkCompleted = {})

        compose.onNodeWithText(text(R.string.mark_completed)).assertDoesNotExist()
    }

    @Test
    fun `dado um quadrinho local aberto no último capítulo, quando chega ao bloco de fim e toco em Marcar como Lido, então a obra fica em Lido como escolha da pessoa e Desfazer volta ao estado anterior`() {
        val folder = FolderInMemory(app, listOf("Gantz"))
        val path = "Comics/Gantz/Cap. 1.cbz"
        app.store.importLocal(folder.tree.toString(), FolderConvention.read(listOf(path)), mapOf(path to FileStamp(10, 1)))
        val work = app.store.works().single { it.title == "Gantz" }
        val chapter = app.store.chapters(work.id).single()
        app.store.setReadingState(work.id, ReadingState.READING)
        shadowOf(app.contentResolver).registerInputStream(
            DocumentsContract.buildDocumentUriUsingTree(folder.tree, "Gantz/cap"),
            ByteArrayInputStream(onePageCbz()),
        )
        val opening = ChapterOpening(app, folder, app.store, app.kavitaSync::chapterFile)
        compose.setContent {
            ReaderHost(app.store, opening, app.kavitaSync, folder.tree, "test-device", work.id, chapter.id, onOpenChapter = {}, onBack = {})
        }
        compose.waitUntil(30_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        waitFor(text(R.string.reader_image_last_available))

        compose.onNodeWithText(text(R.string.mark_completed)).assertIsDisplayed().performClick()

        compose.waitUntil(10_000) { app.store.readingState(work.id) == StoredReadingState(ReadingState.COMPLETED, null) }
        assertEquals(StoredReadingState(ReadingState.COMPLETED, null), app.store.readingState(work.id))
        waitFor(text(R.string.state_changed, text(R.string.state_completed)))
        compose.onNodeWithText(text(R.string.mark_completed)).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.undo)).performClick()

        compose.waitUntil(10_000) { app.store.readingState(work.id) == StoredReadingState(ReadingState.READING, null) }
        waitFor(text(R.string.mark_completed))
    }

    @Test
    fun `dado uma série em andamento do Kavita aberta no último capítulo, quando chega ao bloco de fim, então Marcar como Lido não aparece`() {
        val remoteChapter = ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "1|100", 1, "Cap. 1.cbz", 7)
        app.store.importKavita(
            "server-1",
            listOf(ImportedWork("12", "Sakamoto Days", WorkType.COMICS, null, 2, listOf(remoteChapter), WorkDetails(emptyList(), "", emptyList(), Publication(PublicationStatus.ONGOING, 0)))),
        )
        val work = app.store.works().single { it.title == "Sakamoto Days" }
        val chapter = app.store.chapters(work.id).single()
        app.store.setReadingState(work.id, ReadingState.READING)
        val file = File(app.cacheDir, "ongoing.cbz").apply { writeBytes(onePageCbz()) }
        val folder = FolderInMemory(app, emptyList()).apply { chosen = false }
        val opening = ChapterOpening(app, folder, app.store, { _, _ -> KavitaChapterFile(file, outdated = false) })
        compose.setContent {
            ReaderHost(app.store, opening, app.kavitaSync, null, "test-device", work.id, chapter.id, onOpenChapter = {}, onBack = {})
        }
        compose.waitUntil(30_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        waitFor(text(R.string.reader_image_last_available))

        compose.onNodeWithText(text(R.string.mark_completed)).assertDoesNotExist()
    }

    @Test
    fun `dado um quadrinho local aberto no último capítulo com o anterior não lido, quando chega ao bloco de fim, então Marcar como Lido não aparece`() {
        val folder = FolderInMemory(app, listOf("Gantz")).apply {
            moreChapters = mapOf("Gantz" to listOf("Cap. 2.cbz"))
        }
        val first = "Comics/Gantz/Cap. 1.cbz"
        val last = "Comics/Gantz/Cap. 2.cbz"
        app.store.importLocal(
            folder.tree.toString(),
            FolderConvention.read(listOf(first, last)),
            mapOf(first to FileStamp(10, 1), last to FileStamp(10, 1)),
        )
        val work = app.store.works().single { it.title == "Gantz" }
        val chapters = app.store.chapters(work.id)
        assertEquals(listOf(first, last), chapters.map { it.path })
        val lastChapter = chapters.last()
        app.store.setReadingState(work.id, ReadingState.READING)
        shadowOf(app.contentResolver).registerInputStream(
            DocumentsContract.buildDocumentUriUsingTree(folder.tree, "Gantz/Cap. 2.cbz"),
            ByteArrayInputStream(onePageCbz()),
        )
        val opening = ChapterOpening(app, folder, app.store, app.kavitaSync::chapterFile)
        compose.setContent {
            ReaderHost(app.store, opening, app.kavitaSync, folder.tree, "test-device", work.id, lastChapter.id, onOpenChapter = {}, onBack = {})
        }
        compose.waitUntil(30_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        waitFor(text(R.string.reader_image_last_available))

        compose.onNodeWithText(text(R.string.mark_completed)).assertDoesNotExist()
    }

    @Test
    fun `dado um quadrinho local no último capítulo com tudo lido, quando toco em Marcar como Lido, o leitor reabre numa rodada nova e toco em Desfazer, então a obra volta ao estado anterior`() {
        val folder = FolderInMemory(app, listOf("Gantz"))
        val path = "Comics/Gantz/Cap. 1.cbz"
        app.store.importLocal(folder.tree.toString(), FolderConvention.read(listOf(path)), mapOf(path to FileStamp(10, 1)))
        val work = app.store.works().single { it.title == "Gantz" }
        val chapter = app.store.chapters(work.id).single()
        val cbz = onePageCbz()
        val uri = DocumentsContract.buildDocumentUriUsingTree(folder.tree, "Gantz/cap")
        val at = Instant.parse("2026-12-16T12:00:00Z")
        // Confirm the hash before seeding progress so opening keeps this chapter edition.
        app.store.confirmContent(chapter.id, ContentCheck.hashOfFile(ByteArrayInputStream(cbz)))
        app.store.saveProgress(chapter.id, ChapterProgress(null, StripPosition(1, 1, at, "test-device"), 0))
        app.store.adoptRemote(chapter.id, page = 0, pageCount = 1, serverAt = null, at = at, reason = LibraryStore.PREVIOUS)
        app.store.setReadingState(work.id, ReadingState.READING)
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(cbz))
        val opening = ChapterOpening(app, folder, app.store, app.kavitaSync::chapterFile)
        compose.setContent {
            ReaderHost(app.store, opening, app.kavitaSync, folder.tree, "test-device", work.id, chapter.id, onOpenChapter = {}, onBack = {})
        }
        compose.waitUntil(30_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        waitFor(text(R.string.reader_image_last_available))
        waitFor(text(R.string.moved_go_back))

        compose.onNodeWithText(text(R.string.mark_completed)).assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { app.store.readingState(work.id) == StoredReadingState(ReadingState.COMPLETED, null) }
        waitFor(text(R.string.undo))

        // Fresh stream for the second opening that "Go back to the previous one" starts via thenReopen.
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(cbz))
        compose.onNodeWithText(text(R.string.moved_go_back)).performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodes(hasText(text(R.string.moved_go_back))).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor(text(R.string.undo))

        compose.onNodeWithText(text(R.string.undo)).performClick()

        compose.waitUntil(10_000) { app.store.readingState(work.id) == StoredReadingState(ReadingState.READING, null) }
        assertEquals(StoredReadingState(ReadingState.READING, null), app.store.readingState(work.id))
    }
}
