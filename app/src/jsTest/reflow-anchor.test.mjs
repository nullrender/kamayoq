// Paginated reflow anchor: footer guard thresholds and visible-anchor overlap.
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { chooseReflowPage, isAnchorVisible } from '../../../third_party/foliate-js/reflow-anchor.js'

const caseOf = changes => ({
    startPage: 4,
    midPage: 5,
    remainingHeight: 81,
    availableHeight: 700,
    lineHeight: 27,
    columnCount: 1,
    columnInSpread: 0,
    verticalText: false,
    ...changes,
})

// Minimal Range double following DOM comparePoint and compareBoundaryPoints
// (0 = START_TO_START, 1 = START_TO_END, 2 = END_TO_END, 3 = END_TO_START).
const fakeRange = (doc, start, end = start, { connected = true } = {}) => {
    const startContainer = { isConnected: connected, ownerDocument: doc }
    const endContainer = { isConnected: connected, ownerDocument: doc }
    return {
        startContainer,
        startOffset: start,
        endContainer,
        endOffset: end,
        collapsed: start === end,
        comparePoint(node, offset) {
            if (node.ownerDocument !== doc) throw new Error('WrongDocumentError')
            if (offset < start) return -1
            if (offset > end) return 1
            return 0
        },
        compareBoundaryPoints(how, source) {
            if (source.startContainer.ownerDocument !== doc) throw new Error('WrongDocumentError')
            const selfEdge = how === 0 || how === 3 ? start : end
            const sourceEdge = how === 0 || how === 1 ? source.startOffset : source.endOffset
            return Math.sign(selfEdge - sourceEdge)
        },
    }
}

test('dado o começo nas últimas 4 linhas e o meio na página seguinte, quando decido a página, então avança uma página e acima de 4 linhas fica na do começo', () => {
    // 3 lines remaining at 18 px / 1.5 (81 px -> 3 lines <= 4, and 81 <= 175 px).
    assert.equal(chooseReflowPage(caseOf({ remainingHeight: 81 })), 5)
    // Exact 4-line height with zero bottom slack still advances.
    assert.equal(chooseReflowPage(caseOf({ remainingHeight: 108 })), 5)
    // 5 full lines (5 * 27 = 135 px) stay on the start page so no unread text is skipped.
    assert.equal(chooseReflowPage(caseOf({ remainingHeight: 135 })), 4)
    // Small font (14 px / 1.2 = 16.8 px): 120 px is inside the last quarter (17 %)
    // yet spans over 7 lines, so the 4-line limit keeps the start page.
    assert.equal(chooseReflowPage(caseOf({ lineHeight: 16.8, remainingHeight: 120 })), 4)
})

test('dado o começo na 4ª linha de baixo para cima com folga na área útil, quando decido a página, então avança uma página e na 5ª linha fica na do começo', () => {
    // Frame height 767 px with 24 px top/bottom margins gives 719 px usable height
    // (pageBottom = 743 px). At 18 px / 1.5 (27 px line-height), 26 lines take 702 px,
    // leaving 17 px of slack below the last line. A start on the 4th line from the
    // bottom (top = 619, followed by 646, 673, 700) leaves 743 - 619 = 124 px:
    // strictly above 4 * 27 = 108 px yet fitting only 4 lines (< 5 * 27 = 135 px),
    // and still below the 25 % cap (179.75 px).
    const s24 = changes => caseOf({
        startPage: 2,
        midPage: 3,
        availableHeight: 719,
        lineHeight: 27,
        columnCount: 1,
        columnInSpread: 0,
        ...changes,
    })
    // 4th line from bottom (top = 619 -> 124 px remaining): 4 lines fit, so advance.
    assert.equal(chooseReflowPage(s24({ remainingHeight: 124 })), 3)
    // Still only 4 full lines (4 * 27 + 26 px slack = 134 px < 5 * 27 = 135 px): advance.
    assert.equal(chooseReflowPage(s24({ remainingHeight: 134 })), 3)
    // Exact 5-line boundary (5 * 27 = 135 px): 5 lines fit, so stay on the start page.
    assert.equal(chooseReflowPage(s24({ remainingHeight: 135 })), 2)
    // 5th line from bottom on the same column (top = 592 -> 743 - 592 = 151 px): stay.
    assert.equal(chooseReflowPage(s24({ remainingHeight: 151 })), 2)
})

test('dado letra grande em que 4 linhas passam de um quarto da tela, quando o começo cai até um quarto ou acima dele, então o teto de um quarto decide', () => {
    // 26 px / 2.0 = 52 px per line: 4 lines = 208 px, but 25 % of 700 px is 175 px.
    assert.equal(chooseReflowPage(caseOf({ startPage: 2, midPage: 3, lineHeight: 52, remainingHeight: 175 })), 3)
    assert.equal(chooseReflowPage(caseOf({ startPage: 2, midPage: 3, lineHeight: 52, remainingHeight: 190 })), 2)
})

test('dado duas colunas em um spread, quando o começo cai no rodapé da última coluna ou da primeira, então só a última coluna avança', () => {
    // Advancing from the first column would skip the whole second column of the spread.
    assert.equal(chooseReflowPage(caseOf({ startPage: 2, midPage: 3, columnCount: 2, columnInSpread: 1 })), 3)
    assert.equal(chooseReflowPage(caseOf({ startPage: 2, midPage: 3, columnCount: 2, columnInSpread: 0 })), 2)
})

test('dado um trecho cujo meio ficou na página seguinte ou na mesma página, quando decido a página no rodapé, então só avança se o meio passou', () => {
    assert.equal(chooseReflowPage(caseOf({ startPage: 3, midPage: 4, remainingHeight: 60 })), 4)
    assert.equal(chooseReflowPage(caseOf({ startPage: 3, midPage: 3, remainingHeight: 60 })), 3)
})

test('dado texto horizontal ou vertical no rodapé, quando decido a página, então só o texto horizontal aplica a guarda', () => {
    // Vertical writing in a landscape spread pages horizontally too, so verticalText
    // (not the scroll-axis flag) disables the horizontal footer check.
    assert.equal(chooseReflowPage(caseOf({ startPage: 3, midPage: 4, remainingHeight: 60, verticalText: false })), 4)
    assert.equal(chooseReflowPage(caseOf({ startPage: 3, midPage: 4, remainingHeight: 60, verticalText: true })), 3)
})

test('dado uma âncora de trecho após a guarda avançar uma página, quando verifico se ela continua visível, então aceita interseção e recusa páginas separadas', () => {
    const doc = {}
    const otherDoc = {}
    const anchor = fakeRange(doc, 0, 100)

    // After advancing to page N+1, the anchor's start fell on page N while its body
    // still overlaps the visible page: the anchor must stay frozen across reflows.
    assert.equal(isAnchorVisible(fakeRange(doc, 20, 120), anchor), true)

    // Touching only at the boundary (page turned away) is not an overlap.
    assert.equal(isAnchorVisible(fakeRange(doc, 100, 200), anchor), false)
    assert.equal(isAnchorVisible(fakeRange(doc, 0, 20), fakeRange(doc, 20, 120)), false)

    // Collapsed anchors keep point containment.
    assert.equal(isAnchorVisible(fakeRange(doc, 20, 120), fakeRange(doc, 10, 10)), false)
    assert.equal(isAnchorVisible(fakeRange(doc, 20, 120), fakeRange(doc, 50, 50)), true)

    // Detached or cross-document anchors are never visible.
    assert.equal(isAnchorVisible(fakeRange(doc, 20, 120), fakeRange(doc, 0, 100, { connected: false })), false)
    assert.equal(isAnchorVisible(fakeRange(doc, 20, 120), fakeRange(otherDoc, 0, 100)), false)
})
