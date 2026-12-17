package app.kamayoq.core.progress

import app.kamayoq.core.kavita.KavitaProgress
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConflictComparisonTest {
    private val oct08 = Instant.parse("2026-10-08T15:00:00Z")
    private val oct10 = Instant.parse("2026-10-10T23:14:00Z")

    @Test
    fun `dado o caso 5 do desenho com cap 3 mais recente aqui e cap 1430 mais adiantado no Kavita, quando comparo, então local é mais recente e Kavita é mais adiantado`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 2, place = 4)
        val remote = ConflictPoint(at = oct08, chapterOrder = 1429, place = 40)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.HERE, badges.moreRecent)
        assertEquals(ConflictSide.REMOTE, badges.furtherAhead)
    }

    @Test
    fun `dado o mesmo capítulo com este aparelho mais recente e mais adiantado, quando comparo, então as duas marcas apontam para este aparelho`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 0, place = 12)
        val remote = ConflictPoint(at = oct08, chapterOrder = 0, place = 5)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.HERE, badges.moreRecent)
        assertEquals(ConflictSide.HERE, badges.furtherAhead)
    }

    @Test
    fun `dado o mesmo capítulo com o Kavita mais recente e mais adiantado, quando comparo, então as duas marcas apontam para o Kavita`() {
        val here = ConflictPoint(at = oct08, chapterOrder = 0, place = 4)
        val remote = ConflictPoint(at = oct10, chapterOrder = 0, place = 9)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.REMOTE, badges.moreRecent)
        assertEquals(ConflictSide.REMOTE, badges.furtherAhead)
    }

    @Test
    fun `dado o mesmo capítulo com este aparelho mais recente atrás do Kavita, quando comparo, então este aparelho é mais recente e o Kavita é mais adiantado`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 0, place = 2)
        val remote = ConflictPoint(at = oct08, chapterOrder = 0, place = 10)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.HERE, badges.moreRecent)
        assertEquals(ConflictSide.REMOTE, badges.furtherAhead)
    }

    @Test
    fun `dado empate na data, quando comparo, então nenhum lado é mais recente e quem está à frente continua marcado`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 0, place = 3)
        val remote = ConflictPoint(at = oct10, chapterOrder = 0, place = 8)

        val badges = ConflictComparison.compare(here, remote)

        assertNull(badges.moreRecent)
        assertEquals(ConflictSide.REMOTE, badges.furtherAhead)
    }

    @Test
    fun `dado empate na posição do mesmo capítulo, quando comparo, então nenhum lado é mais adiantado e quem é mais recente continua marcado`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 0, place = 6)
        val remote = ConflictPoint(at = oct08, chapterOrder = 0, place = 6)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.HERE, badges.moreRecent)
        assertNull(badges.furtherAhead)
    }

    @Test
    fun `dado empate na data e na posição, quando comparo, então nenhuma marca aparece`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 4, place = 6)
        val remote = ConflictPoint(at = oct10, chapterOrder = 4, place = 6)

        assertEquals(ConflictBadges.NONE, ConflictComparison.compare(here, remote))
    }

    @Test
    fun `dado data ausente em um dos lados, quando comparo, então não há marca de mais recente e a posição ainda decide quem está mais adiantado`() {
        val here = ConflictPoint(at = oct10, chapterOrder = 1, place = 12)
        val remote = ConflictPoint(at = null, chapterOrder = 1, place = 4)

        val badges = ConflictComparison.compare(here, remote)

        assertNull(badges.moreRecent)
        assertEquals(ConflictSide.HERE, badges.furtherAhead)
    }

    @Test
    fun `dado capítulos diferentes com página menor no capítulo posterior, quando comparo, então a ordem do capítulo decide quem está mais adiantado`() {
        val here = ConflictPoint(at = oct08, chapterOrder = 9, place = 1)
        val remote = ConflictPoint(at = oct10, chapterOrder = 1, place = 30)

        val badges = ConflictComparison.compare(here, remote)

        assertEquals(ConflictSide.REMOTE, badges.moreRecent)
        assertEquals(ConflictSide.HERE, badges.furtherAhead)
    }

    @Test
    fun `dado posição interna ausente, quando comparo capítulos diferentes então a ordem decide e no mesmo capítulo não há marca de mais adiantado`() {
        val differentChapters = ConflictComparison.compare(
            here = ConflictPoint(at = oct10, chapterOrder = 5, place = null),
            remote = ConflictPoint(at = oct08, chapterOrder = 2, place = null),
        )
        assertEquals(ConflictSide.HERE, differentChapters.furtherAhead)

        val sameChapter = ConflictComparison.compare(
            here = ConflictPoint(at = oct10, chapterOrder = 5, place = null),
            remote = ConflictPoint(at = oct08, chapterOrder = 5, place = null),
        )
        assertEquals(ConflictSide.HERE, sameChapter.moreRecent)
        assertNull(sameChapter.furtherAhead)
    }

    @Test
    fun `dado datas vindas do Kavita em UTC com ou sem Z, quando interpreto, então viram o instante UTC certo e entradas inválidas ou data zero viram nulo`() {
        assertEquals(Instant.parse("2026-11-02T10:00:00Z"), KavitaProgress.parseServerAt("2026-11-02T10:00:00"))
        assertEquals(Instant.parse("2026-11-02T10:00:00.1234567Z"), KavitaProgress.parseServerAt("2026-11-02T10:00:00.1234567"))
        assertEquals(Instant.parse("2026-11-02T10:00:00Z"), KavitaProgress.parseServerAt("2026-11-02T10:00:00Z"))
        assertNull(KavitaProgress.parseServerAt(null))
        assertNull(KavitaProgress.parseServerAt(""))
        assertNull(KavitaProgress.parseServerAt("x"))
        assertNull(KavitaProgress.parseServerAt("0001-01-01T00:00:00"))
    }
}
