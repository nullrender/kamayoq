// Pure pagination-anchor decisions for reflow in paginated mode, kept free of
// DOM globals so Node tests can check every threshold directly.

// Standard DOM Range.compareBoundaryPoints constants, declared locally so this
// module stays free of DOM globals in Node tests.
const START_TO_END = 1
const END_TO_START = 3

// Whether a passage's start fell into the footer guard: at most four whole
// lines left to the bottom of the usable column (slack below the last line
// smaller than one line does not count as a fifth line), capped at one quarter
// of the column height, in the last column of a horizontal spread.
export const isInFooterGuard = ({
    remainingHeight,
    availableHeight,
    lineHeight,
    columnCount = 1,
    columnInSpread = 0,
    verticalText = false,
}) => {
    if (verticalText) return false
    if (!(availableHeight > 0) || !(lineHeight > 0)) return false
    if (columnInSpread < columnCount - 1) return false
    return remainingHeight < 5 * lineHeight
        && remainingHeight <= availableHeight * 0.25
}

// Chooses which spread page to show when reflowing a paginated Range anchor.
// Keeps the page where the old passage starts so unread text is not skipped,
// advancing one page only when that start fell into the footer guard and the
// passage midpoint moved to a later page.
export const chooseReflowPage = ({
    startPage,
    midPage,
    remainingHeight,
    availableHeight,
    lineHeight,
    columnCount = 1,
    columnInSpread = 0,
    verticalText = false,
}) => isInFooterGuard({
    remainingHeight,
    availableHeight,
    lineHeight,
    columnCount,
    columnInSpread,
    verticalText,
}) && midPage > startPage
    ? startPage + 1
    : startPage

// Whether the kept Range anchor still overlaps what is on screen, so a
// debounced container scroll caused by re-anchoring itself does not overwrite
// the anchor and drift across repeated reflows. Collapsed anchors keep point
// containment; non-collapsed ranges test non-empty intersection because the
// footer guard can legitimately leave the anchor's start on the previous page
// while its body stays on screen.
export const isAnchorVisible = (visible, anchor) => {
    if (!anchor?.startContainer || !visible?.startContainer) return false
    const doc = visible.startContainer.ownerDocument
    const startNode = anchor.startContainer
    // comparePoint and compareBoundaryPoints throw for a node rooted outside
    // the visible range's document (another section or a torn-down document).
    if (!startNode.isConnected || startNode.ownerDocument !== doc) return false
    if (!anchor.collapsed) {
        const endNode = anchor.endContainer
        if (!endNode?.isConnected || endNode.ownerDocument !== doc) return false
    }
    try {
        if (anchor.collapsed)
            return visible.comparePoint(startNode, anchor.startOffset) === 0
        // Strictly non-empty intersection: visible.end > anchor.start and visible.start < anchor.end.
        return visible.compareBoundaryPoints(START_TO_END, anchor) > 0
            && visible.compareBoundaryPoints(END_TO_START, anchor) < 0
    } catch {
        // The anchored node has been shortened or detached since (IndexSizeError / WrongDocumentError).
        return false
    }
}
