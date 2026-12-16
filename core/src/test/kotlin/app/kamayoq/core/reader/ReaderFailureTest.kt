package app.kamayoq.core.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderFailureTest {

    @Test
    fun `dado falha de seção antes da restauração, quando classifico, então continua como erro fatal`() {
        assertEquals(ReaderFailure.Fatal, ReaderFailure.classify(ReaderFailure.SECTION_FAILED, restored = false))
    }

    @Test
    fun `dado falha de seção depois da restauração, quando classifico, então vira aviso sem bloquear a leitura`() {
        assertEquals(ReaderFailure.SectionNotice, ReaderFailure.classify(ReaderFailure.SECTION_FAILED, restored = true))
    }

    @Test
    fun `dado livro de layout fixo, quando classifico antes ou depois da restauração, então diz que layout fixo não abre`() {
        assertEquals(ReaderFailure.FixedLayout, ReaderFailure.classify(ReaderFailure.FIXED_LAYOUT, restored = false))
        assertEquals(ReaderFailure.FixedLayout, ReaderFailure.classify(ReaderFailure.FIXED_LAYOUT, restored = true))
    }

    @Test
    fun `dado erro de página ou código desconhecido, quando classifico antes ou depois da restauração, então continua como erro fatal`() {
        assertEquals(ReaderFailure.Fatal, ReaderFailure.classify("page-error", restored = false))
        assertEquals(ReaderFailure.Fatal, ReaderFailure.classify("page-error", restored = true))
        assertEquals(ReaderFailure.Fatal, ReaderFailure.classify("open-failed", restored = true))
    }
}
