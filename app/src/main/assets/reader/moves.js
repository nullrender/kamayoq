// Moves the bars and the Go to sheet ask for (slice 5).

// Steps from index [at] in direction [step], skipping entries that share [sameHref] (so chapter
// buttons do not stall on consecutive duplicate TOC destinations, e.g. a part and its first
// chapter pointing to the same file) and entries rejected by [skip] (e.g. unreadable sections).
const stepPast = (contents, at, step, sameHref, skip) => {
    let to = at + step
    while (to >= 0 && to < contents.length && (contents[to].href === sameHref || skip(contents[to]))) to += step
    return to >= 0 && to < contents.length ? to : null
}

/**
 * The item of [contents] [by] steps from [current] (a TOC item, a contents entry, a destination
 * href, or null/undefined before the first item), for a book's previous and next chapter. Skips
 * consecutive items with the same destination and any entry for which [skip] returns true, places
 * destination-less group headings by TOC order, and returns null at either end or when [current]
 * cannot be placed.
 */
export const neighbourOf = (contents, current, by, skip = null) => {
    if (!Array.isArray(contents) || contents.length === 0) return null
    const step = by > 0 ? 1 : by < 0 ? -1 : 0
    if (step === 0) return null
    const isSkipped = typeof skip === 'function' ? skip : () => false
    // Before the first item, the next chapter is the first readable one.
    if (current == null) {
        if (step < 0) return null
        for (let i = 0; i < contents.length; i++) {
            if (!isSkipped(contents[i])) return i
        }
        return null
    }
    if (typeof current === 'string') {
        if (!current) return null
        const at = contents.findIndex(item => item.href === current)
        return at < 0 ? null : stepPast(contents, at, step, current, isSkipped)
    }
    if (typeof current !== 'object') return null

    const tocId = Number.isInteger(current.tocId) ? current.tocId
        : Number.isInteger(current.id) ? current.id : null
    const href = typeof current.href === 'string' && current.href.length > 0 ? current.href : null

    let at = contents.indexOf(current)
    if (at < 0 && tocId !== null) at = contents.findIndex(item => item.tocId === tocId)
    // Fall back to href matching only when TOC order cannot distinguish entries (either current has
    // no TOC id, or contents carries none); otherwise a truncated or group entry keeps its place.
    if (at < 0 && href !== null && (tocId === null || !contents.some(item => Number.isInteger(item.tocId)))) {
        at = contents.findIndex(item => item.href === href)
    }
    if (at >= 0) return stepPast(contents, at, step, contents[at].href, isSkipped)
    if (tocId === null) return null

    // A destination-less group heading is absent from contents, so step by its preorder TOC id
    // instead of falling back to item 0.
    if (step > 0) {
        for (let i = 0; i < contents.length; i++) {
            const item = contents[i]
            if (Number.isInteger(item.tocId) && item.tocId > tocId && (href === null || item.href !== href) && !isSkipped(item)) return i
        }
        return null
    }
    for (let i = contents.length - 1; i >= 0; i--) {
        const item = contents[i]
        if (Number.isInteger(item.tocId) && item.tocId < tocId && (href === null || item.href !== href) && !isSkipped(item)) return i
    }
    return null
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

// The TOC owner before the first entry of a section: the preceding navigable entry, a synthetic
// destination-less group when TOC ids have a gap right before it (matching TOCProgress's prev),
// or null before the first item of the book.
const beforeSection = (contents, first) => {
    const firstIndex = first?.index
    if (!Number.isInteger(firstIndex) || firstIndex < 0) return undefined
    const firstItem = contents[firstIndex]
    const firstTocId = Number.isInteger(firstItem?.tocId) ? firstItem.tocId : null
    if (firstIndex === 0) {
        return firstTocId !== null && firstTocId > 0 ? { id: firstTocId - 1, href: null } : null
    }
    const prev = contents[firstIndex - 1]
    if (!prev) return null
    if (firstTocId !== null && Number.isInteger(prev.tocId) && firstTocId > prev.tocId + 1) {
        return { id: firstTocId - 1, href: null }
    }
    return prev
}

/**
 * The item of [contents] that owns the current page of a chunked section, when TOCProgress would
 * otherwise name the last item of the whole section because later headings are empty placeholders.
 * Returns the owning item (or a synthetic `{ id, href: null }` for a destination-less group), null
 * before the first item of the book, or undefined when the chunk cannot be placed.
 */
export const itemInPieces = (contents, here, positionOf, piece, pieceOf) => {
    if (!Array.isArray(contents) || !Array.isArray(here) || here.length === 0) return undefined
    const atPosition = typeof positionOf === 'function' ? positionOf : () => null
    let shown = null
    let sawAnchored = false
    for (const entry of here) {
        if (!entry?.fragment) {
            // An unanchored entry starts at the top of the section: on piece 0 no earlier piece can
            // supersede it, so it owns pages before the first heading without parsing other chunks.
            if (piece === 0 && !sawAnchored) shown = contents[entry.index] ?? null
            continue
        }
        const pos = atPosition(entry.fragment)
        if (!Number.isFinite(pos)) continue
        if (pos > 0) break
        sawAnchored = true
        shown = contents[entry.index] ?? null
    }
    if (shown !== null) return shown
    if (!Number.isInteger(piece) || piece < 0) return undefined
    if (piece === 0) return beforeSection(contents, here[0])
    if (typeof pieceOf !== 'function') return undefined
    let started = null
    let startedAt = -Infinity
    for (const entry of here) {
        if (!entry) continue
        // An unanchored entry begins before every piece; a heading absent from all pieces is skipped.
        const at = entry.fragment ? pieceOf(entry.href) : -1
        if (Number.isInteger(at) && at < piece && at >= startedAt) {
            startedAt = at
            started = contents[entry.index] ?? null
        }
    }
    return started ?? beforeSection(contents, here[0])
}

/**
 * Locates the TOC item that owns the current page for chapter steps, even inside a chunked section
 * where TOCProgress misses headings in later pieces and falls back to the last item of the section.
 * Returns an async function `(location) => item | null | undefined` with an `observe(section, doc)`
 * hook that records headings seen in rendered chunk documents.
 */
export const tocLocator = ({
    contents,
    sectionOf,
    isChunked,
    piecesOf,
    unitIndexOf,
    fragmentOf,
    findHeadingPieces,
    mountedDocs = null,
}) => {
    const bySection = new Map()
    const entriesIn = section => {
        if (!bySection.has(section)) {
            const here = []
            for (const item of contents) {
                if (sectionOf(item.href) !== section) continue
                const hash = item.href.indexOf('#')
                const fragment = hash >= 0 ? (item.href.slice(hash + 1) || null) : null
                here.push({ index: item.index, href: item.href, fragment })
            }
            bySection.set(section, here)
        }
        return bySection.get(section)
    }
    const headingPieces = new Map()
    const headingPieceOf = (section, here) => {
        if (!headingPieces.has(section)) headingPieces.set(section, (async () => {
            const wanted = here
                .filter(entry => entry.fragment)
                .map(({ href, fragment }) => ({ key: href, fragment }))
            return findHeadingPieces(section, wanted)
        })().catch(() => null))
        return headingPieces.get(section)
    }
    const observedPieces = new Map()
    const observedDocs = new WeakSet()
    const observe = (section, doc) => {
        if (!doc || typeof doc !== 'object' || observedDocs.has(doc)) return
        if (!Number.isInteger(section) || !isChunked(section)) return
        const { first, count } = piecesOf(section) ?? {}
        if (!Number.isInteger(first) || !Number.isInteger(count) || count <= 1) return
        const unit = unitIndexOf(doc)
        if (!Number.isInteger(unit) || unit < first || unit >= first + count) return
        observedDocs.add(doc)
        const here = entriesIn(section)
        if (here.length === 0) return
        const piece = unit - first
        let found = observedPieces.get(section)
        for (const entry of here) {
            if (!entry.fragment) continue
            // Keep the earliest piece that holds a heading, matching findHeadingPieces's forward scan.
            const prev = found?.get(entry.href)
            if (prev !== undefined && prev <= piece) continue
            if (fragmentOf(doc, entry.fragment)) {
                if (!found) {
                    found = new Map()
                    observedPieces.set(section, found)
                }
                found.set(entry.href, piece)
            }
        }
    }
    // Without a full piece map (sections above the measurement limit), only headings already seen
    // in earlier chunks are known; never assume an unobserved earlier chunk had none.
    const observedBefore = (section, here, piece) => {
        const observed = observedPieces.get(section)
        if (!observed) return undefined
        let started = null
        let startedAt = -Infinity
        for (const entry of here) {
            if (!entry?.fragment) continue
            const at = observed.get(entry.href)
            if (Number.isInteger(at) && at < piece && at >= startedAt) {
                startedAt = at
                started = contents[entry.index] ?? null
            }
        }
        return started !== null ? started : undefined
    }
    const locate = async location => {
        if (!location) return undefined
        const fallback = location.tocItem ?? null
        const section = location.section?.current
        const { first, count } = piecesOf(section) ?? {}
        if (!isChunked(section) || !Number.isInteger(first) || !Number.isInteger(count) || count <= 1) return fallback
        const here = entriesIn(section)
        if (here.length === 0) return fallback
        const range = location.range
        const doc = range?.startContainer?.getRootNode?.()
        // Missing range or detached document: fall back to TOCProgress instead of muting chapter steps.
        if (!range || !doc) return fallback
        const unit = unitIndexOf(doc)
        if (!Number.isInteger(unit) || unit < first || unit >= first + count) return fallback
        const piece = unit - first
        let hasHeadingAfter = false
        const positionOf = fragment => {
            const element = fragmentOf(doc, fragment)
            if (!element) return null
            const pos = range.comparePoint(element, 0)
            if (pos > 0) hasHeadingAfter = true
            return pos
        }
        const quick = itemInPieces(contents, here, positionOf, piece, null)
        if (quick !== undefined) return quick
        const pieces = await headingPieceOf(section, here)
        if (pieces) {
            const placed = itemInPieces(contents, here, positionOf, piece, href => pieces.get(href))
            return placed !== undefined ? placed : fallback
        }
        // A heading further down in the current piece means TOCProgress already resolved the
        // preceding chapter instead of falling through to the section's last item.
        if (hasHeadingAfter) return fallback
        if (typeof mountedDocs === 'function') {
            const docs = mountedDocs()
            if (Array.isArray(docs)) {
                for (const mounted of docs) observe(section, mounted)
            }
        }
        const known = observedBefore(section, here, piece)
        return known !== undefined ? known : fallback
    }
    locate.observe = observe
    return locate
}

// Matches paginator.js's scrolled atEnd tolerance (2 px) and paginated page-rounding tolerance
// (0.01 of the viewport, plus 2 px for fractional-DPR scroll clamping).
const SCROLL_END_TOLERANCE_PX = 2
const PAGE_END_TOLERANCE_RATIO = 0.01

/**
 * Whether the reader is at the last page of the book: the paginator reports [atEnd], the primary
 * unit is rendered and ends within the viewport, and every linear unit after [primaryUnitIndex] is
 * also loaded, rendered, and completely within the viewport (visible in the current spread or
 * above the bottom of Scroll). Unloaded, still-loading, or overflowing later units — such as later
 * chunks of a split section — hold the end back.
 */
export const isAtLastPage = ({
    atEnd,
    scrolled = false,
    size,
    primaryUnitIndex,
    sections,
    unitSpan,
} = {}) => {
    if (!atEnd || !Array.isArray(sections) || !Number.isInteger(primaryUnitIndex)
        || primaryUnitIndex < 0 || primaryUnitIndex >= sections.length) return false
    if (!Number.isFinite(size) || !(size > 0) || typeof unitSpan !== 'function') return false
    const limit = size + (scrolled ? SCROLL_END_TOLERANCE_PX : SCROLL_END_TOLERANCE_PX + size * PAGE_END_TOLERANCE_RATIO)
    const fits = index => {
        const span = unitSpan(index)
        return Boolean(span)
            && Number.isFinite(span.start)
            && Number.isFinite(span.end)
            && span.end >= span.start
            && span.end <= limit
    }
    if (!fits(primaryUnitIndex)) return false
    for (let i = primaryUnitIndex + 1; i < sections.length; i++) {
        if (sections[i]?.linear === 'no') continue
        if (!fits(i)) return false
    }
    return true
}
