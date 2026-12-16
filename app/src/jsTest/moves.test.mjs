// Slice 5: the chapter steps of a book and the place inside a chapter for Go to.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { anchorWithFallback, isAtLastPage, itemInPieces, neighbourOf, tocLocator, withinSpan } from '../main/assets/reader/moves.js'

const contents = [
    { index: 0, href: 's1.xhtml', depth: 0 },
    { index: 1, href: 's2.xhtml', depth: 0 },
    { index: 2, href: 's2.xhtml#parte', depth: 1 },
    { index: 3, href: 's3.xhtml', depth: 0 },
]

test('dado a página sob um item do sumário, então o próximo e o anterior são os vizinhos dele', () => {
    assert.equal(neighbourOf(contents, 's2.xhtml', 1), 2)
    assert.equal(neighbourOf(contents, 's2.xhtml', -1), 0)
})

test('dado o primeiro ou o último item, então não há para onde ir', () => {
    assert.equal(neighbourOf(contents, 's1.xhtml', -1), null)
    assert.equal(neighbourOf(contents, 's3.xhtml', 1), null)
})

test('dado a página sob nenhum item, então o próximo é o primeiro e não há anterior', () => {
    assert.equal(neighbourOf(contents, undefined, 1), 0)
    assert.equal(neighbourOf(contents, undefined, -1), null)
    assert.equal(neighbourOf([], undefined, 1), null)
})

test('dado itens consecutivos do sumário com o mesmo destino, quando peço próximo ou anterior, então pula os iguais sem ficar parado', () => {
    const duplicated = [
        { index: 0, tocId: 0, href: 'p.xhtml', depth: 0 },
        { index: 1, tocId: 1, href: 'c1.xhtml', depth: 0 },
        { index: 2, tocId: 2, href: 'c1.xhtml', depth: 1 },
        { index: 3, tocId: 3, href: 'c2.xhtml', depth: 0 },
    ]
    assert.equal(neighbourOf(duplicated, 'c1.xhtml', 1), 3)
    assert.equal(neighbourOf(duplicated, 'c1.xhtml', -1), 0)
    assert.equal(neighbourOf(duplicated, { id: 1, href: 'c1.xhtml' }, 1), 3)
    assert.equal(neighbourOf(duplicated, { id: 2, href: 'c1.xhtml' }, -1), 0)
})

test('dado itens com o mesmo destino no começo ou no fim do sumário, quando peço além da ponta, então não há para onde ir', () => {
    const atEnds = [
        { index: 0, tocId: 0, href: 'c1.xhtml', depth: 0 },
        { index: 1, tocId: 1, href: 'c1.xhtml', depth: 1 },
        { index: 2, tocId: 2, href: 'c2.xhtml', depth: 0 },
        { index: 3, tocId: 3, href: 'c2.xhtml', depth: 1 },
    ]
    assert.equal(neighbourOf(atEnds, 'c1.xhtml', 1), 2)
    assert.equal(neighbourOf(atEnds, 'c1.xhtml', -1), null)
    assert.equal(neighbourOf(atEnds, { id: 1, href: 'c1.xhtml' }, -1), null)
    assert.equal(neighbourOf(atEnds, 'c2.xhtml', 1), null)
    assert.equal(neighbourOf(atEnds, { id: 2, href: 'c2.xhtml' }, 1), null)
    assert.equal(neighbourOf(atEnds, { id: 3, href: 'c2.xhtml' }, -1), 1)
})

test('dado um título de grupo sem destino no meio do sumário, quando peço próximo ou anterior, então avança ou recua sem voltar ao começo do livro', () => {
    // Item 1 in the book's TOC is a destination-less group heading between c1 (id 0) and c2 (id 2).
    const grouped = [
        { index: 0, tocId: 0, href: 'c1.xhtml', depth: 0 },
        { index: 1, tocId: 2, href: 'c2.xhtml#cap-2', depth: 1 },
        { index: 2, tocId: 3, href: 'c3.xhtml', depth: 0 },
    ]
    assert.equal(neighbourOf(grouped, { id: 1, href: null }, 1), 1)
    assert.equal(neighbourOf(grouped, { id: 1, href: null }, -1), 0)
})

test('dado um título de grupo sem destino nas pontas ou sem posição no sumário, então nunca volta para trás nem pula ao item 0', () => {
    const grouped = [
        { index: 0, tocId: 1, href: 'c1.xhtml#cap-1', depth: 1 },
        { index: 1, tocId: 2, href: 'c2.xhtml', depth: 0 },
    ]
    // Group at id 0, before the first navigable item.
    assert.equal(neighbourOf(grouped, { id: 0, href: null }, 1), 0)
    assert.equal(neighbourOf(grouped, { id: 0, href: null }, -1), null)
    // Group at id 3, after the last navigable item.
    assert.equal(neighbourOf(grouped, { id: 3, href: null }, 1), null)
    assert.equal(neighbourOf(grouped, { id: 3, href: null }, -1), 1)
    // Destination-less item with no position, or a destination absent from contents: never jump back to item 0.
    assert.equal(neighbourOf(grouped, { href: null }, 1), null)
    assert.equal(neighbourOf(grouped, { href: null }, -1), null)
    assert.equal(neighbourOf(grouped, '', 1), null)
    assert.equal(neighbourOf(grouped, '', -1), null)
    assert.equal(neighbourOf(grouped, 'missing.xhtml', 1), null)
})

test('dado capítulos ilegíveis no meio do sumário, quando peço próximo ou anterior, então pula os ilegíveis até o seguinte legível', () => {
    const failed = item => item.href.startsWith('s2.xhtml')
    assert.equal(neighbourOf(contents, 's1.xhtml', 1, failed), 3)
    assert.equal(neighbourOf(contents, 's3.xhtml', -1, failed), 0)
    // When every remaining item in that direction failed, stepping stops cleanly.
    const tailFailed = item => item.href !== 's1.xhtml'
    assert.equal(neighbourOf(contents, 's1.xhtml', 1, tailFailed), null)
    // Before the first item or on a destination-less group, failed targets are skipped too.
    const grouped = [
        { index: 0, tocId: 1, href: 's1.xhtml', depth: 1 },
        { index: 1, tocId: 2, href: 's2.xhtml', depth: 1 },
        { index: 2, tocId: 3, href: 's3.xhtml', depth: 0 },
    ]
    assert.equal(neighbourOf(grouped, null, 1, item => item.href === 's1.xhtml'), 1)
    assert.equal(neighbourOf(grouped, { id: 0, href: null }, 1, item => item.href === 's1.xhtml'), 1)
    assert.equal(neighbourOf(grouped, { id: 4, href: null }, -1, item => item.href === 's3.xhtml'), 1)
})

test('dado uma seção em pedaços no último capítulo do primeiro pedaço, então o item atual é esse capítulo e não o último da seção', () => {
    const book = [
        { index: 0, tocId: 0, href: 's1.xhtml#cap-1', depth: 0 },
        { index: 1, tocId: 1, href: 's1.xhtml#cap-2', depth: 0 },
        { index: 2, tocId: 2, href: 's1.xhtml#cap-3', depth: 0 },
        { index: 3, tocId: 3, href: 's1.xhtml#cap-4', depth: 0 },
    ]
    const here = book.map(({ index, href }) => ({ index, href, fragment: href.split('#')[1] }))
    // Piece 0 renders only cap-1 and cap-2 (at or before the current page); later headings live in other chunks.
    const positionOf = fragment => ({ 'cap-1': -1, 'cap-2': 0 }[fragment] ?? null)

    const current = itemInPieces(book, here, positionOf, 0, null)
    assert.equal(current, book[1])
    assert.equal(neighbourOf(book, current, 1), 2)
    assert.equal(neighbourOf(book, current, -1), 0)
})

test('dado uma página num pedaço adiante antes do primeiro título dele, então o item atual vem do último título em pedaço anterior', () => {
    const book = [
        { index: 0, tocId: 0, href: 's1.xhtml#cap-1', depth: 0 },
        { index: 1, tocId: 1, href: 's1.xhtml#cap-2', depth: 0 },
        { index: 2, tocId: 2, href: 's1.xhtml#cap-3', depth: 0 },
        { index: 3, tocId: 3, href: 's1.xhtml#cap-4', depth: 0 },
    ]
    const here = book.map(({ index, href }) => ({ index, href, fragment: href.split('#')[1] }))
    // Piece 1 starts with the rest of cap-2, before cap-3's heading.
    const positionOf = fragment => (fragment === 'cap-3' ? 1 : null)
    const pieceOf = href => ({ 's1.xhtml#cap-1': 0, 's1.xhtml#cap-2': 0, 's1.xhtml#cap-3': 1, 's1.xhtml#cap-4': 1 }[href])

    const current = itemInPieces(book, here, positionOf, 1, pieceOf)
    assert.equal(current, book[1])
    assert.equal(neighbourOf(book, current, 1), 2)
    assert.equal(neighbourOf(book, current, -1), 0)
})

test('dado uma seção em pedaços com entrada no começo dela sem âncora, então uma página antes da primeira âncora pertence a essa entrada', () => {
    const book = [
        { index: 0, tocId: 0, href: 's1.xhtml', depth: 0 },
        { index: 1, tocId: 1, href: 's1.xhtml#cap-2', depth: 1 },
        { index: 2, tocId: 2, href: 's2.xhtml', depth: 0 },
    ]
    const here = [
        { index: 0, href: 's1.xhtml', fragment: null },
        { index: 1, href: 's1.xhtml#cap-2', fragment: 'cap-2' },
    ]
    const positionOf = fragment => (fragment === 'cap-2' ? 1 : null)

    const current = itemInPieces(book, here, positionOf, 0, null)
    assert.equal(current, book[0])
    assert.equal(neighbourOf(book, current, 1), 1)
    assert.equal(neighbourOf(book, current, -1), null)
})

const chunkedBook = [
    { index: 0, tocId: 0, href: 's1.xhtml#cap-1', depth: 0 },
    { index: 1, tocId: 1, href: 's1.xhtml#cap-2', depth: 0 },
    { index: 2, tocId: 2, href: 's1.xhtml#cap-3', depth: 0 },
    { index: 3, tocId: 3, href: 's1.xhtml#cap-4', depth: 0 },
    { index: 4, tocId: 4, href: 's2.xhtml', depth: 0 },
]

const chunkDoc = (piece, headings = {}) => ({ piece, headings: new Map(Object.entries(headings)) })

const rangeIn = doc => ({
    startContainer: { getRootNode: () => doc },
    comparePoint: element => doc.headings.get(element.fragment),
})

const makeLocator = ({ findHeadingPieces = async () => null, mountedDocs = null } = {}) => tocLocator({
    contents: chunkedBook,
    sectionOf: href => (href.startsWith('s1.xhtml') ? 0 : 1),
    isChunked: section => section === 0,
    piecesOf: section => (section === 0 ? { first: 0, count: 6 } : { first: 6, count: 1 }),
    unitIndexOf: doc => (Number.isInteger(doc?.piece) ? doc.piece : -1),
    fragmentOf: (doc, fragment) => (doc?.headings?.has(fragment) ? { fragment } : null),
    findHeadingPieces,
    mountedDocs,
})

test('dado uma seção acima do limite de medição num pedaço sem título na tela, quando um pedaço anterior já mostrou título, então usa o último título conhecido antes deste pedaço', async () => {
    const locate = makeLocator()
    const piece0 = chunkDoc(0, { 'cap-1': -1 })
    const piece1 = chunkDoc(1, { 'cap-2': -1 })
    const piece2 = chunkDoc(2)
    const piece4 = chunkDoc(4, { 'cap-3': -1 })

    locate.observe(0, piece0)
    locate.observe(0, piece1)
    // A heading seen in a later piece must not override an earlier known heading.
    locate.observe(0, piece4)

    const current = await locate({
        section: { current: 0 },
        range: rangeIn(piece2),
        tocItem: { id: 3, href: 's1.xhtml#cap-4' },
    })

    assert.equal(current, chunkedBook[1])
    assert.equal(neighbourOf(chunkedBook, current, 1), 2)
    assert.equal(neighbourOf(chunkedBook, current, -1), 0)
})

test('dado uma seção acima do limite de medição aberta num pedaço sem título na tela com o pedaço anterior montado, então usa o título do pedaço anterior', async () => {
    const piece1 = chunkDoc(1, { 'cap-2': -1 })
    const piece2 = chunkDoc(2)
    const locate = makeLocator({ mountedDocs: () => [piece1, piece2] })

    const current = await locate({
        section: { current: 0 },
        range: rangeIn(piece2),
        tocItem: { id: 3, href: 's1.xhtml#cap-4' },
    })

    assert.equal(current, chunkedBook[1])
    assert.equal(neighbourOf(chunkedBook, current, 1), 2)
    assert.equal(neighbourOf(chunkedBook, current, -1), 0)
})

test('dado uma seção acima do limite de medição num pedaço sem título acima na tela e sem título anterior conhecido, então cai de volta no item do TOCProgress', async () => {
    const locate = makeLocator()
    const piece2 = chunkDoc(2, { 'cap-3': 1 })
    const piece3 = chunkDoc(3)
    const piece4 = chunkDoc(4, { 'cap-4': -1 })
    // Only a later piece was observed, so no heading before piece 2 or 3 is known.
    locate.observe(0, piece4)

    const fallbackItem = { id: 3, href: 's1.xhtml#cap-4' }
    const noHeadingsInPiece = await locate({
        section: { current: 0 },
        range: rangeIn(piece3),
        tocItem: fallbackItem,
    })
    assert.equal(noHeadingsInPiece, fallbackItem)
    assert.equal(neighbourOf(chunkedBook, noHeadingsInPiece, 1), 4)
    assert.equal(neighbourOf(chunkedBook, noHeadingsInPiece, -1), 2)

    // Heading further down in the same piece: TOCProgress already names the preceding chapter.
    const beforeHeadingItem = { id: 1, href: 's1.xhtml#cap-2' }
    const headingBelow = await locate({
        section: { current: 0 },
        range: rangeIn(piece2),
        tocItem: beforeHeadingItem,
    })
    assert.equal(headingBelow, beforeHeadingItem)
    assert.equal(neighbourOf(chunkedBook, headingBelow, 1), 2)
    assert.equal(neighbourOf(chunkedBook, headingBelow, -1), 0)

    // Even when TOCProgress reports no item yet, null (not undefined) lets Next step to item 0.
    const beforeFirst = await locate({
        section: { current: 0 },
        range: rangeIn(piece3),
        tocItem: null,
    })
    assert.equal(beforeFirst, null)
    assert.equal(neighbourOf(chunkedBook, beforeFirst, 1), 0)
})

test('dado uma seção em pedaços quando falta location.range ou o documento está fora dos pedaços, então cai de volta no item do TOCProgress sem ficar mudo', async () => {
    const locate = makeLocator({
        findHeadingPieces: async () => new Map([
            ['s1.xhtml#cap-1', 0],
            ['s1.xhtml#cap-2', 1],
            ['s1.xhtml#cap-3', 2],
            ['s1.xhtml#cap-4', 3],
        ]),
    })

    const tocItem = { id: 1, href: 's1.xhtml#cap-2' }
    const withoutRange = await locate({ section: { current: 0 }, range: null, tocItem })
    assert.equal(withoutRange, tocItem)
    assert.equal(neighbourOf(chunkedBook, withoutRange, 1), 2)
    assert.equal(neighbourOf(chunkedBook, withoutRange, -1), 0)

    const detached = chunkDoc(null)
    const outsideUnits = await locate({ section: { current: 0 }, range: rangeIn(detached), tocItem })
    assert.equal(outsideUnits, tocItem)
    assert.equal(neighbourOf(chunkedBook, outsideUnits, 1), 2)

    const withoutRangeOrToc = await locate({ section: { current: 0 }, range: undefined, tocItem: undefined })
    assert.equal(withoutRangeOrToc, null)
    assert.equal(neighbourOf(chunkedBook, withoutRangeOrToc, 1), 0)
})

test('dado um capítulo de 0,2 a 0,6 do livro, então metade dele fica em 0,4', () => {
    assert.ok(Math.abs(withinSpan(0.2, 0.6, 0.5) - 0.4) < 1e-9)
    assert.equal(withinSpan(0.2, 0.6, 0), 0.2)
    // The whole of a chapter stays inside it: its end is where the next one starts (Gemini's review
    // of slice 5, finding 9).
    assert.ok(withinSpan(0.2, 0.6, 1) < 0.6 && withinSpan(0.2, 0.6, 1) > 0.599, String(withinSpan(0.2, 0.6, 1)))
})

test('dado o começo ou o fim do capítulo desconhecido, então não há lugar', () => {
    assert.equal(withinSpan(null, 0.6, 0.5), null)
    assert.equal(withinSpan(0.2, undefined, 0.5), null)
})

test('dado um documento renderizado, quando o lugar salvo resolve, então devolve esse lugar sem usar a reserva', () => {
    const rendered = { defaultView: {}, querySelector: () => ({}) }
    const anchor = anchorWithFallback(() => 'saved', () => assert.fail('fallback must not run'))
    assert.equal(anchor(rendered), 'saved')
})

test('dado um documento renderizado, quando o lugar salvo falha ou some, então cai na reserva do capítulo ou no início da seção', () => {
    const rendered = { defaultView: {}, querySelector: () => ({}) }
    assert.equal(anchorWithFallback(() => null, () => 'chapter-start')(rendered), 'chapter-start')
    assert.equal(anchorWithFallback(() => { throw new Error('broken') }, () => 'chapter-start')(rendered), 'chapter-start')
    assert.equal(anchorWithFallback(() => null, () => null)(rendered), 0)
})

test('dado o documento completo fora da tela, quando o lugar salvo não existe mais, então cai na reserva do capítulo', () => {
    const full = { defaultView: null, querySelector: () => null }
    assert.equal(anchorWithFallback(() => null, () => 'chapter-start')(full), 'chapter-start')
})

test('dado o esqueleto de pedaços fora da tela, quando o lugar salvo não resolve nele, então devolve nulo sem cair na reserva', () => {
    // In section-chunks.js's skeleton, paragraphs are empty placeholders without their inline
    // children: falling back to the chapter heading there locks locate() onto the heading's chunk
    // instead of letting it check the full document.
    const skeleton = {
        defaultView: null,
        querySelector: selector => selector === '[data-foliate-chunk]' ? {} : null,
    }
    assert.equal(anchorWithFallback(() => null, () => 'heading-in-earlier-chunk')(skeleton), null)
})

test('dado Rolar no fundo com a última unidade curta toda visível abaixo da primária, então conta como fim do livro', () => {
    const sections = [{ linear: 'yes' }, { linear: 'yes' }]
    const spans = {
        0: { start: -589, end: 411 },
        1: { start: 411, end: 612.2 },
    }
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: true, size: 612, primaryUnitIndex: 0, sections,
        unitSpan: i => spans[i] ?? null,
    }), true)

    // Still past the bottom of the viewport by more than the 2 px scroll tolerance.
    const overflowing = { 0: { start: -585, end: 415 }, 1: { start: 415, end: 616.2 } }
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: true, size: 612, primaryUnitIndex: 0, sections,
        unitSpan: i => overflowing[i] ?? null,
    }), false)
})

test('dado duas colunas no último spread com a última unidade curta toda visível ao lado da primária, então conta como fim do livro', () => {
    const sections = [{ linear: 'yes' }, { linear: 'yes' }, { linear: 'yes' }, { linear: 'yes' }]
    const spans = {
        2: { start: -800, end: 400 },
        3: { start: 400, end: 800.4 },
    }
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 800, primaryUnitIndex: 2, sections,
        unitSpan: i => spans[i] ?? null,
    }), true)

    // Trailing unit extends into another spread.
    const nextSpread = { 2: { start: -800, end: 400 }, 3: { start: 400, end: 1200 } }
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 800, primaryUnitIndex: 2, sections,
        unitSpan: i => nextSpread[i] ?? null,
    }), false)
})

test('dado o fim do primeiro de três pedaços de uma seção grande mesmo com atEnd verdadeiro, então não conta como fim do livro', () => {
    const sections = [{ linear: 'yes' }, { linear: 'yes' }, { linear: 'yes' }]
    // Later chunks not loaded yet (or still loading).
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 400, primaryUnitIndex: 0, sections,
        unitSpan: i => (i === 0 ? { start: -3600, end: 400 } : null),
    }), false)
    // Second chunk loaded and rendered past the current page, third unloaded.
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 400, primaryUnitIndex: 0, sections,
        unitSpan: i => (i === 0 ? { start: -3600, end: 400 } : i === 1 ? { start: 400, end: 4400 } : null),
    }), false)
    // Two-column spread where the second chunk begins in the right column and continues past it.
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 800, primaryUnitIndex: 0, sections,
        unitSpan: i => (i === 0 ? { start: -3200, end: 400 } : i === 1 ? { start: 400, end: 4400 } : null),
    }), false)
})

test('dado o último pedaço ou unidades posteriores não lineares, quando está no fim, então conta como fim do livro', () => {
    const sections = [{ linear: 'yes' }, { linear: 'no' }, { linear: 'no' }]
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 400, primaryUnitIndex: 0, sections,
        unitSpan: i => (i === 0 ? { start: -800, end: 400 } : null),
    }), true)

    // A non-linear unit followed by an unloaded linear unit still holds the end back.
    const withLinearAfter = [{ linear: 'yes' }, { linear: 'no' }, { linear: 'yes' }]
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 400, primaryUnitIndex: 0, sections: withLinearAfter,
        unitSpan: i => (i === 0 ? { start: -800, end: 400 } : null),
    }), false)
})

test('dado atEnd falso ou primária ainda carregando, então nunca conta como fim do livro', () => {
    const sections = [{ linear: 'yes' }]
    assert.equal(isAtLastPage({
        atEnd: false, scrolled: false, size: 400, primaryUnitIndex: 0, sections,
        unitSpan: () => ({ start: 0, end: 400 }),
    }), false)
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 400, primaryUnitIndex: 0, sections,
        unitSpan: () => null,
    }), false)
    assert.equal(isAtLastPage({
        atEnd: true, scrolled: false, size: 0, primaryUnitIndex: 0, sections,
        unitSpan: () => ({ start: 0, end: 0 }),
    }), false)
})
