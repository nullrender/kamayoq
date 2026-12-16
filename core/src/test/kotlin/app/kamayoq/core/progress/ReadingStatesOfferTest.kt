package app.kamayoq.core.progress

import app.kamayoq.core.library.Publication
import app.kamayoq.core.library.PublicationStatus
import app.kamayoq.core.library.WorkType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The end block's "Mark as Completed" offer (P2, option 1, 22/11/2026): shown on the last chapter
// or volume only when the app cannot set Completed by itself.
class ReadingStatesOfferTest {

    private fun offer(
        state: ReadingState? = ReadingState.READING,
        type: WorkType = WorkType.COMICS,
        publication: Publication = Publication.UNKNOWN,
        isLast: Boolean = true,
        everyOtherRead: Boolean = true,
    ) = ReadingStates.offerMarkCompleted(state, type, publication, isLast, everyOtherRead)

    @Test
    fun `dado uma obra local no último capítulo, então oferece Marcar como Lido`() {
        for (type in listOf(WorkType.COMICS, WorkType.NOVELS)) {
            for (state in listOf(null, ReadingState.READING, ReadingState.WANT_TO_READ, ReadingState.ON_HOLD, ReadingState.DROPPED)) {
                assertTrue(offer(state = state, type = type, publication = Publication.UNKNOWN), "$type $state")
            }
        }
    }

    @Test
    fun `dado um livro no último volume, local ou do Kavita com qualquer publicação, então oferece Marcar como Lido`() {
        val publications = listOf(
            Publication.UNKNOWN,
            Publication(PublicationStatus.ONGOING, 0),
            Publication(PublicationStatus.HIATUS, 0),
            Publication(PublicationStatus.COMPLETED, 0),
            Publication(PublicationStatus.COMPLETED, 2),
            Publication(PublicationStatus.CANCELLED, 0),
        )
        for (publication in publications) {
            assertTrue(offer(type = WorkType.BOOKS, publication = publication), "$publication")
        }
    }

    @Test
    fun `dado uma série do Kavita Cancelada no último capítulo, então oferece Marcar como Lido`() {
        for (type in listOf(WorkType.COMICS, WorkType.NOVELS)) {
            assertTrue(offer(type = type, publication = Publication(PublicationStatus.CANCELLED, 0)), "$type missing=0")
            assertTrue(offer(type = type, publication = Publication(PublicationStatus.CANCELLED, null)), "$type missing=null")
        }
    }

    @Test
    fun `dado uma série do Kavita em andamento, em hiato ou Concluída, então não oferece Marcar como Lido`() {
        val publications = listOf(
            Publication(PublicationStatus.ONGOING, 0),
            Publication(PublicationStatus.HIATUS, 0),
            Publication(PublicationStatus.COMPLETED, 0),
            Publication(PublicationStatus.COMPLETED, 3),
        )
        for (type in listOf(WorkType.COMICS, WorkType.NOVELS)) {
            for (publication in publications) {
                assertFalse(offer(type = type, publication = publication), "$type $publication")
            }
        }
    }

    @Test
    fun `dado uma obra já em Lido, então não oferece Marcar como Lido`() {
        assertFalse(offer(state = ReadingState.COMPLETED, type = WorkType.COMICS, publication = Publication.UNKNOWN))
        assertFalse(offer(state = ReadingState.COMPLETED, type = WorkType.BOOKS, publication = Publication.UNKNOWN))
        assertFalse(offer(state = ReadingState.COMPLETED, type = WorkType.COMICS, publication = Publication(PublicationStatus.CANCELLED, 0)))
    }

    @Test
    fun `dado um capítulo ou volume que não é o último, então não oferece Marcar como Lido`() {
        assertFalse(offer(type = WorkType.COMICS, publication = Publication.UNKNOWN, isLast = false))
        assertFalse(offer(type = WorkType.BOOKS, publication = Publication.UNKNOWN, isLast = false))
        assertFalse(offer(type = WorkType.NOVELS, publication = Publication(PublicationStatus.CANCELLED, 0), isLast = false))
    }

    @Test
    fun `dado o último capítulo de uma obra local com um capítulo anterior sem marca, então não oferece Marcar como Lido`() {
        for (type in listOf(WorkType.COMICS, WorkType.NOVELS)) {
            assertFalse(offer(type = type, publication = Publication.UNKNOWN, everyOtherRead = false), "$type")
        }
    }

    @Test
    fun `dado o último volume de um livro com um volume anterior sem marca, então não oferece Marcar como Lido`() {
        assertFalse(offer(type = WorkType.BOOKS, publication = Publication.UNKNOWN, everyOtherRead = false))
        assertFalse(offer(type = WorkType.BOOKS, publication = Publication(PublicationStatus.COMPLETED, 0), everyOtherRead = false))
    }
}
