// The settings panel's look as CSS (slice 5): defaults under the book, what the person chose over it.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { DEFAULT_LOOK, checkedLook, stylesOf, sidesOf, hostBackgroundOf, probeLanguage, readableColor, applyReadableColors, refreshReadableColors } from '../main/assets/reader/look.js'

const ORIGIN = 'https://appassets.androidplatform.net'
const look = changes => ({ ...DEFAULT_LOOK, background: '#EFE4CC', text: '#3A2E20', ...changes })

test('dado os padrões, então nada vai por cima do livro além do fundo do tema', () => {
    const [before, after] = stylesOf(look({}), ORIGIN)
    assert.match(before, /:where\(html\) \{ font-size: 18px; \}/)
    assert.match(before, /:where\(body\) \{ font-family: 'Literata', serif; line-height: 1\.5; text-align: left; hyphens: none; color: #3A2E20; \}/)
    assert.doesNotMatch(before, /!important/)
    assert.equal(after, 'html, body { background-color: #EFE4CC !important; }')
})

test('dado as letras, então cada arquivo vem da pasta de letras do leitor', () => {
    const [before] = stylesOf(look({}), ORIGIN)
    assert.match(before, /font-family: 'EB Garamond'; src: url\('https:\/\/appassets\.androidplatform\.net\/reader\/fonts\/EBGaramond\.ttf'\)/)
    assert.equal(before.match(/@font-face/g).length, 12)
})

test('dado o tamanho escolhido, então ele vence o tamanho do livro no texto corrido', () => {
    const [before, after] = stylesOf(look({ size: 22, chosen: ['size'] }), ORIGIN)
    assert.match(before, /:where\(html\) \{ font-size: 22px; \}/)
    assert.match(after, /html \{ font-size: 22px !important; \}/)
    assert.match(after, /body p, body li, body dd, body blockquote \{ font-size: 1rem !important; \}/)
})

test('dado a letra escolhida, então ela vence a do livro, menos no código', () => {
    const [, after] = stylesOf(look({ font: 'garamond', chosen: ['font'] }), ORIGIN)
    assert.match(after, /font-family: 'EB Garamond', serif !important;/)
})

test('dado a letra trocada sem ser escolhida, então ela fica só por baixo do livro', () => {
    const [before, after] = stylesOf(look({ font: 'plex' }), ORIGIN)
    assert.match(before, /:where\(body\) \{ font-family: 'IBM Plex Serif', serif;/)
    assert.doesNotMatch(after, /font-family/)
})

test('dado Justificar e hifenizar, então o texto justifica e hifeniza, menos o que o livro centra', () => {
    const [, after] = stylesOf(look({ justify: true, chosen: ['justify'] }), ORIGIN)
    assert.match(after, /html:not\(\[data-kamayoq-measuring\]\) body p:not\(\[data-kamayoq-align\]\)/)
    assert.match(after, /\{ text-align: justify !important; hyphens: auto !important; \}/)
})

test('dado o recuo desligado e o espaço entre parágrafos escolhidos, então os dois vencem o livro', () => {
    const [, after] = stylesOf(look({ indent: false, paragraphSpacing: 8, chosen: ['indent', 'paragraphSpacing'] }), ORIGIN)
    assert.match(after, /body p:not\(\[data-kamayoq-align\]\) \{ text-indent: 0 !important; \}/)
    assert.match(after, /body p \{ margin-top: 0 !important; margin-bottom: 0\.8em !important; \}/)
})

test('dado a entrelinha escolhida, então ela vale no corpo e no texto corrido', () => {
    const [, after] = stylesOf(look({ lineHeight: 18, chosen: ['lineHeight'] }), ORIGIN)
    assert.match(after, /body, body p, body li, body dd, body blockquote \{ line-height: 1\.8 !important; \}/)
})

test('dado a margem do painel, então o paginador recebe vão zero e o dobro dela, e o fundo do tema vai para trás do livro', () => {
    // foliate-js puts half of each side margin and half of its column gap beside the text.
    assert.deepEqual(sidesOf(look({ margin: 16 })), { gap: '0%', 'margin-left': '32px', 'margin-right': '32px' })
    assert.equal(hostBackgroundOf(look({})), '#EFE4CC')
})

test('dado um valor que o app não manda, então a aparência inteira é recusada', () => {
    for (const bad of [
        { font: 'comic-sans' },
        { size: 30 },
        { size: 18.5 },
        { lineHeight: '1.5' },
        { background: 'red; } body { display: none' },
        { text: '#12345' },
        { chosen: ['color'] },
        { justify: 'yes' },
    ]) assert.equal(checkedLook(look(bad)), null, JSON.stringify(bad))
    assert.equal(checkedLook(null), null)
})

test('dado uma aparência certa, então ela passa sem nada a mais', () => {
    const good = look({ size: 20, chosen: ['size'] })
    assert.deepEqual(checkedLook({ ...good, extra: 'x' }), good)
})

test('dado um nome de letra herdado de Object.prototype, então a aparência é recusada', () => {
    for (const font of ['toString', 'constructor', '__proto__', 'hasOwnProperty'])
        assert.equal(checkedLook(look({ font })), null, font)
})

// Slice 5, choice after research (kamayoq-notes, research slice-5-small-choices, fallback-code.md).
test('dado a Atkinson, então a reserva é sem serifa, e a das três serifadas é serifada', () => {
    const [before] = stylesOf(look({ font: 'atkinson' }), ORIGIN)
    assert.match(before, /font-family: 'Atkinson Hyperlegible', sans-serif;/)
    const [beforeSerif] = stylesOf(look({ font: 'garamond' }), ORIGIN)
    assert.match(beforeSerif, /font-family: 'EB Garamond', serif;/)
})

test('dado a letra escolhida, então ela não chega ao código nem ao que está dentro dele', () => {
    const [, after] = stylesOf(look({ font: 'plex', chosen: ['font'] }), ORIGIN)
    assert.match(after, /body, body \*:not\(code, pre, kbd, samp, tt, var\):not\(code \*, pre \*, kbd \*, samp \*, tt \*, var \*\) \{ font-family: 'IBM Plex Serif', serif !important; \}/)
})

// Slice 5, choice after research (hyphenation-text.md): the warning is about the book's own language.
test('dado o idioma declarado do livro, então a medida da hifenização é nele', () => {
    assert.equal(probeLanguage('pt-BR'), 'pt-BR')
    assert.equal(probeLanguage('en'), 'en')
})

test('dado um livro sem idioma ou em chinês, japonês ou coreano, então não há medida nem aviso', () => {
    for (const lang of [undefined, null, '', 'zh', 'zh-Hant', 'ja', 'ko', 'ko-KR'])
        assert.equal(probeLanguage(lang), null, String(lang))
})

test('dado texto escuro sobre fundo escuro ou preto, então vale a cor de texto do tema', () => {
    assert.equal(readableColor('rgb(34, 34, 34)', '#11100E', '#E9E8E5'), '#E9E8E5')
    assert.equal(readableColor('rgb(0, 0, 0)', '#11100E', '#E9E8E5'), '#E9E8E5')
    assert.equal(readableColor('rgb(34, 34, 34)', '#000000', '#D9D7DE'), '#D9D7DE')
    assert.equal(readableColor('rgb(0, 0, 0)', '#000000', '#D9D7DE'), '#D9D7DE')
})

test('dado um link com cor própria abaixo de 4,5:1 no tema escuro ou preto, então vale a cor de texto do tema', () => {
    assert.equal(readableColor('rgb(0, 0, 238)', '#11100E', '#E9E8E5'), '#E9E8E5')
    assert.equal(readableColor('rgb(0, 0, 238)', '#000000', '#D9D7DE'), '#D9D7DE')
    assert.equal(readableColor('rgb(139, 0, 0)', '#11100E', '#E9E8E5'), '#E9E8E5')
})

test('dado texto claro sobre fundo claro ou sépia, então vale a cor de texto do tema', () => {
    assert.equal(readableColor('rgb(255, 255, 255)', '#F7F6F3', '#1C1A17'), '#1C1A17')
    assert.equal(readableColor('rgb(230, 224, 210)', '#EFE4CC', '#3A2E20'), '#3A2E20')
})

test('dado cores no limite de 4,5:1 da WCAG, então 4,5:1 ou mais fica e abaixo disso troca para a cor do tema', () => {
    assert.equal(readableColor('#767676', '#FFFFFF', '#1C1A17'), '#767676')
    assert.equal(readableColor('#777777', '#FFFFFF', '#1C1A17'), '#1C1A17')
    assert.equal(readableColor('#757575', '#000000', '#D9D7DE'), '#757575')
    assert.equal(readableColor('#747474', '#000000', '#D9D7DE'), '#D9D7DE')
})

test('dado texto semitransparente, então o contraste mede a cor composta sobre o fundo do tema', () => {
    assert.equal(readableColor('rgba(255, 255, 255, 0.25)', '#000000', '#D9D7DE'), '#D9D7DE')
    assert.equal(readableColor('rgba(255, 255, 255, 0.8)', '#000000', '#D9D7DE'), 'rgba(255, 255, 255, 0.8)')
})

test('dado texto ou link do livro com contraste de pelo menos 4,5:1 com o fundo do tema, então a cor do livro continua', () => {
    assert.equal(readableColor('rgb(34, 34, 34)', '#F7F6F3', '#1C1A17'), 'rgb(34, 34, 34)')
    assert.equal(readableColor('rgb(0, 0, 0)', '#F7F6F3', '#1C1A17'), 'rgb(0, 0, 0)')
    assert.equal(readableColor('rgb(0, 0, 238)', '#F7F6F3', '#1C1A17'), 'rgb(0, 0, 238)')
    assert.equal(readableColor('rgb(125, 180, 255)', '#11100E', '#E9E8E5'), 'rgb(125, 180, 255)')
})

test('dado nenhum fundo de tema ou uma cor que não é entendida, então a cor do livro continua', () => {
    assert.equal(readableColor('rgb(34, 34, 34)', null, '#E9E8E5'), 'rgb(34, 34, 34)')
    assert.equal(readableColor('rgb(34, 34, 34)', '#11100E', null), 'rgb(34, 34, 34)')
    assert.equal(readableColor('currentColor', '#11100E', '#E9E8E5'), 'currentColor')
})

test('dado texto escondido com cor transparente ou alfa zero, então a cor continua sem troca em qualquer tema', () => {
    for (const [background, fallback] of [
        ['#F7F6F3', '#1C1A17'],
        ['#EFE4CC', '#3A2E20'],
        ['#11100E', '#E9E8E5'],
        ['#000000', '#D9D7DE'],
    ]) {
        for (const hidden of [
            'transparent',
            'rgba(0, 0, 0, 0)',
            'rgba(255, 255, 255, 0)',
            '#0000',
            '#00000000',
            'rgb(255 255 255 / 0)',
            'rgb(0 0 0 / 0%)',
            'color(srgb 0 0 0 / 0)',
        ]) {
            assert.equal(readableColor(hidden, background, fallback), hidden, `${hidden} on ${background}`)
        }
    }
})

test('dado texto do livro sobre o fundo próprio de uma caixa, então a cor fica quando alcança 4,5:1 contra esse fundo', () => {
    assert.equal(readableColor('rgb(248, 248, 242)', '#272822', '#1C1A17'), 'rgb(248, 248, 242)')
    assert.equal(readableColor('rgb(102, 217, 239)', '#272822', '#1C1A17'), 'rgb(102, 217, 239)')
    assert.equal(readableColor('rgb(26, 26, 26)', '#EEEEEE', '#E9E8E5'), 'rgb(26, 26, 26)')
})

// Node has no DOM: this minimal stylesheet document carries only what applyReadableColors reads
// and mutates for CSS rules, so rule-level color decisions run here before the emulator.
const fakeStyle = (initial = {}) => {
    const props = new Map(
        Object.entries(initial).map(([name, value]) => [name.toLowerCase(), { value, priority: '' }]),
    )
    return {
        getPropertyValue: name => props.get(name.toLowerCase())?.value ?? '',
        getPropertyPriority: name => props.get(name.toLowerCase())?.priority ?? '',
        setProperty: (name, value, priority = '') => props.set(name.toLowerCase(), { value, priority }),
        removeProperty: name => { props.delete(name.toLowerCase()) },
    }
}

const fakeStylesheetDoc = ruleSpecs => {
    const cssRules = ruleSpecs.map(({ selectorText, style }) => ({
        type: 1,
        selectorText,
        style: fakeStyle(style),
    }))
    return {
        documentElement: { matches: () => false },
        body: { getAttribute: () => null, append() {} },
        head: { prepend() {}, append() {} },
        styleSheets: [{ disabled: false, ownerNode: null, cssRules }],
        querySelector: () => null,
        querySelectorAll: () => [],
        createElement: () => ({ setAttribute() {}, style: fakeStyle(), remove() {}, textContent: '' }),
        defaultView: null,
        cssRules,
    }
}

test('dado pseudo-elementos com fundo opaco próprio e cor legível sobre ele, então a cor do livro continua em qualquer tema', () => {
    const doc = fakeStylesheetDoc([
        { selectorText: '.tag::before', style: { content: "'Nota'", 'background-color': 'rgb(204, 0, 0)', color: 'rgb(255, 255, 255)' } },
        { selectorText: '.dropcap::first-letter', style: { 'background-color': 'rgb(139, 0, 0)', color: 'rgb(255, 255, 255)' } },
        { selectorText: '::selection', style: { 'background-color': 'rgb(255, 255, 204)', color: 'rgb(0, 0, 0)' } },
    ])

    applyReadableColors(doc, { background: '#F7F6F3', text: '#1C1A17' })
    assert.equal(doc.cssRules[0].style.getPropertyValue('color'), 'rgb(255, 255, 255)')
    assert.equal(doc.cssRules[1].style.getPropertyValue('color'), 'rgb(255, 255, 255)')
    assert.equal(doc.cssRules[2].style.getPropertyValue('color'), 'rgb(0, 0, 0)')

    refreshReadableColors(doc, { background: '#11100E', text: '#E9E8E5' })
    assert.equal(doc.cssRules[0].style.getPropertyValue('color'), 'rgb(255, 255, 255)')
    assert.equal(doc.cssRules[1].style.getPropertyValue('color'), 'rgb(255, 255, 255)')
    assert.equal(doc.cssRules[2].style.getPropertyValue('color'), 'rgb(0, 0, 0)')
})

test('dado pseudo-elemento com fundo opaco próprio e cor abaixo de 4,5:1 sobre esse fundo, então troca por cor legível contra o fundo dele', () => {
    const doc = fakeStylesheetDoc([
        { selectorText: '.tag::before', style: { content: "'Nota'", 'background-color': 'rgb(204, 0, 0)', color: 'rgb(153, 0, 0)' } },
    ])

    applyReadableColors(doc, { background: '#F7F6F3', text: '#1C1A17' })
    const color = doc.cssRules[0].style.getPropertyValue('color')
    assert.notEqual(color, 'rgb(153, 0, 0)')
    assert.equal(readableColor(color, 'rgb(204, 0, 0)', '__low__'), color)
})

test('dado pseudo-elemento sem fundo próprio, então a cor segue o contraste contra o fundo do tema', () => {
    const doc = fakeStylesheetDoc([
        { selectorText: '.note::before', style: { content: "'Nota: '", color: 'rgb(34, 34, 34)' } },
    ])

    applyReadableColors(doc, { background: '#11100E', text: '#E9E8E5' })
    assert.equal(doc.cssRules[0].style.getPropertyValue('color'), '#E9E8E5')

    refreshReadableColors(doc, { background: '#F7F6F3', text: '#1C1A17' })
    assert.equal(doc.cssRules[0].style.getPropertyValue('color'), 'rgb(34, 34, 34)')
})

