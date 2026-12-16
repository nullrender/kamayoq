// Slice 5: the chapter steps of a book and the place inside a chapter for Go to.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { anchorWithFallback, neighbourOf, withinSpan } from '../main/assets/reader/moves.js'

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
