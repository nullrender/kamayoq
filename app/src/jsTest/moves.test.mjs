// Slice 5: the chapter steps of a book and the place inside a chapter for Go to.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { anchorWithFallback, isAtLastPage, itemInPieces, neighbourOf, withinSpan } from '../main/assets/reader/moves.js'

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
