// Pure pagination-anchor decisions for reflow in paginated mode, kept free of
// DOM globals so Node tests can check every threshold directly.

// Chooses which spread page to show when reflowing a paginated Range anchor.
// The intended rule keeps the page where the old passage starts, advancing one
// page only when that start fell into the last four lines of the column (capped
// at one quarter of the column height), in the last column of a spread, in
// horizontal writing, and the passage midpoint moved to a later page.
// Currently a no-op that always returns startPage so the failing tests pin the
// behavior before the rule is enabled.
export const chooseReflowPage = ({
    startPage,
    midPage,
    remainingHeight,
    availableHeight,
    lineHeight,
    columnCount = 1,
    columnInSpread = 0,
    verticalText = false,
}) => startPage

// Whether the kept Range anchor still overlaps what is on screen, so a
// debounced container scroll caused by re-anchoring itself does not overwrite
// the anchor and drift across repeated reflows. Currently checks only whether
// the anchor's start point falls inside the visible range.
export const isAnchorVisible = (visible, anchor) => {
    if (!anchor?.startContainer || !visible?.startContainer) return false
    const node = anchor.startContainer
    // comparePoint throws for a node rooted outside the range's document,
    // i.e. an anchor in another section or in a torn-down document.
    if (!node.isConnected || node.ownerDocument !== visible.startContainer.ownerDocument)
        return false
    try {
        return visible.comparePoint(node, anchor.startOffset) === 0
    } catch {
        // The anchored text node has been shortened since (IndexSizeError).
        return false
    }
}
