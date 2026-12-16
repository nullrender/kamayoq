// What the page tells the app about where the reader is, run by Node in the CI.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { chapterFraction, chapterOf, contentsOf, navigationQueue, orderedSender, relocatedMessage, scrolledFraction } from '../main/assets/reader/messages.js'

const detail = fraction => ({ section: { current: 2, total: 3 }, cfi: 'epubcfi(/6/6!/4/2)', fraction })

test('dado uma posição no meio virada pela pessoa, então a mensagem leva seção, total, CFI, fração e motivo', () => {
    assert.deepEqual(relocatedMessage(detail(0.5), 'page'),
        { type: 'relocated', section: 2, sections: 3, cfi: 'epubcfi(/6/6!/4/2)', fraction: 0.5, reason: 'page', marker: null })
})

// Milestone C2: the marker of the page's first element goes with the place, for Kavita.
test('dado o marcador do Kavita, então ele vai na mensagem com o lugar', () => {
    assert.equal(relocatedMessage(detail(0.5), 'page', '//body/p[3]').marker, '//body/p[3]')
})

// Piece 14: the view's own event drops the paginator's reason, which tells the person from a re-layout.
test('dado um reajuste do paginator, então o motivo vai como veio, para o Kotlin decidir', () => {
    assert.equal(relocatedMessage(detail(0.5), 'anchor').reason, 'anchor')
})

// In scrolled flow the fork turns next and previous with no reason at all, and only those turns:
// left as null, the app refuses the person's own page turn.
test('dado uma virada sem motivo em Rolar, então ela vai como virada de página da pessoa', () => {
    assert.equal(relocatedMessage(detail(0.5), null).reason, 'page')
})

// The fork measures the end of the page, which passes 1 on the last page by float error or with an
// odd number of columns: the app would refuse the last position.
test('dado a última página com fração acima de 1, então a fração vai como 1', () => {
    assert.equal(relocatedMessage(detail(1.0000000000000002)).fraction, 1)
    assert.equal(relocatedMessage(detail(1.2)).fraction, 1)
})

test('dado uma fração abaixo de 0, então ela vai como 0', () => {
    assert.equal(relocatedMessage(detail(-1e-17)).fraction, 0)
})

test('dado uma fração que não é número, então ela vai como veio e o Kotlin recusa', () => {
    assert.equal(relocatedMessage(detail(undefined)).fraction, undefined)
    assert.ok(Number.isNaN(relocatedMessage(detail(NaN)).fraction))
})

test('dado dois comandos rápidos então o segundo espera a virada anterior terminar', async () => {
    const navigate = navigationQueue()
    const events = []
    let finish
    const gate = new Promise(resolve => { finish = resolve })
    const first = navigate(async () => { events.push('next'); await gate; events.push('done') })
    const second = navigate(() => { events.push('previous') })
    await Promise.resolve()
    assert.deepEqual(events, ['next'])
    finish()
    await Promise.all([first, second])
    assert.deepEqual(events, ['next', 'done', 'previous'])
})

test('dado uma navegação que falhou então a falha chega ao chamador e a próxima ainda executa', async () => {
    const navigate = navigationQueue()
    await assert.rejects(async () => navigate(async () => { throw new Error('Failed turn') }), /Failed turn/)
    assert.equal(await navigate(() => 'next'), 'next')
})

test('dado um sumário com capítulos aninhados então a lista mantém ordem níveis e destinos', () => {
    assert.deepEqual(contentsOf([
        { label: 'Volume 1', href: 'v.xhtml', subitems: [{ label: 'Capítulo 1', href: 'v.xhtml#c1' }] },
        { label: 'Volume 2', href: 'v2.xhtml' },
    ]), [
        { index: 0, title: 'Volume 1', depth: 0, href: 'v.xhtml' },
        { index: 1, title: 'Capítulo 1', depth: 1, href: 'v.xhtml#c1' },
        { index: 2, title: 'Volume 2', depth: 0, href: 'v2.xhtml' },
    ])
})

test('dado um título sem destino então seus capítulos continuam navegáveis', () => {
    assert.deepEqual(contentsOf([{ label: 'Parte', subitems: [{ label: 'Capítulo', href: 'a.xhtml' }] }]),
        [{ index: 0, title: 'Capítulo', depth: 1, href: 'a.xhtml' }])
    assert.deepEqual(contentsOf(null), [])
})

test('dado um sumário enorme ou profundo então o trabalho fica limitado', () => {
    assert.equal(contentsOf(Array.from({ length: 5001 }, () => ({ label: 'x', href: 'a.xhtml' }))).length, 5000)
    let toc = [{ label: 'x', href: 'a.xhtml' }]
    for (let i = 0; i < 40; i++) toc = [{ label: 'x', href: 'a.xhtml', subitems: toc }]
    assert.equal(contentsOf(toc).length, 17)
})

// Milestone B7: reading crosses the chapters of a split file.
test('dado o item do sumário que o leitor diz, então o capítulo é o que o app deu a esse item', () => {
    const ofItem = [0, 0, 1, 2, 3, 3, 4, 4]
    assert.equal(chapterOf(ofItem, { id: 4 }), 3)
    assert.equal(chapterOf(ofItem, { id: 7 }), 4)
})

test('dado uma página antes do primeiro item, ou um item que o app não conhece, então é o primeiro capítulo', () => {
    assert.equal(chapterOf([2, 3], null), 0)
    assert.equal(chapterOf([2, 3], undefined), 0)
    assert.equal(chapterOf([2, 3], { id: 9 }), 0)
    assert.equal(chapterOf(undefined, { id: 0 }), 0)
})

test('dado a fração do livro no meio do capítulo, então a fração do capítulo é a parte dele já passada', () => {
    assert.equal(chapterFraction(0.375, 0.25, 0.75), 0.25)
    assert.equal(chapterFraction(0.8, 0.4, 0.8), 1)
})

test('dado uma página que começa antes ou acaba depois do capítulo, então a fração fica entre 0 e 1', () => {
    assert.equal(chapterFraction(0.39, 0.4, 0.8), 0)
    assert.equal(chapterFraction(0.81, 0.4, 0.8), 1)
})

test('dado um começo ou um fim de capítulo que a página não mede, então a fração é desconhecida, não zero', () => {
    assert.equal(chapterFraction(0.5, null, 0.8), null)
    assert.equal(chapterFraction(0.5, 0.4, undefined), null)
    assert.equal(chapterFraction(NaN, 0.4, 0.8), null)
    assert.equal(chapterFraction(0.5, 0.4, 0.4), null)
})

test('dado uma mensagem que demora a ficar pronta e outra imediata, então elas saem na ordem em que foram pedidas', async () => {
    const sent = []
    const post = orderedSender(message => sent.push(message))
    let finish
    const slow = new Promise(resolve => { finish = resolve })
    post(async () => { await slow; return 'relocated' })
    const last = post(() => 'end')
    await Promise.resolve()
    assert.deepEqual(sent, [])
    finish()
    await last
    assert.deepEqual(sent, ['relocated', 'end'])
})

test('dado uma mensagem que falha ao ser feita, então as seguintes ainda saem', async () => {
    const sent = []
    const post = orderedSender(message => sent.push(message))
    post(() => { throw new Error('quebrou') })
    await post(() => 'end')
    assert.deepEqual(sent, ['end'])
})

test('dado uma seção curta de duas telas em Rolar, quando está no topo ou rolada até o fundo, então mede o fim do que se vê', () => {
    // At the top of a 2-screen section: half the section is already on screen (matches page 1 of 2 in Pages).
    assert.equal(scrolledFraction({
        fraction: 0, sectionFraction: 0, sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 1400,
    }), 0.5)
    // At the bottom of a 2-screen section: top is at 0.5, bottom reaches the end (1).
    assert.equal(scrolledFraction({
        fraction: 0.5, sectionFraction: 0.5, sectionStart: 0, sectionEnd: 1,
        visibleStart: 700, visibleEnd: 1400, viewSize: 1400,
    }), 1)
    // Shorter than one screen: the whole section is already visible.
    assert.equal(scrolledFraction({
        fraction: 0, sectionFraction: 0, sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 500,
    }), 1)
})

test('dado uma seção em Rolar parada a até 2 px do fundo por arredondamento, então a fração fecha em 1 e antes disso segue proporcional', () => {
    assert.equal(scrolledFraction({
        fraction: 699 / 1400.4, sectionFraction: 699 / 1400.4, sectionStart: 0, sectionEnd: 1,
        visibleStart: 699, visibleEnd: 1399, viewSize: 1400.4,
    }), 1)
    assert.equal(scrolledFraction({
        fraction: 0.495, sectionFraction: 0.495, sectionStart: 0, sectionEnd: 1,
        visibleStart: 495, visibleEnd: 995, viewSize: 1000,
    }), 0.995)
})

test('dado um livro de várias seções em Rolar, quando rola na última seção ou atravessa a fronteira entre seções, então a fração do livro acompanha o fundo da tela', () => {
    // Last section [0.5, 1], two screens tall, scrolled to the bottom: reaches 1 of the book.
    assert.equal(scrolledFraction({
        fraction: 0.75, sectionFraction: 0.5, sectionStart: 0.5, sectionEnd: 1,
        visibleStart: 700, visibleEnd: 1400, viewSize: 1400,
    }), 1)
    // Viewport straddling the previous section and the current one: only 250 px of this 1000 px view is visible.
    assert.equal(scrolledFraction({
        fraction: 0.5, sectionFraction: 0, sectionStart: 0.5, sectionEnd: 1,
        visibleStart: -250, visibleEnd: 250, viewSize: 1000,
    }), 0.625)
})

test('dado uma seção grande em pedaços no modo Rolar, quando chega ao fundo de um pedaço intermediário ou do último, então só o último fecha a seção em 1', () => {
    assert.equal(scrolledFraction({
        fraction: 0.125, sectionFraction: 0.125, sectionStart: 0, sectionEnd: 1,
        visibleStart: 500, visibleEnd: 1000, viewSize: 1000, chunks: 4, lastChunk: false,
    }), 0.25)
    assert.equal(scrolledFraction({
        fraction: 0.875, sectionFraction: 0.875, sectionStart: 0, sectionEnd: 1,
        visibleStart: 500, visibleEnd: 1000, viewSize: 1000, chunks: 4, lastChunk: true,
    }), 1)
})

test('dado um capítulo de romance dividido em Rolar rolado até o fundo, então chapterFraction chega a 1', () => {
    const bookFraction = scrolledFraction({
        fraction: 0.75, sectionFraction: 0.75, sectionStart: 0, sectionEnd: 1,
        visibleStart: 2100, visibleEnd: 2800, viewSize: 2800,
    })
    assert.equal(chapterFraction(bookFraction, 0.5, 1), 1)
})

test('dado uma seção em pedaços de tamanhos desiguais em Rolar, quando a pessoa rola só para baixo até o fim, então o progresso acompanha o peso real de cada pedaço sem voltar para trás', () => {
    // Chunks are weighted by markup bounds in section-chunks.js: [0, 0.65], [0.65, 0.67], [0.67, 1].
    // Chunk 1 holds only 2 % of the section and fits on one screen; dividing its visible share by
    // chunks (1/3) overshoots to ~0.98 and then drops back to ~0.69 on entering chunk 2.
    const bottomOfChunk0 = scrolledFraction({
        fraction: 0.58, sectionFraction: 0.58, endSectionFraction: 0.65,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 5800, visibleEnd: 6500, viewSize: 6500, chunks: 3, lastChunk: false,
    })
    const wholeSmallChunk1 = scrolledFraction({
        fraction: 0.65, sectionFraction: 0.65, endSectionFraction: 0.67,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 200, chunks: 3, lastChunk: false,
    })
    const topOfChunk2 = scrolledFraction({
        fraction: 0.67, sectionFraction: 0.67, endSectionFraction: 0.6865,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 165, viewSize: 3300, chunks: 3, lastChunk: true,
    })
    const middleOfChunk2 = scrolledFraction({
        fraction: 0.77, sectionFraction: 0.77, endSectionFraction: 0.84,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 1000, visibleEnd: 1700, viewSize: 3300, chunks: 3, lastChunk: true,
    })
    // Within 2 px of the bottom of the last chunk: still closes at 1 despite fractional scroll clamping.
    const nearBottomOfChunk2 = scrolledFraction({
        fraction: 0.93, sectionFraction: 0.93, endSectionFraction: 0.9998,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 2599, visibleEnd: 3299, viewSize: 3300.4, chunks: 3, lastChunk: true,
    })

    assert.ok(
        wholeSmallChunk1 >= bottomOfChunk0
            && topOfChunk2 >= wholeSmallChunk1
            && middleOfChunk2 >= topOfChunk2
            && nearBottomOfChunk2 >= middleOfChunk2,
        `scrolled progress went backwards: ${[bottomOfChunk0, wholeSmallChunk1, topOfChunk2, middleOfChunk2, nearBottomOfChunk2].join(' -> ')}`,
    )
    assert.equal(bottomOfChunk0, 0.65)
    assert.equal(wholeSmallChunk1, 0.67)
    assert.equal(topOfChunk2, 0.6865)
    assert.equal(middleOfChunk2, 0.84)
    assert.equal(nearBottomOfChunk2, 1)
})

test('dado uma seção em pedaços desiguais dentro de um livro de várias seções em Rolar, quando atravessa um pedaço curto, então a fração do livro e a do capítulo avançam sem pular ao fim', () => {
    // Section occupies [0.25, 0.75] of the book; chunk 1 spans [0.5, 0.625] of the section and fits
    // on one screen, while chunk 2 spans [0.625, 1]. A split-file chapter sits at [0.5, 0.625] of
    // the book: overshooting chunk 1 prematurely marks the chapter finished (1) and then drops back.
    const inSmallChunk1 = scrolledFraction({
        fraction: 0.5, sectionFraction: 0.5, endSectionFraction: 0.625,
        sectionStart: 0.25, sectionEnd: 0.75,
        visibleStart: 0, visibleEnd: 700, viewSize: 200, chunks: 3, lastChunk: false,
    })
    const intoChunk2 = scrolledFraction({
        fraction: 0.5625, sectionFraction: 0.625, endSectionFraction: 0.671875,
        sectionStart: 0.25, sectionEnd: 0.75,
        visibleStart: 0, visibleEnd: 125, viewSize: 1000, chunks: 3, lastChunk: true,
    })

    assert.equal(inSmallChunk1, 0.5625)
    assert.equal(intoChunk2, 0.5859375)
    assert.equal(chapterFraction(inSmallChunk1, 0.5, 0.625), 0.5)
    assert.equal(chapterFraction(intoChunk2, 0.5, 0.625), 0.6875)
})

test('dado uma seção grande cujos pedaços finais ficaram vazios em Rolar, quando o primeiro pedaço concentra todo o texto, então o progresso avança até 1 sem salto abrupto', () => {
    // Trailing empty chunks merge into the last non-empty chunk's bounds [0, 1] in split.fraction()
    // even though chunks is 3; dividing by chunks stalls around 0.66 and then jumps to 1 at the end.
    const firstScreen = scrolledFraction({
        fraction: 0, sectionFraction: 0, endSectionFraction: 0.5,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 1400, chunks: 3, lastChunk: true,
    })
    const justBeforeEnd = scrolledFraction({
        fraction: 0.495, sectionFraction: 0.495, endSectionFraction: 0.995,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 495, visibleEnd: 995, viewSize: 1000, chunks: 3, lastChunk: true,
    })
    const atEnd = scrolledFraction({
        fraction: 0.5, sectionFraction: 0.5, endSectionFraction: 1,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 500, visibleEnd: 1000, viewSize: 1000, chunks: 3, lastChunk: true,
    })

    assert.equal(firstScreen, 0.5)
    assert.equal(justBeforeEnd, 0.995)
    assert.equal(atEnd, 1)
})

test('dado uma fração de fim em Rolar fora dos limites ou inválida, então fica presa entre o começo e 1 ou cai de volta na fração do paginator', () => {
    // Float overshoot past 1 stays clamped to 1 without letting an intermediate chunk exceed the section.
    assert.equal(scrolledFraction({
        fraction: 0.9, sectionFraction: 0.9, endSectionFraction: 1.0000000000000002,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 900, visibleEnd: 1000, viewSize: 1000, chunks: 3, lastChunk: false,
    }), 1)
    // An end fraction behind the leading edge never pulls progress backwards past sectionFraction.
    assert.equal(scrolledFraction({
        fraction: 0.65, sectionFraction: 0.65, endSectionFraction: 0.6,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 100, viewSize: 1000, chunks: 3, lastChunk: false,
    }), 0.65)
    // A non-finite endSectionFraction falls back to the paginator's reported book fraction.
    assert.equal(scrolledFraction({
        fraction: 0.4, sectionFraction: 0.4, endSectionFraction: NaN,
        sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 1400, chunks: 3, lastChunk: false,
    }), 0.4)
})

test('dado geometria ausente ou zerada em Rolar, então cai de volta na fração relatada pelo paginator', () => {
    assert.equal(scrolledFraction({
        fraction: 0.4, sectionFraction: 0.4, sectionStart: 0, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 0,
    }), 0.4)
    assert.equal(scrolledFraction({
        fraction: 0.4, sectionFraction: 0.4, sectionStart: null, sectionEnd: 1,
        visibleStart: 0, visibleEnd: 700, viewSize: 1400,
    }), 0.4)
})
