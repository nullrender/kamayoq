package app.kamayoq.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.Publication
import app.kamayoq.core.library.PublicationStatus
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkDetails
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadMark
import app.kamayoq.core.progress.ReadMarkSource
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.data.StoredReadingState
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Slice 4 of the v1 interface: Home's Continue reading (board SinteseInicio; FEATURES, part 2).
@RunWith(RobolectricTestRunner::class)
class HomeContinueTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val titles = listOf("Sakamoto Days", "Gantz")
    private val folder = FolderInMemory(app, titles)

    /** The folder as a first reading left it, days ago: its zero mark. */
    private fun folderRead() {
        val paths = titles.map { "Comics/$it/Cap. 1.cbz" }
        app.store.importLocal(folder.tree.toString(), FolderConvention.read(paths), paths.associateWith { FileStamp(10, 1) }, at = Instant.now().minus(Duration.ofDays(30)))
    }

    /** [title] read up to page 5 of 20 of its Cap. 1, [ago] before now, and in Reading. */
    private fun readAgo(title: String, ago: Duration, state: ReadingState? = ReadingState.READING) {
        val work = app.store.works().single { it.title == title }.id
        val chapter = app.store.chapters(work).single().id
        app.store.saveProgress(chapter, ChapterProgress(null, StripPosition(5, 20, Instant.now().minus(ago), "test-device"), 0))
        app.store.setReadingState(work, state)
    }

    private fun showHome() {
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        waitFor(app.getString(R.string.nav_home))
        compose.onNodeWithText(app.getString(R.string.nav_home)).performClick()
    }

    // 30 s, as in LibraryAppTest: the first screen of a run is slow on a 2-core CI runner.
    private fun waitFor(text: String) =
        compose.waitUntil(30_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun pressBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun workId(title: String) = app.store.works().single { it.title == title }.id

    private fun stateOf(title: String) = app.store.readingState(workId(title))

    private fun autoNotice(state: ReadingState) =
        app.getString(R.string.state_auto_notice, app.getString(stateName(state)))

    /** Saves the work's only chapter read to its end, as the reader does at the end block. */
    private fun readToEnd(title: String) {
        val now = Instant.now()
        val chapter = app.store.chapters(workId(title)).single().id
        app.store.saveProgress(chapter, ChapterProgress(ReadMark(now, ReadMarkSource.READ_TO_END), StripPosition(20, 20, now, "test-device"), 1))
    }

    /** Opens Cap. 1 from Home's Continue card, reads it to its end there, and returns to Home. */
    private fun readFromHome(title: String) {
        compose.onNode(hasText(continueCap1) and hasClickAction()).performClick()
        compose.waitForIdle()
        readToEnd(title)
        pressBack()
    }

    private val heading get() = app.getString(R.string.home_continue_title)
    private val continueCap1 get() = app.getString(R.string.home_continue, "Cap. 1")

    // Material 3 accessibility: a snackbar with an action must not auto-dismiss while untouched.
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

    private fun assertUndoNoticeStays(notice: String) {
        waitFor(notice)
        passThirtySeconds()
        compose.onNode(hasText(notice)).assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).assertIsDisplayed()
    }

    @Test
    fun `dado duas obras em Lendo, quando abro o Início, então a lida há 2 h está no cartão com o lugar, o tempo e Continuar, e a outra na faixa`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130))
        readAgo("Gantz", Duration.ofHours(30))
        showHome()

        waitFor(heading)

        waitFor(continueCap1)
        assertEquals(1, count(continueCap1))
        assertEquals(1, count(app.getString(R.string.home_place, "Cap. 1", 25)))
        assertEquals(1, count(app.resources.getQuantityString(R.plurals.elapsed_hours, 2, 2)))
        assertEquals(1, count("Sakamoto Days"))
        assertEquals(1, count("Gantz"))
    }

    @Test
    fun `dado uma obra em Lendo só por marcas à mão, então o cartão diz quando foi marcada e continua no capítulo seguinte`() {
        val folder = FolderInMemory(app, listOf("Gantz")).apply { moreChapters = mapOf("Gantz" to listOf("Cap. 2.cbz")) }
        val paths = listOf("Comics/Gantz/Cap. 1.cbz", "Comics/Gantz/Cap. 2.cbz")
        app.store.importLocal(folder.tree.toString(), FolderConvention.read(paths), paths.associateWith { FileStamp(10, 1) }, at = Instant.now().minus(Duration.ofDays(30)))
        val work = app.store.works().single().id
        app.store.markRead(work, listOf(app.store.chapters(work).first().id), Instant.now().minus(Duration.ofMinutes(130)))
        compose.setContent { LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }

        waitFor(app.getString(R.string.home_continue, "Cap. 2"))
        waitFor(app.getString(R.string.home_marked_ago, app.resources.getQuantityString(R.plurals.elapsed_hours, 2, 2)))
    }

    @Test
    fun `dado uma obra lida pela última vez há 20 dias, então o cartão diz onde a pessoa deixou, sem dizer há quanto tempo`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofDays(20))
        showHome()

        waitFor(app.getString(R.string.home_where_left, "Cap. 1"))

        assertEquals(0, count(app.resources.getQuantityString(R.plurals.elapsed_days, 20, 20)))
    }

    @Test
    fun `dado o cartão, quando toco Continuar e volto do leitor, então volto ao Início e não à Obra`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130))
        showHome()
        waitFor(continueCap1)

        compose.onNode(hasText(continueCap1) and hasClickAction()).performClick()
        compose.waitForIdle()
        pressBack()

        waitFor(heading)
        assertEquals(0, count(app.getString(R.string.back)))
    }

    @Test
    fun `dado uma gravação do leitor ainda na fila quando ele fecha, então o Início mostra o lugar que ela grava`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130))
        showHome()
        waitFor(continueCap1)
        compose.onNode(hasText(continueCap1) and hasClickAction()).performClick()
        compose.waitForIdle()

        // The reader's last page, saved in its turn and slower than the way back to Home. Put in line
        // off the main thread: the reader's own turn ends there, and the test runs on it.
        val chapter = app.store.chapters(app.store.works().single { it.title == "Sakamoto Days" }.id).single().id
        val queued = CompletableDeferred<Unit>()
        CoroutineScope(Dispatchers.IO).launch {
            val round = app.opening.turns.open { it }
            app.opening.turns.inLine(round) {
                Thread.sleep(1_500)
                app.store.saveProgress(chapter, ChapterProgress(null, StripPosition(10, 20, Instant.now(), "test-device"), 0))
            }
            queued.complete(Unit)
        }
        compose.waitUntil(10_000) { queued.isCompleted }
        pressBack()

        waitFor(app.getString(R.string.home_place, "Cap. 1", 50))
    }

    @Test
    fun `dado o cartão, então todo botão dele tem um nome para o TalkBack`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130))
        showHome()
        waitFor(continueCap1)

        val unnamed = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()
        }
        assertEquals(0, unnamed.size)
    }

    @Test
    fun `dado o cartão, quando toco no título da obra, então abre a página da Obra`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130))
        showHome()
        waitFor(continueCap1)

        compose.onNodeWithText("Sakamoto Days").performClick()

        waitFor(app.getString(R.string.back))
    }

    @Test
    fun `dado uma obra começada e ainda sem estado, então o Início a mostra em Continuar lendo`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130), state = null)
        showHome()

        waitFor(continueCap1)
    }

    @Test
    fun `dado uma obra lida mas fora de Lendo, então o Início não mostra Continuar lendo`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130), state = ReadingState.ON_HOLD)
        showHome()

        // Home read and empty, not still being read.
        waitFor(app.getString(R.string.home_empty_title))
        assertEquals(0, count(heading))
    }

    @Test
    fun `dado uma obra sem estado aberta pelo Continuar lendo do Início, quando um capítulo chega ao fim no leitor e ele fecha, então o Início avisa que mudou sozinho para Lendo, com Desfazer`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130), state = null)
        showHome()
        waitFor(continueCap1)

        readFromHome("Sakamoto Days")

        waitFor(autoNotice(ReadingState.READING))
        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).assertIsDisplayed()
        assertEquals(ReadingState.READING, stateOf("Sakamoto Days").state)
    }

    @Test
    fun `dado o aviso de que mudou sozinho no Início, quando toco em Desfazer, então a obra volta a ficar sem estado`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130), state = null)
        showHome()
        waitFor(continueCap1)
        readFromHome("Sakamoto Days")
        waitFor(autoNotice(ReadingState.READING))

        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).performClick()

        compose.waitUntil(10_000) { stateOf("Sakamoto Days") == StoredReadingState.NONE }
        assertEquals(StoredReadingState.NONE, stateOf("Sakamoto Days"))
    }

    @Test
    fun `dado o leitor aberto e fechado pelo Início sem mudar nada, então o Início não avisa`() {
        val twoChapters = FolderInMemory(app, listOf("Sakamoto Days")).apply {
            moreChapters = mapOf("Sakamoto Days" to listOf("Cap. 2.cbz"))
        }
        val paths = listOf("Comics/Sakamoto Days/Cap. 1.cbz", "Comics/Sakamoto Days/Cap. 2.cbz")
        val before = Instant.now().minus(Duration.ofMinutes(130))
        app.store.importLocal(twoChapters.tree.toString(), FolderConvention.read(paths), paths.associateWith { FileStamp(10, 1) }, at = Instant.now().minus(Duration.ofDays(30)))
        val first = app.store.chapters(workId("Sakamoto Days")).first().id
        // An automatic change from earlier must not be announced again after an unchanged opening.
        app.store.saveProgress(first, ChapterProgress(ReadMark(before, ReadMarkSource.READ_TO_END), StripPosition(20, 20, before, "test-device"), 1))
        compose.setContent { LibraryApp(app.store, twoChapters, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        val continueCap2 = app.getString(R.string.home_continue, "Cap. 2")
        waitFor(continueCap2)

        compose.onNode(hasText(continueCap2) and hasClickAction()).performClick()
        compose.waitForIdle()
        pressBack()

        waitFor(heading)
        compose.waitForIdle()
        assertEquals(0, count(autoNotice(ReadingState.READING)))
    }

    @Test
    fun `dado o aviso de que mudou sozinho com Desfazer no Início, quando passam 30 segundos sem toque, então o aviso continua na tela`() {
        folderRead()
        readAgo("Sakamoto Days", Duration.ofMinutes(130), state = null)
        showHome()
        waitFor(continueCap1)
        readFromHome("Sakamoto Days")

        assertUndoNoticeStays(autoNotice(ReadingState.READING))
    }

    @Test
    fun `dado o aviso de marcação com Desfazer no Início, quando passam 30 segundos sem toque, então o aviso continua na tela`() {
        val twoChapters = FolderInMemory(app, listOf("Sakamoto Days")).apply {
            moreChapters = mapOf("Sakamoto Days" to listOf("Cap. 2.cbz"))
        }
        val cap1 = "Comics/Sakamoto Days/Cap. 1.cbz"
        val cap2 = "Comics/Sakamoto Days/Cap. 2.cbz"
        val now = Instant.now()
        app.store.importLocal(twoChapters.tree.toString(), FolderConvention.read(listOf(cap1)), mapOf(cap1 to FileStamp(10, 1)), at = now.minus(Duration.ofDays(3)))
        app.store.setReadingState(workId("Sakamoto Days"), ReadingState.READING)
        app.store.importLocal(twoChapters.tree.toString(), FolderConvention.read(listOf(cap1, cap2)), listOf(cap1, cap2).associateWith { FileStamp(10, 1) }, at = now.minus(Duration.ofMinutes(130)))
        compose.setContent { LibraryApp(app.store, twoChapters, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        waitFor(app.getString(R.string.home_arrived_title))
        waitFor("Sakamoto Days")
        compose.onNode(hasContentDescription(app.getString(R.string.home_arrived_show, "Sakamoto Days"))).performClick()
        waitFor("Cap. 2")
        compose.onNode(hasContentDescription(app.getString(R.string.home_mark_read, "Cap. 2"))).performClick()

        assertUndoNoticeStays(app.resources.getQuantityString(R.plurals.marked_read, 1, 1))
    }

    @Test
    fun `dado o aviso de Lendo no Início, quando vou à Obra e leio o último capítulo de uma série concluída do Kavita e volto para tocar Desfazer no aviso antigo, então a obra fica em Lido`() {
        val chapters = listOf(1, 2).map {
            ImportedChapter("9$it", "Cap. $it", UnitKind.CHAPTER, it.toDouble(), ChapterFormat.ARCHIVE, "20|100", 20, "Cap. $it.cbz", 7)
        }
        app.store.importKavita(
            "server-1",
            listOf(
                ImportedWork(
                    "12",
                    "Gantz",
                    WorkType.COMICS,
                    null,
                    2,
                    chapters,
                    WorkDetails(emptyList(), "", emptyList(), Publication(PublicationStatus.COMPLETED, 0)),
                ),
            ),
            at = Instant.now().minus(Duration.ofDays(30)),
        )
        val (cap1, cap2) = app.store.chapters(workId("Gantz"))
        val before = Instant.now().minus(Duration.ofMinutes(130))
        app.store.saveProgress(cap1.id, ChapterProgress(null, StripPosition(5, 20, before, "test-device"), 0))
        val emptyFolder = FolderInMemory(app, emptyList())
        compose.setContent { LibraryApp(app.store, emptyFolder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores) }
        waitFor(continueCap1)

        // Read Cap. 1 to its end from Home so the work moves to Reading by itself and Home shows Undo.
        compose.onNode(hasText(continueCap1) and hasClickAction()).performClick()
        compose.waitForIdle()
        val readFirstAt = Instant.now()
        app.store.saveProgress(cap1.id, ChapterProgress(ReadMark(readFirstAt, ReadMarkSource.READ_TO_END), StripPosition(20, 20, readFirstAt, "test-device"), 1))
        pressBack()
        waitFor(autoNotice(ReadingState.READING))

        // Without touching the notice, open the Work page and finish the last chapter so it moves to Completed by itself.
        compose.onNodeWithText("Gantz").performClick()
        val continueCap2OnWork = app.getString(R.string.continue_reading, "Cap. 2")
        waitFor(continueCap2OnWork)
        compose.onNodeWithText(continueCap2OnWork).performClick()
        compose.waitForIdle()
        // Strictly later in milliseconds so the second automatic change is distinct from the first.
        val readLastAt = maxOf(Instant.now(), readFirstAt.plusMillis(10))
        app.store.saveProgress(cap2.id, ChapterProgress(ReadMark(readLastAt, ReadMarkSource.READ_TO_END), StripPosition(20, 20, readLastAt, "test-device"), 1))
        pressBack()
        waitFor(autoNotice(ReadingState.COMPLETED))
        val completed = stateOf("Gantz")
        assertEquals(ReadingState.COMPLETED, completed.state)

        // Back on Home, the old Reading notice is still waiting; its Undo must not revert Completed.
        pressBack()
        waitFor(autoNotice(ReadingState.READING))
        compose.onNode(hasText(app.getString(R.string.undo)) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { count(autoNotice(ReadingState.READING)) == 0 }

        // Undo writes off the main thread; wait briefly so a wrong revert lands before the check.
        runCatching { compose.waitUntil(2_000) { stateOf("Gantz") != completed } }
        assertEquals(ReadingState.COMPLETED, stateOf("Gantz").state)
        assertEquals(completed, stateOf("Gantz"))
    }
}
