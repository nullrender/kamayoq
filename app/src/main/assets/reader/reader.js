import './foliate-js/view.js'
import { EPUB } from './foliate-js/epub.js'
import { neutralizeRefresh } from './sections.js'
import { relocatedMessage, contentsOf, navigationQueue, chapterOf, chapterFraction, scrolledFraction, orderedSender } from './messages.js'
import { elementOf, markerOf } from './markers.js'
import { DEFAULT_LOOK, checkedLook, stylesOf, sidesOf, markAligned, hostBackgroundOf, hyphenatesIn, probeLanguage, applyReadableColors, refreshReadableColors } from './look.js'
import { tapFraction } from './taps.js'
import { anchorWithFallback, isAtLastPage, itemInPieces, neighbourOf, withinSpan } from './moves.js'

const send = message => kamayoqBridge.postMessage(JSON.stringify(message))
// What tells where the reader is leaves in order: a place may wait for its chapter to be measured.
const post = orderedSender(send)

const view = document.createElement('foliate-view')
document.body.append(view)
let contents = []
let failedSections = new Set()
const navigate = navigationQueue()
// A split file's chapters, for the bars' chapter moves and Go to inside a chapter.
let chapterKeys = []
let meter = null
let currentItem = async location => (location ? (location.tocItem ?? null) : undefined)
let currentLook = DEFAULT_LOOK

// The settings panel's look: in the book's index before it opens, by command while it is open.
const applyLook = look => {
    const themeChanged = currentLook.background !== look.background || currentLook.text !== look.text
    currentLook = look
    view.renderer.setStyles(stylesOf(look, location.origin))
    if (themeChanged) {
        for (const { doc } of view.renderer.getContents()) refreshReadableColors(doc, look)
    }
    for (const [name, value] of Object.entries(sidesOf(look))) view.renderer.setAttribute(name, value)
    document.body.style.background = hostBackgroundOf(look)
}

// One entry at a time, on demand: the Kotlin side reads the ZIP, so no ZIP library runs here.
const open = async token => {
    const address = name => `/book/${token}/e/${name.split('/').map(encodeURIComponent).join('/')}`
    const index = await (await fetch(`/book/${token}/index.json`)).json()
    const sizes = new Map(index.entries.map(entry => [entry.name, entry.size]))
    const load = async name => {
        if (!sizes.has(name)) return null
        const response = await fetch(address(name))
        if (!response.ok) throw new Error('Entry refused')
        return response
    }
    const book = await new EPUB({
        entries: index.entries.map(entry => ({ filename: entry.name })),
        loadText: async name => (await load(name))?.text() ?? null,
        loadBlob: async name => (await load(name))?.blob() ?? null,
        getSize: name => sizes.get(name) ?? 0,
    }).init()
    contents = contentsOf(book.toc)
    // The module for fixed layout was left out of the copy: say so instead of failing on its import.
    if (book.rendition?.layout === 'pre-paginated') return send({ type: 'failed', code: 'fixed-layout' })
    book.transformTarget.addEventListener('data', event => {
        const { type } = event.detail
        if (type === 'application/xhtml+xml' || type === 'text/html')
            event.detail.data = Promise.resolve(event.detail.data)
                .then(data => typeof data === 'string' ? neutralizeRefresh(data) : data)
    })
    // Cancelled always: left alone, the fork opens it with window.open, outside the book's sandbox.
    view.addEventListener('external-link', event => {
        event.preventDefault()
        send({ type: 'link', href: event.detail.href })
    })
    await view.open(book)
    contents = withTocIds(contents, book.toc)
    currentItem = tocLocator(contents)
    // Each section the book's own way first: alignment and indent leave its centered lines alone.
    view.renderer.addEventListener('load', ({ detail }) => {
        if (Number.isInteger(detail?.index)) failedSections.delete(detail.index)
        const doc = detail.doc
        markAligned(doc)
        applyReadableColors(doc, currentLook)
        // A plain touch goes to the app, which turns the page or shows the controls (core TapZones).
        // A touch that starts on a selection only takes it away, and the selection is gone by the click.
        let selectedAtDown = false
        doc.addEventListener('pointerdown', () => { selectedAtDown = !(doc.getSelection()?.isCollapsed ?? true) }, true)
        doc.addEventListener('click', event => {
            const x = tapFraction({
                clientX: event.clientX,
                frameLeft: doc.defaultView?.frameElement?.getBoundingClientRect().left ?? Number.NaN,
                width: innerWidth,
                onLink: Boolean(event.target?.closest?.('a[href]')),
                selecting: selectedAtDown || !(doc.getSelection()?.isCollapsed ?? true),
            })
            if (x !== null) send({ type: 'tap', x })
        })
    })
    // Applied before init, so a restored CFI does not move. The defaults go under the book's own
    // styles; only what the person chose goes over them (look.js).
    for (const side of ['top', 'bottom'])
        view.renderer.setAttribute(`margin-${side}`, '24px')
    applyLook(checkedLook(index.look) ?? DEFAULT_LOOK)
    const inChapter = index.chapters ? chapterMeter(index.chapters) : null
    meter = inChapter
    chapterKeys = Array.isArray(index.chapters?.keys) ? index.chapters.keys : []
    const sectionStarts = view.getSectionFractions()
    // The view handles the paginator's event first and keeps the result in lastLocation; the
    // paginator's event is the one that says why it moved. The marker is taken now, while the range
    // is the one on screen.
    view.renderer.addEventListener('relocate', ({ detail }) => {
        const raw = view.lastLocation
        const section = raw?.section?.current
        // In Scroll, foliate-js measures the viewport's leading edge; map it to the trailing edge
        // so both book progress and split-file chapter progress reach 1 at the bottom, as in Pages.
        const location = detail.scrolled && raw
            ? {
                ...raw,
                fraction: scrolledFraction({
                    fraction: raw.fraction,
                    sectionFraction: detail.fraction,
                    sectionStart: sectionStarts[section],
                    sectionEnd: sectionStarts[section + 1],
                    ...detail.scrolled,
                }),
            }
            : raw
        const message = relocatedMessage(location, detail.reason, markerOf(location?.range))
        post(async () => inChapter ? { ...message, ...await inChapter(location) } : message)
    })
    failedSections = new Set()
    let openingFailed = false
    // A requested section that cannot be read must reach the app instead of stalling silently;
    // preloaded adjacent sections fail quietly inside the paginator and do not dispatch this event.
    view.renderer.addEventListener('load-error', ({ detail }) => {
        openingFailed = true
        if (Number.isInteger(detail?.index)) failedSections.add(detail.index)
        post(() => ({ type: 'failed', code: 'section-failed' }))
    })
    // Before the restore: changing the flow of an open book lands on another place.
    view.renderer.setAttribute('flow', index.flow)
    const start = startOf(index)
    // A marker, or a place with the chapter's start behind it, is no target the view resolves: the
    // paginator takes the section and a function that finds the place in the document it renders (in
    // a chunk, also in the outline of chunks). Only those targets are objects: a CFI is a string, and
    // every string has a legacy `anchor` method.
    if (typeof start === 'object' && start !== null) {
        await view.renderer.goTo(start)
        view.history.pushState(start.index)
    } else await view.init({ lastLocation: start })
    if (openingFailed) return
    post(() => ({ type: 'restored' }))
    // Once per opening, for the panel's warning; nothing is sent when it cannot tell.
    const hyphenates = hyphenatesIn(document, probeLanguage(view.language?.canonical))
    if (typeof hyphenates === 'boolean') post(() => ({ type: 'hyphenation', available: hyphenates }))
}

// Milestone B7, for a file split by its table of contents: tells, for a place the fork reports, the
// chapter it is in and how far into that chapter the page goes. The chapters come from the app, as
// their destinations and the chapter each item of the contents leads to.
const chapterMeter = chapters => {
    const sectionStarts = view.getSectionFractions()
    const targets = chapters.keys.map((key, chapter) => ({ key, chapter, section: view.resolveNavigation(key)?.index }))
    const measured = new Map()
    // One parse of a section measures every chapter that starts inside it, and the document goes. A
    // section too large to parse again leaves its chapters unmeasured.
    const measure = section => {
        if (!measured.has(section)) measured.set(section, (async () => {
            const inside = new Map()
            if (!(sizeOf(section) <= MEASURED_SECTION)) return inside
            const doc = await view.book.sections[section].createDocument()
            for (const { key } of targets.filter(target => target.section === section && target.key.includes('#'))) {
                const element = view.book.getTOCFragment(doc, key.slice(key.indexOf('#') + 1))
                if (element) inside.set(key, textBefore(doc, element))
            }
            return inside
        })().catch(() => new Map()))
        return measured.get(section)
    }
    // The fraction of the book where a chapter starts: 1 past the last one, null when not known.
    const startOf = async chapter => {
        if (chapter >= targets.length) return 1
        const { key, section } = targets[chapter]
        const from = sectionStarts[section], to = sectionStarts[section + 1]
        if (!Number.isFinite(from) || !Number.isFinite(to)) return null
        if (!key.includes('#')) return from
        const inside = (await measure(section)).get(key)
        return inside === undefined ? null : from + inside * (to - from)
    }
    const headingPieces = new Map()
    const headingPieceOf = section => {
        if (!headingPieces.has(section)) headingPieces.set(section, (async () => {
            const wanted = targets
                .filter(target => target.section === section && target.key.includes('#'))
                .map(({ key }) => ({ key, fragment: key.slice(key.indexOf('#') + 1) }))
            return findHeadingPieces(section, wanted)
        })().catch(() => null))
        return headingPieces.get(section)
    }
    // A section the paginator shows in pieces: a piece holds only its own headings, and for a page
    // past the last of them the fork names the last item of the whole section (emulator, 18/11/2026).
    // There the chapter is the last one whose heading this piece shows on or before the page's end;
    // with none in the piece, the last one whose heading an earlier piece holds. Null when the pieces
    // were not read: the app then keeps the chapter it was in.
    const inPieces = async (location, section) => {
        const here = targets.filter(target => target.section === section)
        const range = location.range
        const doc = range?.startContainer?.getRootNode()
        let shown = null
        for (const { key, chapter } of here) {
            const element = doc && key.includes('#') ? view.book.getTOCFragment(doc, key.slice(key.indexOf('#') + 1)) : null
            if (!element) continue
            if (range.comparePoint(element, 0) > 0) break
            shown = chapter
        }
        if (shown !== null) return shown
        const pieces = await headingPieceOf(section)
        if (!pieces) return null
        // The piece of the page's own document: in Scroll the paginator's primary unit lags behind it.
        const unit = doc ? view.renderer.unitIndexOf(doc) : -1
        if (unit < 0) return null
        const piece = unit - piecesOf(section).first
        let started = null
        for (const { key, chapter } of here) {
            // A chapter at the section's own start begins before every piece; one whose heading no
            // piece holds cannot be placed, and is passed over.
            const at = key.includes('#') ? pieces.get(key) : -1
            if (at !== undefined && at < piece) started = chapter
        }
        // Before the first chapter that starts in this section: still in the one before it.
        return started ?? Math.max(here[0].chapter - 1, 0)
    }
    const meterOf = async location => {
        const section = location?.section?.current
        const pieces = sizeOf(section) > PIECES_ABOVE && targets.some(target => target.section === section)
        const chapter = pieces ? await inPieces(location, section) : chapterOf(chapters.ofItem, location?.tocItem)
        if (chapter === null) return {}
        const [start, end] = await Promise.all([startOf(chapter), startOf(chapter + 1)])
        return { chapter, chapterFraction: chapterFraction(location?.fraction, start, end) }
    }
    // Where a chapter starts and ends in the book, for Go to inside it.
    meterOf.span = chapter => Promise.all([startOf(chapter), startOf(chapter + 1)])
    return meterOf
}

// The paginator shows a section above this size in pieces (CHUNK_THRESHOLD in paginator.js).
const PIECES_ABOVE = 512 * 1024
// Above this a section is not parsed a second time to place its chapters: the fraction of a chapter
// inside it stays unknown, and so does the chapter of a page whose piece shows no heading.
const MEASURED_SECTION = 8 * 1024 * 1024

const sizeOf = section => view.book?.sections?.[section]?.size

// The section's units in the paginator's list, one per piece, in order.
const piecesOf = section => {
    const id = view.book?.sections?.[section]?.id
    const units = view.renderer?.sections
    if (id === undefined || !Array.isArray(units)) return { first: -1, count: 0 }
    const first = units.findIndex(unit => unit.id === id)
    let count = 0
    while (first >= 0 && units[first + count]?.id === id) count++
    return { first, count }
}

// The piece that holds each wanted heading, read in the pieces' own markup: the paginator cuts a
// section by the length of its markup, which a share of its text does not follow. A section above
// MEASURED_SECTION is not read again for this.
const findHeadingPieces = async (section, wanted) => {
    if (wanted.length === 0) return new Map()
    if (!(sizeOf(section) <= MEASURED_SECTION)) return null
    const { first, count } = piecesOf(section)
    if (first < 0 || count <= 0) return null
    const remaining = new Map()
    for (const { key, fragment } of wanted) {
        if (!remaining.has(key)) remaining.set(key, fragment)
    }
    const found = new Map()
    for (let piece = 0; piece < count && remaining.size > 0; piece++) {
        const html = await view.renderer.sections[first + piece].loadContent()
        if (!html) continue
        const doc = new DOMParser().parseFromString(html, 'text/html')
        for (const [key, fragment] of remaining) {
            if (view.book.getTOCFragment(doc, fragment)) {
                found.set(key, piece)
                remaining.delete(key)
            }
        }
    }
    return found
}

// TOCProgress assigns preorder ids onto book.toc during view.open(); copy them onto contents using
// the same traversal cap as contentsOf so neighbourOf can step from destination-less group headings
// and distinguish consecutive entries with the same destination.
const withTocIds = (list, toc) => {
    const ids = []
    let visited = 0
    const visit = (items, depth) => {
        if (!Array.isArray(items) || depth > 16) return
        for (const item of items) {
            if (++visited > 5000) return
            if (!item || typeof item !== 'object') continue
            if (typeof item.href === 'string' && item.href.length && item.href.length <= 2048) {
                ids.push(Number.isInteger(item.id) ? item.id : null)
            }
            visit(item.subitems, depth + 1)
        }
    }
    visit(toc, 0)
    return list.map((entry, i) => (ids[i] != null ? { ...entry, tocId: ids[i] } : entry))
}

// Finds the TOC item that owns the current page for chapter steps, even inside a chunked section
// where TOCProgress misses headings in later pieces and falls back to the last item of the section.
// Returns the owning item (or synthetic group), null before the first item of the book, or
// undefined when a chunked section cannot be placed.
const tocLocator = bookContents => {
    const bySection = new Map()
    const entriesIn = section => {
        if (!bySection.has(section)) {
            const here = []
            for (const item of bookContents) {
                if (view.resolveNavigation(item.href)?.index !== section) continue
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
    return async location => {
        if (!location) return undefined
        const section = location.section?.current
        const { first, count } = piecesOf(section)
        if (!(sizeOf(section) > PIECES_ABOVE) || count <= 1) return location.tocItem ?? null
        const here = entriesIn(section)
        if (here.length === 0) return location.tocItem ?? null
        const range = location.range
        const doc = range?.startContainer?.getRootNode()
        if (!range || !doc) return undefined
        const unit = view.renderer.unitIndexOf(doc)
        if (unit < first || unit >= first + count) return undefined
        const piece = unit - first
        const positionOf = fragment => {
            const element = view.book.getTOCFragment(doc, fragment)
            return element ? range.comparePoint(element, 0) : null
        }
        const quick = itemInPieces(bookContents, here, positionOf, piece, null)
        if (quick !== undefined) return quick
        const pieces = await headingPieceOf(section, here)
        if (!pieces) return undefined
        return itemInPieces(bookContents, here, positionOf, piece, href => pieces.get(href))
    }
}

// How much of a document's text comes before an element, from 0 to 1.
const textBefore = (doc, element) => {
    const walker = doc.createTreeWalker(doc.body ?? doc.documentElement, NodeFilter.SHOW_TEXT)
    let before = 0, total = 0
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const length = node.nodeValue.length
        if (element.compareDocumentPosition(node) & Node.DOCUMENT_POSITION_PRECEDING) before += length
        total += length
    }
    return total > 0 ? before / total : 0
}

// A CFI whose spine item is gone (another edition of the book) makes the fork open the book's start,
// or nothing at all: the saved section is the nearest place the person was. A CFI that finds its
// section but not its path inside it opens at the section's start (toRange gives null), which in a
// split file may be an earlier chapter: there the chapter's own start in that section comes first.
const startOf = index => {
    // Kavita counts the sections of a place from it: another count is another layout of the file, and
    // no section here is the same there (milestone C2).
    if (Number.isInteger(index.sections) && index.sections !== view.book.sections.length) return null
    const inBook = target => {
        const found = view.resolveNavigation(target)
        return found != null && found.index >= 0 && found.index < view.book.sections.length
    }
    // An unknown marker opens the section's start, never fails.
    if (typeof index.marker === 'string' && Number.isInteger(index.section) && inBook(index.section))
        return { index: index.section, anchor: doc => elementOf(doc, index.marker) ?? 0 }
    if (index.position && inBook(index.position)) {
        const place = view.resolveNavigation(index.position)
        const own = typeof index.start === 'string' && inBook(index.start) ? view.resolveNavigation(index.start) : null
        if (own?.index !== place.index || typeof place.anchor !== 'function' || typeof own.anchor !== 'function') return index.position
        return { index: place.index, anchor: anchorWithFallback(place.anchor, own.anchor) }
    }
    // A chapter of a split file with no place yet, or whose place is gone: its own start (milestone B7).
    if (typeof index.start === 'string' && inBook(index.start)) return index.start
    if (Number.isInteger(index.section) && inBook(index.section)) return index.section
    return null
}

// The paginator's atEnd, checked against its own units: on the emulator it said true at the end of
// the first of three chunks of a large section (run 44336477967), so any later linear unit that is
// unloaded, still loading, or extends past the viewport holds the end back. In multi-column spreads
// and in Scroll, however, primaryUnitIndex tracks the leading edge of the viewport, so short
// trailing units can already be completely visible while primaryUnitIndex stays earlier; those
// units count as finished. An empty chunk reads as linear 'no' once split and never holds the end.
const atLastPage = () => {
    const renderer = view.renderer
    if (!renderer) return false
    return isAtLastPage({
        atEnd: renderer.atEnd,
        scrolled: renderer.scrolled,
        size: renderer.size,
        primaryUnitIndex: renderer.primaryUnitIndex,
        sections: renderer.sections,
        unitSpan: index => renderer.unitSpan(index),
    })
}

// The page around the section's frames (below a short chapter in Scroll, the sides of a wide screen):
// a touch there is a tap too. A touch inside a frame stays in that frame's document.
document.addEventListener('click', event => {
    const x = tapFraction({ clientX: event.clientX, frameLeft: 0, width: innerWidth, onLink: false, selecting: false })
    if (x !== null) send({ type: 'tap', x })
})

globalThis.kamayoqReader = {
    // Past the last page there is no page to turn to: the app shows its end block (piece 23).
    next: () => navigate(() => atLastPage() ? post(() => ({ type: 'end' })) : view.next()),
    previous: () => navigate(() => view.prev()),
    contents: () => contents.map(({ index, title, depth }) => ({ index, title, depth })),
}

// Native messages have no source window. Book frames cannot issue commands through this channel.
addEventListener('message', event => {
    if (event.source !== null || typeof event.data !== 'string') return
    let command
    try { command = JSON.parse(event.data) } catch { return }
    if (command?.type === 'step' && (command.by === 1 || command.by === -1)) {
        // Resolve the current item inside the navigation queue so rapid taps wait for the previous
        // jump's relocate and chunked sections can load piece headings before stepping.
        navigate(async () => {
            const current = await currentItem(view.lastLocation)
            if (current === undefined) return
            const isFailed = failedSections.size === 0 ? null : item => {
                const resolved = view.resolveNavigation(item.href)
                return resolved != null && failedSections.has(resolved.index)
            }
            const to = neighbourOf(contents, current, command.by, isFailed)
            if (to !== null) await view.goTo(contents[to].href)
        })
        return
    }
    if (command?.type === 'place' && typeof command.cfi === 'string' && command.cfi.startsWith('epubcfi(') && command.cfi.length <= 2048) {
        navigate(() => view.goTo(command.cfi))
        return
    }
    if (command?.type === 'chapter' && Number.isInteger(command.index)) {
        const key = chapterKeys[command.index]
        if (typeof key === 'string') navigate(() => view.goTo(key))
        return
    }
    if (command?.type === 'fraction' && Number.isFinite(command.value) && command.value >= 0 && command.value <= 1) {
        const chapter = command.chapter
        navigate(async () => {
            const [start, end] = Number.isInteger(chapter) && meter ? await meter.span(chapter) : [0, 1]
            const at = withinSpan(start, end, command.value)
            if (at !== null) await view.goToFraction(at)
        })
        return
    }
    if (command?.type === 'look') {
        const look = checkedLook(command.look)
        if (look && view.renderer) applyLook(look)
        return
    }
    if (!command || command.type !== 'contents' || !Number.isInteger(command.index)) return
    const item = contents[command.index]
    if (item) navigate(() => view.goTo(item.href))
})

kamayoqBridge.onmessage = ({ data }) => open(data)

send({ type: 'ready' })
