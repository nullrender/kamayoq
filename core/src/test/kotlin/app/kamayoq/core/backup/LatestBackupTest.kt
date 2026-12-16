package app.kamayoq.core.backup

import app.kamayoq.core.library.FolderEntry
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LatestBackupTest {

    private val saoPaulo = ZoneId.of("America/Sao_Paulo")

    private fun file(name: String, isFolder: Boolean = false) =
        FolderEntry(id = "doc:$name", name = name, isFolder = isFolder, size = 100, modified = 1)

    private fun instant(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(saoPaulo).toInstant()

    @Test
    fun `dado vários arquivos de backup na pasta Backups, então o último backup é o de data mais recente`() {
        val entries = listOf(
            file("kamayoq_2026-11-10_08-15.json"),
            file("kamayoq_2026-12-16_14-30.json"),
            file("kamayoq_2026-12-01_22-00.json"),
        )

        assertEquals(instant(2026, 12, 16, 14, 30), BackupFormat.latestBackup(entries, saoPaulo))
    }

    @Test
    fun `dado um arquivo de backup com sufixo numérico do provedor, então a data dele é reconhecida`() {
        val entries = listOf(
            file("kamayoq_2026-12-10_08-15.json"),
            file("kamayoq_2026-12-16_14-30 (1).json"),
        )

        assertEquals(instant(2026, 12, 16, 14, 30), BackupFormat.latestBackup(entries, saoPaulo))
    }

    @Test
    fun `dado pastas, outros arquivos e nomes com data inválida em Backups, então eles são ignorados`() {
        val entries = listOf(
            file("kamayoq_2026-12-20_10-00.json", isFolder = true),
            file("notas.txt"),
            file("backup_2026-12-20_10-00.json"),
            file("kamayoq_2026-02-31_10-00.json"),
            file("kamayoq_2026-12-15_09-00.json"),
        )

        assertEquals(instant(2026, 12, 15, 9, 0), BackupFormat.latestBackup(entries, saoPaulo))
    }

    @Test
    fun `dado nenhum arquivo de backup válido em Backups, então o resultado é nulo`() {
        val entries = listOf(
            file("notas.txt"),
            file("kamayoq_2026-12-20_10-00.json", isFolder = true),
        )

        assertNull(BackupFormat.latestBackup(entries, saoPaulo))
        assertNull(BackupFormat.latestBackup(emptyList(), saoPaulo))
    }
}
