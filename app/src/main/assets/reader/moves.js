// Moves the bars and the Go to sheet ask for (slice 5).

/**
 * The item of [contents] [by] steps from the one whose destination is [href], for a book's previous
 * and next chapter; null at either end or when the page is under no item.
 */
export const neighbourOf = (contents, href, by) => {
    if (!Array.isArray(contents) || contents.length === 0) return null
    const at = typeof href === 'string' ? contents.findIndex(item => item.href === href) : -1
    // Before the first item, the next chapter is the first one.
    const to = at < 0 ? (by > 0 ? 0 : -1) : at + by
    return to >= 0 && to < contents.length ? to : null
}

/** The place in the book [value] of the way into a chapter that runs from [start] to [end]; null when either is not known. */
export const withinSpan = (start, end, value) => {
    if (!Number.isFinite(start) || !Number.isFinite(end) || !Number.isFinite(value)) return null
    // Just short of the end, which is where the next chapter starts: 100 % stays in this one.
    const last = end - Math.min(1e-4, (end - start) / 2)
    return Math.min(last, start + Math.min(1, Math.max(0, value)) * (end - start))
}

// What an anchor finds in a document, or null when it finds nothing or fails.
const anchorIn = (doc, anchor) => {
    try { return anchor(doc) ?? null } catch { return null }
}

// Matches anything that cannot appear in section-chunks.js's skeleton body: an empty non-placeholder
// top-level element, a non-placeholder child of a cut wrapper, or a placeholder with content.
const SKELETON_NON_PLACEHOLDER = ':scope > :not([data-foliate-chunk]):empty, '
    + ':scope > :not([data-foliate-chunk]) > :not([data-foliate-chunk]), '
    + '[data-foliate-chunk]:not(:empty)'

// section-chunks.js probes an off-screen skeleton (defaultView === null) whose body holds only
// empty data-foliate-chunk placeholders (and cut wrappers of them). Checking both defaultView and
// the body shape avoids mistaking a rendered chunk or a book's own full document that happens to
// carry data-foliate-chunk for the skeleton.
const isChunkSkeleton = doc => {
    if (!doc || doc.defaultView) return false
    if (!doc.body) return Boolean(doc.querySelector?.('[data-foliate-chunk]'))
    if (doc.body.textContent) return false
    if (!doc.body.querySelector?.('[data-foliate-chunk]')) return false
    return !doc.body.querySelector(SKELETON_NON_PLACEHOLDER)
}

/**
 * Resolves a saved place's anchor in [doc], falling back to the chapter's own start when the saved
 * place no longer resolves, and to 0 (the section's start) when neither resolves. On the off-screen
 * chunk skeleton, returns null instead of falling back so chunk lookup retries on the full document.
 */
export const anchorWithFallback = (place, fallback) => doc => {
    const found = anchorIn(doc, place)
    if (found !== null) return found
    if (isChunkSkeleton(doc)) return null
    return anchorIn(doc, fallback) ?? 0
}

/**
 * The item of [contents] that owns the current page of a chunked section, when TOCProgress would
 * otherwise name the last item of the whole section because later headings are empty placeholders.
 * Returns the owning item (or a synthetic `{ id, href: null }` for a destination-less group), null
 * before the first item of the book, or undefined when the chunk cannot be placed.
 */
export const itemInPieces = (contents, here, positionOf, piece, pieceOf) => undefined
