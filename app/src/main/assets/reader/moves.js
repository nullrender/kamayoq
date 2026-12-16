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

/**
 * Resolves a saved place's anchor in [doc], falling back to the chapter's own start when the saved
 * place no longer resolves, and to 0 (the section's start) when neither resolves.
 */
export const anchorWithFallback = (place, fallback) => doc =>
    anchorIn(doc, place) ?? anchorIn(doc, fallback) ?? 0
