package app.kamayoq.data.kavita

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.kamayoq.core.backup.BackupFormat
import app.kamayoq.core.kavita.ImportedChapter
import app.kamayoq.core.kavita.ImportedWork
import app.kamayoq.core.kavita.RemoteProgress
import app.kamayoq.core.library.ChapterFormat
import app.kamayoq.core.library.FileStamp
import app.kamayoq.core.library.FolderConvention
import app.kamayoq.core.library.UnitKind
import app.kamayoq.core.library.WorkType
import app.kamayoq.core.progress.ChapterProgress
import app.kamayoq.core.progress.ReadingState
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.data.BackupRestore
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.RestoreOpening
import app.kamayoq.data.RestoreResult
import app.kamayoq.data.WorkCovers
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.Properties
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KavitaDisconnectTest {

    private val root: File = Files.createTempDirectory("kamayoq-disconnect").toFile()
    private val drivers = mutableListOf<JdbcSqliteDriver>()
    private val secret: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val localSource = "content://com.android.externalstorage.documents/tree/primary%3AKamayoq"
    private val at = Instant.parse("2026-12-16T12:00:00Z")
    private val halfway = ChapterProgress(null, StripPosition(12, 40, at, "phone-a"), 0)

    private class FakeDownloadClient : KavitaClient() {
        override fun download(address: String, key: String, chapterId: String, target: File, stillWanted: () -> Boolean) {
            target.writeText("chapter-$chapterId")
        }
    }

    private class Harness(
        val store: LibraryStore,
        val files: KavitaChapterFiles,
        val keys: EncryptedKeyFile,
        val covers: WorkCovers,
        val disconnect: KavitaDisconnect,
    )

    private fun open(): Harness {
        val properties = Properties().apply { put("foreign_keys", "true") }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, properties, LibraryStore.schema)
        drivers += driver
        val store = LibraryStore(driver)
        val cache = File(root, "cache-${drivers.size}")
        val downloads = File(root, "downloads-${drivers.size}")
        val covers = WorkCovers(File(root, "covers-${drivers.size}"))
        val files = KavitaChapterFiles(FakeDownloadClient(), cache, downloads)
        val keys = EncryptedKeyFile(File(root, "key-${drivers.size}")) { secret }
        return Harness(store, files, keys, covers, KavitaDisconnect(store, files, keys::delete, covers))
    }

    private fun kavitaWorks(): List<ImportedWork> {
        val kaijuChapters = listOf(
            ImportedChapter("91", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 1.cbz", 7),
            ImportedChapter("92", "Cap. 2", UnitKind.CHAPTER, 2.0, ChapterFormat.ARCHIVE, "40|100", 40, "Cap. 2.cbz", 7),
        )
        val soloChapters = listOf(
            ImportedChapter("93", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "30|100", 30, "Cap. 1.cbz", 8),
        )
        return listOf(
            ImportedWork("12", "Kaiju No. 8", WorkType.COMICS, null, 2, kaijuChapters),
            ImportedWork("13", "Solo Leveling", WorkType.COMICS, null, 2, soloChapters),
        )
    }

    private fun Harness.connectWithWorks(): String {
        store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val server = checkNotNull(store.kavitaServer()).id
        store.markLibraries(server, listOf(2))
        keys.save("http://kavita.example:5000\nsecret-key-1234")
        store.importKavita(server, kavitaWorks())
        return server
    }

    @AfterTest
    fun cleanUp() {
        drivers.forEach { it.close() }
        drivers.clear()
        root.deleteRecursively()
    }

    @Test
    fun `dado o Kavita conectado com obras incluídas e capítulos baixados, quando desconecta mantendo, então o servidor e a chave somem, as obras e os baixados ficam e o progresso e os estados ficam`() {
        val harness = open()
        harness.connectWithWorks()
        val kaiju = harness.store.works().single { it.title == "Kaiju No. 8" }
        val firstChapter = harness.store.chapters(kaiju.id).first { it.name == "Cap. 1" }
        harness.files.download(firstChapter, stillWanted = { true }) { "http://kavita.example:5000" to "secret-key-1234" }
        harness.store.saveProgress(firstChapter.id, halfway)
        harness.store.setReadingState(kaiju.id, ReadingState.READING)

        harness.disconnect.run(deleteWorks = false)

        assertNull(harness.store.kavitaServer())
        assertEquals(StoredKavitaKey.Absent, harness.keys.read())
        assertEquals(listOf("Kaiju No. 8", "Solo Leveling"), harness.store.works().map { it.title })
        assertTrue(harness.files.isDownloaded(firstChapter))
        assertEquals(halfway, harness.store.progress(firstChapter.id))
        assertEquals(ReadingState.READING, harness.store.readingState(kaiju.id).state)
    }

    @Test
    fun `dado o Kavita conectado com obras incluídas, baixados e obras da pasta, quando desconecta apagando, então as obras do Kavita e seus baixados saem e as obras da pasta ficam`() {
        val harness = open()
        val localPath = "Comics/Sakamoto Days/Cap. 001.cbz"
        harness.store.importLocal(localSource, FolderConvention.read(listOf(localPath)), mapOf(localPath to FileStamp(1_000, 5)))
        val localWork = harness.store.works().single { it.title == "Sakamoto Days" }
        val localChapter = harness.store.chapters(localWork.id).single()
        harness.store.saveProgress(localChapter.id, halfway)
        harness.store.setReadingState(localWork.id, ReadingState.ON_HOLD)

        harness.connectWithWorks()
        val kaiju = harness.store.works().single { it.title == "Kaiju No. 8" }
        val firstChapter = harness.store.chapters(kaiju.id).first { it.name == "Cap. 1" }
        harness.files.download(firstChapter, stillWanted = { true }) { "http://kavita.example:5000" to "secret-key-1234" }
        harness.covers.keep(kaiju.id, byteArrayOf(1, 2, 3))
        harness.store.saveProgress(firstChapter.id, halfway)
        harness.store.adoptRemote(firstChapter.id, 20, 40, "2026-12-16T11:00:00", at, LibraryStore.PREVIOUS)
        harness.store.queueProgress(firstChapter.id, 21, at)
        harness.store.setReadingState(kaiju.id, ReadingState.READING)

        harness.disconnect.run(deleteWorks = true)

        assertNull(harness.store.kavitaServer())
        assertEquals(StoredKavitaKey.Absent, harness.keys.read())
        assertEquals(listOf("Sakamoto Days"), harness.store.works().map { it.title })
        assertFalse(harness.files.isDownloaded(firstChapter))
        assertNull(harness.covers.file(kaiju.id))
        assertEquals(halfway, harness.store.progress(localChapter.id))
        assertEquals(ReadingState.ON_HOLD, harness.store.readingState(localWork.id).state)
    }

    @Test
    fun `dado progresso na fila de envio, então a contagem de pendentes e o resumo refletem quantos capítulos aguardam envio`() {
        val harness = open()
        harness.connectWithWorks()
        val kaiju = harness.store.works().single { it.title == "Kaiju No. 8" }
        val (cap1, cap2) = harness.store.chapters(kaiju.id)
        harness.files.download(cap1, stillWanted = { true }) { "http://kavita.example:5000" to "secret-key-1234" }
        harness.store.queueProgress(cap1.id, 12, at)
        harness.store.markSending(cap2.id, 5, at)

        assertEquals(2, harness.store.pendingKavitaProgress())
        assertEquals(
            KavitaDisconnectSummary(works = 2, downloadedChapters = 1, pendingProgress = 2),
            harness.disconnect.summary(),
        )
    }

    @Test
    fun `dado o Kavita desconectado mantendo as obras, quando reconecta ao mesmo servidor e inclui as mesmas bibliotecas, então as obras são as mesmas, sem duplicar`() {
        val harness = open()
        harness.connectWithWorks()
        val worksBefore = harness.store.works()
        val kaiju = worksBefore.single { it.title == "Kaiju No. 8" }
        val solo = worksBefore.single { it.title == "Solo Leveling" }
        val kaijuChaptersBefore = harness.store.chapters(kaiju.id)
        val soloChaptersBefore = harness.store.chapters(solo.id)
        val firstChapter = kaijuChaptersBefore.first { it.name == "Cap. 1" }
        harness.store.saveProgress(firstChapter.id, halfway)
        harness.store.setReadingState(kaiju.id, ReadingState.READING)
        harness.store.setReadingState(solo.id, ReadingState.ON_HOLD)

        harness.disconnect.run(deleteWorks = false)
        assertNull(harness.store.kavitaServer())

        harness.store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val reconnectedServer = checkNotNull(harness.store.kavitaServer()).id
        harness.store.markLibraries(reconnectedServer, listOf(2))
        harness.store.importKavita(reconnectedServer, kavitaWorks())

        assertEquals(worksBefore, harness.store.works())
        assertEquals(mapOf("12" to kaiju.id, "13" to solo.id), harness.store.kavitaWorks(reconnectedServer))
        assertEquals(kaijuChaptersBefore.map { it.id }, harness.store.chapters(kaiju.id).map { it.id })
        assertEquals(soloChaptersBefore.map { it.id }, harness.store.chapters(solo.id).map { it.id })
        assertEquals(halfway, harness.store.progress(firstChapter.id))
        assertEquals(firstChapter.id, harness.store.resumeChapter(kaiju.id)?.id)
        assertEquals(ReadingState.READING, harness.store.readingState(kaiju.id).state)
        assertEquals(ReadingState.ON_HOLD, harness.store.readingState(solo.id).state)
    }

    @Test
    fun `dado um backup feito depois de desconectar mantendo as obras, quando restaura num app vazio, então o restore aceita e as obras do Kavita voltam sem servidor e sem pedir chave`() {
        val original = open()
        original.connectWithWorks()
        val worksBefore = original.store.works()
        val kaiju = worksBefore.single { it.title == "Kaiju No. 8" }
        val kaijuChaptersBefore = original.store.chapters(kaiju.id)
        val firstChapter = kaijuChaptersBefore.first { it.name == "Cap. 1" }
        original.store.saveProgress(firstChapter.id, halfway)
        original.store.setReadingState(kaiju.id, ReadingState.READING)

        original.disconnect.run(deleteWorks = false)
        val exported = BackupFormat.write(original.store.backup("r800", at))

        val restored = open()
        val opening = BackupRestore(restored.store).open { ByteArrayInputStream(exported.toByteArray(Charsets.UTF_8)) }
        val ready = assertIs<RestoreOpening.Ready>(opening)
        assertEquals(emptyList(), ready.backup.servers)

        val result = BackupRestore(restored.store).apply(ready.backup)

        assertEquals(RestoreResult.Restored(kavitaAddress = null), result)
        assertNull(restored.store.kavitaServer())
        assertEquals(worksBefore, restored.store.works())
        assertEquals(kaijuChaptersBefore.map { it.id }, restored.store.chapters(kaiju.id).map { it.id })
        assertEquals(halfway, restored.store.progress(firstChapter.id))
        assertEquals(firstChapter.id, restored.store.resumeChapter(kaiju.id)?.id)
        assertEquals(ReadingState.READING, restored.store.readingState(kaiju.id).state)
    }

    @Test
    fun `dado obras mantidas da conta A, quando conecta a conta B, então é recusado e nada muda`() {
        val harness = open()
        harness.connectWithWorks()
        val worksBefore = harness.store.works()
        val kaiju = worksBefore.single { it.title == "Kaiju No. 8" }
        val solo = worksBefore.single { it.title == "Solo Leveling" }
        val kaijuChaptersBefore = harness.store.chapters(kaiju.id)
        val soloChaptersBefore = harness.store.chapters(solo.id)
        val firstChapter = kaijuChaptersBefore.first { it.name == "Cap. 1" }
        harness.store.saveProgress(firstChapter.id, halfway)
        harness.store.setReadingState(kaiju.id, ReadingState.READING)
        harness.store.setReadingState(solo.id, ReadingState.ON_HOLD)

        harness.disconnect.run(deleteWorks = false)
        assertNull(harness.store.kavitaServer())

        // Decision 6: another account is another reading while kept works of account A exist.
        assertFalse(harness.store.acceptsKavitaAccount(2))
        harness.store.linkKavita("http://kavita.example:5000", "0.9.1.4", 2)

        assertNull(harness.store.kavitaServer())
        assertEquals(worksBefore, harness.store.works())
        assertEquals(kaijuChaptersBefore.map { it.id }, harness.store.chapters(kaiju.id).map { it.id })
        assertEquals(soloChaptersBefore.map { it.id }, harness.store.chapters(solo.id).map { it.id })
        assertEquals(halfway, harness.store.progress(firstChapter.id))
        assertEquals(firstChapter.id, harness.store.resumeChapter(kaiju.id)?.id)
        assertEquals(ReadingState.READING, harness.store.readingState(kaiju.id).state)
        assertEquals(ReadingState.ON_HOLD, harness.store.readingState(solo.id).state)
    }

    @Test
    fun `dado obras mantidas da conta A, quando reconecta a conta A e a série mudou de título no servidor, então a obra mantida é adotada sem cópia`() {
        val harness = open()
        harness.connectWithWorks()
        val worksBefore = harness.store.works()
        val kaiju = worksBefore.single { it.title == "Kaiju No. 8" }
        val solo = worksBefore.single { it.title == "Solo Leveling" }
        val kaijuChaptersBefore = harness.store.chapters(kaiju.id)
        val firstChapter = kaijuChaptersBefore.first { it.name == "Cap. 1" }
        harness.store.saveProgress(firstChapter.id, halfway)
        harness.store.setReadingState(kaiju.id, ReadingState.READING)

        harness.disconnect.run(deleteWorks = false)
        assertNull(harness.store.kavitaServer())

        assertTrue(harness.store.acceptsKavitaAccount(1))
        harness.store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val reconnectedServer = checkNotNull(harness.store.kavitaServer()).id
        harness.store.markLibraries(reconnectedServer, listOf(2))
        val renamed = kavitaWorks().map { work ->
            if (work.path == "12") work.copy(title = "Kaiju No.8") else work
        }
        harness.store.importKavita(reconnectedServer, renamed)

        val worksAfter = harness.store.works()
        assertEquals(listOf("Kaiju No.8", "Solo Leveling"), worksAfter.map { it.title })
        assertEquals(kaiju.id, worksAfter.single { it.title == "Kaiju No.8" }.id)
        assertEquals(mapOf("12" to kaiju.id, "13" to solo.id), harness.store.kavitaWorks(reconnectedServer))
        assertEquals(kaijuChaptersBefore.map { it.id }, harness.store.chapters(kaiju.id).map { it.id })
        assertEquals(halfway, harness.store.progress(firstChapter.id))
        assertEquals(firstChapter.id, harness.store.resumeChapter(kaiju.id)?.id)
        assertEquals(ReadingState.READING, harness.store.readingState(kaiju.id).state)
    }

    @Test
    fun `dado obras mantidas da conta A e a conta A reconectada sem incluir a biblioteca delas, então a fila de envio de progresso nunca traz capítulos das obras mantidas não adotadas`() {
        val harness = open()
        harness.connectWithWorks()
        val kaiju = harness.store.works().single { it.title == "Kaiju No. 8" }
        val keptChapter = harness.store.chapters(kaiju.id).first { it.name == "Cap. 1" }

        harness.disconnect.run(deleteWorks = false)
        assertNull(harness.store.kavitaServer())

        harness.store.linkKavita("http://kavita.example:5000", "0.9.1.4", 1)
        val reconnectedServer = checkNotNull(harness.store.kavitaServer()).id
        harness.store.markLibraries(reconnectedServer, listOf(3))
        val otherChapter = ImportedChapter("201", "Cap. 1", UnitKind.CHAPTER, 1.0, ChapterFormat.ARCHIVE, "25|100", 25, "Cap. 1.cbz", 9)
        harness.store.importKavita(
            reconnectedServer,
            listOf(ImportedWork("20", "Berserk", WorkType.COMICS, null, 3, listOf(otherChapter))),
        )
        val connectedChapter = harness.store.chapters(harness.store.works().single { it.title == "Berserk" }.id).single()

        assertNull(harness.store.syncItem(keptChapter.id))
        assertNotNull(harness.store.syncItem(connectedChapter.id))
        assertEquals(listOf(connectedChapter.id), harness.store.syncItems(reconnectedServer).map { it.chapterId })

        var contacted = false
        val recordingClient = object : KavitaClient() {
            override fun progress(address: String, key: String, chapterId: Int): RemoteProgress {
                contacted = true
                throw IOException("Offline")
            }
        }
        val progressSync = KavitaProgressSync(recordingClient, harness.store, now = { at })
        harness.store.saveProgress(keptChapter.id, halfway)
        progressSync.afterReading("http://kavita.example:5000", "secret-key-1234", keptChapter.id)

        assertFalse(contacted)
        assertEquals(0, harness.store.pendingKavitaProgress())
        val keptBackupChapter = harness.store.backup("r800", at).works
            .single { it.id == kaiju.id }.chapters.single { it.id == keptChapter.id }
        assertNull(keptBackupChapter.outbox)
    }

    @Test
    fun `dado um backup feito com obras mantidas da conta A, quando restaura num app vazio e conecta a conta B, então é recusado e com a conta A a obra é adotada`() {
        val original = open()
        original.connectWithWorks()
        val worksBefore = original.store.works()
        val kaiju = worksBefore.single { it.title == "Kaiju No. 8" }
        val solo = worksBefore.single { it.title == "Solo Leveling" }
        val kaijuChaptersBefore = original.store.chapters(kaiju.id)
        val firstChapter = kaijuChaptersBefore.first { it.name == "Cap. 1" }
        original.store.saveProgress(firstChapter.id, halfway)
        original.store.setReadingState(kaiju.id, ReadingState.READING)

        original.disconnect.run(deleteWorks = false)
        assertNull(original.store.kavitaServer())
        val exported = BackupFormat.write(original.store.backup("r800", at))

        val restored = open()
        val opening = BackupRestore(restored.store).open { ByteArrayInputStream(exported.toByteArray(Charsets.UTF_8)) }
        val ready = assertIs<RestoreOpening.Ready>(opening)
        val result = BackupRestore(restored.store).apply(ready.backup)
        assertEquals(RestoreResult.Restored(kavitaAddress = null), result)
        assertNull(restored.store.kavitaServer())

        assertFalse(restored.store.acceptsKavitaAccount(2))
        restored.store.linkKavita("http://kavita.example:5000", "0.9.1.4", 2)
        assertNull(restored.store.kavitaServer())
        assertEquals(worksBefore, restored.store.works())
        assertEquals(halfway, restored.store.progress(firstChapter.id))
        assertEquals(ReadingState.READING, restored.store.readingState(kaiju.id).state)

        // The same account is recognized even if the server's address changed.
        assertTrue(restored.store.acceptsKavitaAccount(1))
        restored.store.linkKavita("http://kavita-novo.example:5000", "0.9.1.4", 1)
        val reconnectedServer = checkNotNull(restored.store.kavitaServer()).id
        restored.store.markLibraries(reconnectedServer, listOf(2))
        restored.store.importKavita(reconnectedServer, kavitaWorks())

        assertEquals(worksBefore, restored.store.works())
        assertEquals(mapOf("12" to kaiju.id, "13" to solo.id), restored.store.kavitaWorks(reconnectedServer))
        assertEquals(kaijuChaptersBefore.map { it.id }, restored.store.chapters(kaiju.id).map { it.id })
        assertEquals(halfway, restored.store.progress(firstChapter.id))
        assertEquals(firstChapter.id, restored.store.resumeChapter(kaiju.id)?.id)
        assertEquals(ReadingState.READING, restored.store.readingState(kaiju.id).state)
    }

    @Test
    fun `dado obras do Kavita mantidas ao desconectar, quando exporto e restauro o backup, então a fonte vai como disconnected com conta e versão e volta igual`() {
        val known = open()
        known.connectWithWorks()
        known.disconnect.run(deleteWorks = false)
        val knownBackup = known.store.backup("r800", at)
        assertTrue(knownBackup.works.isNotEmpty())
        for (work in knownBackup.works) {
            assertEquals("disconnected:1:${work.versionId}", work.source)
        }
        val restoredKnown = open()
        val knownReady = assertIs<RestoreOpening.Ready>(
            BackupRestore(restoredKnown.store).open {
                ByteArrayInputStream(BackupFormat.write(knownBackup).toByteArray(Charsets.UTF_8))
            },
        )
        assertEquals(RestoreResult.Restored(kavitaAddress = null), BackupRestore(restoredKnown.store).apply(knownReady.backup))
        assertEquals(knownBackup, restoredKnown.store.backup("r800", at))

        val unknown = open()
        unknown.store.linkKavita("http://kavita.example:5000", "0.9.1.4", accountId = null)
        val server = checkNotNull(unknown.store.kavitaServer()).id
        unknown.store.markLibraries(server, listOf(2))
        unknown.store.importKavita(server, kavitaWorks())
        unknown.disconnect.run(deleteWorks = false)
        val unknownBackup = unknown.store.backup("r800", at)
        assertTrue(unknownBackup.works.isNotEmpty())
        for (work in unknownBackup.works) {
            assertEquals("disconnected::${work.versionId}", work.source)
        }
        val restoredUnknown = open()
        val unknownReady = assertIs<RestoreOpening.Ready>(
            BackupRestore(restoredUnknown.store).open {
                ByteArrayInputStream(BackupFormat.write(unknownBackup).toByteArray(Charsets.UTF_8))
            },
        )
        assertEquals(RestoreResult.Restored(kavitaAddress = null), BackupRestore(restoredUnknown.store).apply(unknownReady.backup))
        assertEquals(unknownBackup, restoredUnknown.store.backup("r800", at))
    }
}
