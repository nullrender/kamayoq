// The page's look from the settings panel (slice 5). Defaults go under the book's own styles, in
// :where and without !important; a property the person chose wins over the book's CSS, and only that
// one (PERSONALITY, principle 7). Every value is checked here again, because it becomes CSS text.

// Each font with the kind the system falls back to for a character it lacks: a sans-serif for the
// sans-serif Atkinson, a serif for the others.
const FAMILIES = {
    literata: "'Literata', serif",
    garamond: "'EB Garamond', serif",
    plex: "'IBM Plex Serif', serif",
    atkinson: "'Atkinson Hyperlegible', sans-serif",
}

// The files in the APK (slice 1). Literata and EB Garamond are variable in weight.
const FACES = [
    ['Literata', 'Literata.ttf', 'normal', '200 900'],
    ['Literata', 'Literata-Italic.ttf', 'italic', '200 900'],
    ['EB Garamond', 'EBGaramond.ttf', 'normal', '400 800'],
    ['EB Garamond', 'EBGaramond-Italic.ttf', 'italic', '400 800'],
    ['IBM Plex Serif', 'IBMPlexSerif-Regular.ttf', 'normal', '400'],
    ['IBM Plex Serif', 'IBMPlexSerif-Bold.ttf', 'normal', '700'],
    ['IBM Plex Serif', 'IBMPlexSerif-Italic.ttf', 'italic', '400'],
    ['IBM Plex Serif', 'IBMPlexSerif-BoldItalic.ttf', 'italic', '700'],
    ['Atkinson Hyperlegible', 'AtkinsonHyperlegible-Regular.ttf', 'normal', '400'],
    ['Atkinson Hyperlegible', 'AtkinsonHyperlegible-Bold.ttf', 'normal', '700'],
    ['Atkinson Hyperlegible', 'AtkinsonHyperlegible-Italic.ttf', 'italic', '400'],
    ['Atkinson Hyperlegible', 'AtkinsonHyperlegible-BoldItalic.ttf', 'italic', '700'],
]

// The panel's limits (core TextNumber); line height and paragraph spacing in tenths.
const LIMITS = { size: [14, 26], lineHeight: [12, 20], paragraphSpacing: [0, 16], margin: [12, 44] }
const CHOSEN = new Set(['font', 'size', 'lineHeight', 'paragraphSpacing', 'margin', 'indent', 'justify', 'theme', 'footer'])
const COLOR = /^#[0-9A-Fa-f]{6}$/

/** The look as it was before slice 5, for a page opened with none. */
export const DEFAULT_LOOK = Object.freeze({
    font: 'literata', size: 18, lineHeight: 15, paragraphSpacing: 0, margin: 24, indent: true, justify: false,
    background: null, text: null, chosen: [],
})

/** The look with every value checked, or null when any of them is not one the app sends. */
export const checkedLook = look => {
    if (!look || typeof look !== 'object') return null
    if (typeof look.font !== 'string' || !Object.hasOwn(FAMILIES, look.font)) return null
    for (const [name, [min, max]] of Object.entries(LIMITS))
        if (!Number.isInteger(look[name]) || look[name] < min || look[name] > max) return null
    if (typeof look.indent !== 'boolean' || typeof look.justify !== 'boolean') return null
    for (const name of ['background', 'text'])
        if (look[name] !== null && !(typeof look[name] === 'string' && COLOR.test(look[name]))) return null
    if (!Array.isArray(look.chosen) || !look.chosen.every(name => CHOSEN.has(name))) return null
    return {
        font: look.font, size: look.size, lineHeight: look.lineHeight, paragraphSpacing: look.paragraphSpacing,
        margin: look.margin, indent: look.indent, justify: look.justify,
        background: look.background, text: look.text, chosen: [...look.chosen],
    }
}

const tenths = value => (value / 10).toString()

const TAGS = ['p', 'li', 'dd', 'blockquote']
const anyText = tags => tags.map(tag => `body ${tag}`).join(', ')
// While the reader measures how the book aligns a paragraph, the person's alignment and indent are
// off; a paragraph the book centers or sets to the right (a scene break, a signature) keeps its own.
const plainText = tags => tags.map(tag => `html:not([data-kamayoq-measuring]) body ${tag}:not([data-kamayoq-align])`).join(', ')

/**
 * The two style sheets the paginator takes: [before the book's styles, after them]. [origin] is where
 * the reader's own files are, for the fonts.
 */
export const stylesOf = (look, origin) => {
    const family = name => FAMILIES[name]
    const faces = FACES.map(([name, file, style, weight]) =>
        `@font-face { font-family: '${name}'; src: url('${origin}/reader/fonts/${file}') format('truetype'); font-style: ${style}; font-weight: ${weight}; font-display: block; }`)
    const before = [
        ...faces,
        `:where(html) { font-size: ${look.size}px; }`,
        `:where(body) { font-family: ${family(look.font)}; line-height: ${tenths(look.lineHeight)}; text-align: left; hyphens: none;${look.text ? ` color: ${look.text};` : ''} }`,
        `:where(p) { text-indent: ${look.indent ? '1.5em' : '0'}; }`,
    ]
    const chosen = new Set(look.chosen)
    const after = []
    if (chosen.has('font'))
        // Code keeps the book's font, and so does everything inside it (a highlighted span in a <pre>).
        after.push(`body, body *:not(code, pre, kbd, samp, tt, var):not(code *, pre *, kbd *, samp *, tt *, var *) { font-family: ${family(look.font)} !important; }`)
    if (chosen.has('size'))
        after.push(`html { font-size: ${look.size}px !important; }`, `${anyText(TAGS)} { font-size: 1rem !important; }`)
    if (chosen.has('lineHeight'))
        after.push(`body, ${anyText(TAGS)} { line-height: ${tenths(look.lineHeight)} !important; }`)
    if (chosen.has('paragraphSpacing'))
        after.push(`body p { margin-top: 0 !important; margin-bottom: ${tenths(look.paragraphSpacing)}em !important; }`)
    if (chosen.has('indent'))
        after.push(`${plainText(['p'])} { text-indent: ${look.indent ? '1.5em' : '0'} !important; }`)
    if (chosen.has('justify'))
        after.push(`${plainText(TAGS)} { text-align: ${look.justify ? 'justify' : 'left'} !important; hyphens: ${look.justify ? 'auto' : 'manual'} !important; }`)
    // The page's theme is always the person's: the book's background would hide it.
    if (look.background) after.push(`html, body { background-color: ${look.background} !important; }`)
    return [before.join('\n'), after.join('\n')]
}

/**
 * The paginator's attributes for the page's sides, so the panel's margin is the space a person sees
 * between the text and each side. foliate-js puts half of each side margin and half of its column gap
 * beside the text (in two columns, a quarter of each in the grid's outer track and a quarter in the
 * page's padding): with no gap and the margin doubled, each side gets the panel's number. Pages still
 * tile, since the space between two pages is the two sides added up.
 */
export const sidesOf = look => {
    const side = `${look.margin * 2}px`
    return { gap: '0%', 'margin-left': side, 'margin-right': side }
}

/**
 * Marks the paragraphs that [doc]'s own styles center or set to the right, read with the person's
 * choices off, so alignment and indent leave them as the edition has them.
 */
export const markAligned = doc => {
    const root = doc.documentElement
    root.setAttribute('data-kamayoq-measuring', '')
    try {
        for (const element of doc.querySelectorAll('p, li, dd, blockquote')) {
            const align = doc.defaultView.getComputedStyle(element).textAlign
            if (align === 'center' || align === 'right' || align === 'end' || align === '-webkit-center')
                element.setAttribute('data-kamayoq-align', '')
        }
    } finally {
        root.removeAttribute('data-kamayoq-measuring')
    }
}

/** The color behind the book's frames, the theme's background; empty keeps the page's own. */
export const hostBackgroundOf = look => look.background ?? ''

const WCAG_NORMAL_TEXT = 4.5
const HEX = /^#([0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i
const RGB = /^rgba?\(\s*([^)]+?)\s*\)$/i
const SRGB = /^color\(\s*srgb\s+([^)]+?)\s*\)$/i
const NUMBER = /^[+-]?(?:\d+\.?\d*|\.\d+)$/

const clamp = (value, min, max) => Math.min(max, Math.max(min, value))

const parseNumber = token => {
    if (!NUMBER.test(token)) return null
    const value = Number(token)
    return Number.isFinite(value) ? value : null
}

const parseChannel = (token, scale = 255) => {
    if (token.endsWith('%')) {
        const value = parseNumber(token.slice(0, -1))
        return value === null ? null : clamp(value / 100, 0, 1) * scale
    }
    const value = parseNumber(token)
    return value === null ? null : clamp(value, 0, scale)
}

const parseAlpha = token => {
    if (token.endsWith('%')) {
        const value = parseNumber(token.slice(0, -1))
        return value === null ? null : clamp(value / 100, 0, 1)
    }
    const value = parseNumber(token)
    return value === null ? null : clamp(value, 0, 1)
}

const parseColor = text => {
    if (typeof text !== 'string') return null
    const value = text.trim()
    const hex = HEX.exec(value)
    if (hex) {
        const digits = hex[1]
        if (digits.length === 3 || digits.length === 4) {
            const at = i => parseInt(digits[i] + digits[i], 16)
            return { r: at(0), g: at(1), b: at(2), a: digits.length === 4 ? at(3) / 255 : 1 }
        }
        const at = i => parseInt(digits.slice(i, i + 2), 16)
        return { r: at(0), g: at(2), b: at(4), a: digits.length === 8 ? at(6) / 255 : 1 }
    }
    const rgb = RGB.exec(value)
    if (rgb) {
        const body = rgb[1]
        let channels, alpha = null
        if (body.includes(',')) {
            if (body.includes('/')) return null
            const parts = body.split(',').map(part => part.trim())
            if (parts.length !== 3 && parts.length !== 4) return null
            channels = parts.slice(0, 3)
            if (parts.length === 4) alpha = parts[3]
        } else {
            const slash = body.split('/')
            if (slash.length > 2) return null
            channels = slash[0].trim().split(/\s+/)
            if (channels.length !== 3) return null
            if (slash.length === 2) alpha = slash[1].trim()
        }
        const r = parseChannel(channels[0])
        const g = parseChannel(channels[1])
        const b = parseChannel(channels[2])
        const a = alpha === null ? 1 : parseAlpha(alpha)
        if (r === null || g === null || b === null || a === null) return null
        return { r, g, b, a }
    }
    const srgb = SRGB.exec(value)
    if (srgb) {
        const slash = srgb[1].split('/')
        if (slash.length > 2) return null
        const channels = slash[0].trim().split(/\s+/)
        if (channels.length !== 3) return null
        const r = parseChannel(channels[0], 1)
        const g = parseChannel(channels[1], 1)
        const b = parseChannel(channels[2], 1)
        const a = slash.length === 2 ? parseAlpha(slash[1].trim()) : 1
        if (r === null || g === null || b === null || a === null) return null
        return { r: r * 255, g: g * 255, b: b * 255, a }
    }
    return null
}

const linear = channel => {
    const s = clamp(channel / 255, 0, 1)
    return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4
}

const luminance = (r, g, b) => 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)

/**
 * [color] when its WCAG contrast against [background] is at least 4.5:1 (normal text), otherwise
 * [fallback]. Keeps [color] when the theme sets no background or a color cannot be parsed.
 */
export const readableColor = (color, background, fallback) => {
    if (typeof color !== 'string' || typeof background !== 'string' || typeof fallback !== 'string'
        || !background || !fallback) return color
    const fg = parseColor(color)
    const bg = parseColor(background)
    if (!fg || !bg || bg.a < 1) return color
    const r = fg.r * fg.a + bg.r * (1 - fg.a)
    const g = fg.g * fg.a + bg.g * (1 - fg.a)
    const b = fg.b * fg.a + bg.b * (1 - fg.a)
    const l1 = luminance(r, g, b)
    const l2 = luminance(bg.r, bg.g, bg.b)
    const ratio = (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05)
    return ratio >= WCAG_NORMAL_TEXT ? color : fallback
}

const CHUNK_ATTRIBUTE = 'data-foliate-chunk'
const CONTRAST_STYLE_ATTRIBUTE = 'data-kamayoq-contrast'
// Inherited keywords follow their ancestor's color, which this pass already keeps readable.
const INHERITED_COLOR = /^(?:inherit|currentcolor|unset|revert|revert-layer)$/i
// Custom properties and currentColor expressions can resolve differently per element, so they
// cannot be rewritten as a single static color on a stylesheet rule.
const DYNAMIC_COLOR = /\bvar\s*\(|\bcurrentcolor\b/i
// Chromium's default UA link color; checked when the book sets no link color of its own.
const UA_LINK_COLOR = 'rgb(0, 0, 238)'

// Per-document index of book-authored color declarations, kept until the document is unloaded.
// A null entry records that the section finished loading while no theme was active, so a later
// theme change can safely index it without touching half-loaded preloaded frames.
const docContrastStates = new WeakMap()

const isReaderStyle = node =>
    node?.localName?.toLowerCase() === 'style' && (
        node.hasAttribute(CONTRAST_STYLE_ATTRIBUTE)
        || node.textContent.includes('/reader/fonts/Literata.ttf')
    )

const isChunkPlaceholder = node => node?.nodeType === 1 && node.hasAttribute(CHUNK_ATTRIBUTE)

// Resolves named CSS colors and modern color functions via one temporary off-screen probe instead
// of calling getComputedStyle on every element of a chapter.
const createColorResolver = doc => {
    const cache = new Map()
    let probe = null
    const resolve = raw => {
        const key = raw.trim()
        if (!key || INHERITED_COLOR.test(key)) return null
        if (cache.has(key)) return cache.get(key)
        if (parseColor(key)) {
            cache.set(key, key)
            return key
        }
        const host = doc.body ?? doc.documentElement
        const win = doc.defaultView
        if (!host || !win) {
            cache.set(key, null)
            return null
        }
        if (!probe) {
            // Custom tag and inline !important keep book rules from overriding the probe color.
            probe = doc.createElement('kamayoq-color-probe')
            probe.setAttribute('cfi-inert', '')
            probe.style.cssText = 'display:none!important'
            host.append(probe)
        }
        probe.style.removeProperty('color')
        probe.style.setProperty('color', key, 'important')
        const computed = probe.style.getPropertyValue('color') ? win.getComputedStyle(probe).color : null
        const resolved = computed && parseColor(computed) ? computed : null
        cache.set(key, resolved)
        return resolved
    }
    const dispose = () => { probe?.remove(); probe = null }
    return { resolve, dispose }
}

const collectMatchingLive = (doc, selectors, out) => {
    if (!selectors.length) return
    const valid = []
    for (const selector of selectors) {
        try {
            doc.documentElement?.matches(selector)
            valid.push(selector)
        } catch { /* unsupported selector */ }
    }
    if (!valid.length) return
    const combined = valid.join(', ')
    if (!doc.querySelector(`[${CHUNK_ATTRIBUTE}]`)) {
        for (const el of doc.querySelectorAll(combined)) out.add(el)
        return
    }
    // Chunked sections hold empty hidden placeholders for every element outside this chunk; walk
    // only the live slice so large chapters do not match thousands of placeholders.
    const test = el => { if (el.matches(combined)) out.add(el) }
    if (doc.documentElement) test(doc.documentElement)
    const body = doc.body
    if (!body) return
    test(body)
    const filter = {
        acceptNode: node => isChunkPlaceholder(node) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT,
    }
    for (const child of body.querySelectorAll(`:scope > :not([${CHUNK_ATTRIBUTE}])`)) {
        test(child)
        const walker = doc.createTreeWalker(child, NodeFilter.SHOW_ELEMENT, filter)
        for (let node = walker.nextNode(); node; node = walker.nextNode()) test(node)
    }
}

// Indexes book-authored color declarations once per loaded document. Rewriting stylesheet rules
// directly keeps large chapters O(rules) instead of O(elements), touching DOM elements only for
// inline styles, legacy color attributes, or rules whose color uses var() or currentColor.
const indexDocument = doc => {
    const { resolve, dispose } = createColorResolver(doc)
    try {
        const rules = []
        const dynamicSelectors = []
        const seenSheets = new Set()

        const visitRules = cssRules => {
            if (!cssRules) return
            for (const rule of cssRules) {
                if (typeof rule.selectorText === 'string' && rule.style) {
                    const raw = rule.style.getPropertyValue('color')
                    if (raw && !INHERITED_COLOR.test(raw.trim())) {
                        const priority = rule.style.getPropertyPriority('color')
                        if (DYNAMIC_COLOR.test(raw)) {
                            dynamicSelectors.push(rule.selectorText)
                        } else {
                            const resolved = resolve(raw)
                            if (resolved) rules.push({
                                style: rule.style, value: raw, priority, resolved, overridden: false, applied: null,
                            })
                        }
                    }
                }
                if (rule.styleSheet && !seenSheets.has(rule.styleSheet)) {
                    seenSheets.add(rule.styleSheet)
                    try { visitRules(rule.styleSheet.cssRules) } catch { /* cross-origin sheet */ }
                }
                if (rule.cssRules) {
                    try { visitRules(rule.cssRules) } catch { /* nested rules unavailable */ }
                }
            }
        }

        for (const sheet of doc.styleSheets ?? []) {
            if (sheet.disabled || seenSheets.has(sheet) || isReaderStyle(sheet.ownerNode)) continue
            seenSheets.add(sheet)
            try { visitRules(sheet.cssRules) } catch { /* cross-origin sheet */ }
        }

        const inlines = []
        const inlineSet = new Set()
        const dynamicElements = []

        for (const el of doc.querySelectorAll('[style*="color" i]')) {
            if (isChunkPlaceholder(el) || !el.style) continue
            const raw = el.style.getPropertyValue('color')
            if (!raw || INHERITED_COLOR.test(raw.trim())) continue
            const priority = el.style.getPropertyPriority('color')
            inlineSet.add(el)
            if (DYNAMIC_COLOR.test(raw)) {
                dynamicElements.push({ el, hadInline: true, value: raw, priority, overridden: false, applied: null })
            } else {
                const resolved = resolve(raw)
                if (resolved) inlines.push({
                    el, style: el.style, hadInline: true, value: raw, priority, resolved, overridden: false, applied: null,
                })
            }
        }

        for (const el of doc.querySelectorAll('font[color]')) {
            if (isChunkPlaceholder(el) || inlineSet.has(el) || !el.style) continue
            const raw = el.getAttribute('color')
            if (!raw) continue
            const resolved = resolve(raw)
            if (resolved) {
                inlineSet.add(el)
                inlines.push({
                    el, style: el.style, hadInline: false, value: '', priority: '', resolved, overridden: false, applied: null,
                })
            }
        }

        const bodyText = doc.body?.getAttribute('text')
        if (bodyText && !inlineSet.has(doc.body)) {
            const resolved = resolve(bodyText)
            if (resolved) {
                inlineSet.add(doc.body)
                inlines.push({
                    el: doc.body, style: doc.body.style, hadInline: false, value: '', priority: '', resolved, overridden: false, applied: null,
                })
            }
        }

        if (dynamicSelectors.length) {
            const matched = new Set()
            collectMatchingLive(doc, dynamicSelectors, matched)
            for (const el of matched) {
                if (inlineSet.has(el) || !el.style) continue
                dynamicElements.push({ el, hadInline: false, value: '', priority: '', overridden: false, applied: null })
            }
        }

        const uaLinkColors = []
        const linkAttr = doc.body?.getAttribute('link')
        const resolvedLinkAttr = linkAttr ? resolve(linkAttr) : null
        uaLinkColors.push(resolvedLinkAttr ?? UA_LINK_COLOR)
        for (const attr of ['vlink', 'alink']) {
            const raw = doc.body?.getAttribute(attr)
            const resolved = raw ? resolve(raw) : null
            if (resolved) uaLinkColors.push(resolved)
        }

        return { rules, inlines, dynamicElements, uaLinkColors, linkStyle: null, background: null, text: null }
    } finally {
        dispose()
    }
}

const applyContrastState = (doc, state, background, text) => {
    if (state.background === background && state.text === text) return
    state.background = background
    state.text = text

    const decisions = new Map()
    const decide = resolved => {
        if (!decisions.has(resolved)) decisions.set(resolved, readableColor(resolved, background, text))
        return decisions.get(resolved)
    }

    const applyEntry = entry => {
        const next = decide(entry.resolved)
        if (next === entry.resolved) {
            if (!entry.overridden) return
            if (entry.hadInline === false) entry.style.removeProperty('color')
            else entry.style.setProperty('color', entry.value, entry.priority)
            entry.overridden = false
            entry.applied = null
            return
        }
        if (entry.overridden && entry.applied === next) return
        entry.style.setProperty('color', next, entry.priority)
        entry.overridden = true
        entry.applied = next
    }

    for (const entry of state.rules) applyEntry(entry)
    for (const entry of state.inlines) applyEntry(entry)

    // Unstyled links keep the UA blue on light themes, where it is readable; on dark themes a
    // zero-specificity rule overrides only the UA stylesheet so book link colors still win.
    const needsLinkFallback = Boolean(background && text) && state.uaLinkColors.some(color => decide(color) !== color)
    if (needsLinkFallback) {
        if (!state.linkStyle && doc.head) {
            const style = doc.createElement('style')
            style.setAttribute(CONTRAST_STYLE_ATTRIBUTE, '')
            doc.head.prepend(style)
            state.linkStyle = style
        }
        if (state.linkStyle) state.linkStyle.textContent = `:where(a:any-link) { color: ${text}; }`
    } else if (state.linkStyle) {
        state.linkStyle.textContent = ''
    }

    if (!state.dynamicElements.length) return
    // Restore, measure, and write in separate passes so dynamic elements never interleave style
    // reads and writes.
    for (const entry of state.dynamicElements) {
        if (!entry.overridden) continue
        if (entry.hadInline) entry.el.style.setProperty('color', entry.value, entry.priority)
        else entry.el.style.removeProperty('color')
        entry.overridden = false
        entry.applied = null
    }
    if (!background || !text) return
    const win = doc.defaultView
    if (!win) return
    const measured = state.dynamicElements.map(entry => [entry, win.getComputedStyle(entry.el).color])
    for (const [entry, computed] of measured) {
        const next = decide(computed)
        if (next !== computed) {
            entry.el.style.setProperty('color', next, entry.hadInline ? entry.priority : 'important')
            entry.overridden = true
            entry.applied = next
        }
    }
}

/**
 * Ensures book-authored text colors in [doc] reach at least 4.5:1 WCAG contrast against [look]'s
 * theme background, falling back to the theme text color otherwise. Call when a section finishes
 * loading; call [refreshReadableColors] when the theme changes on an already loaded section.
 */
export const applyReadableColors = (doc, look) => {
    if (!doc?.documentElement) return
    const background = look?.background ?? null
    const text = look?.text ?? null
    if (!background || !text) {
        if (!docContrastStates.has(doc)) docContrastStates.set(doc, null)
        else {
            const state = docContrastStates.get(doc)
            if (state) applyContrastState(doc, state, null, null)
        }
        return
    }
    let state = docContrastStates.get(doc)
    if (!state) {
        state = indexDocument(doc)
        docContrastStates.set(doc, state)
    }
    applyContrastState(doc, state, background, text)
}

/**
 * Re-applies readable colors to an already loaded section after a theme change, without
 * re-scanning its stylesheets or DOM. Skips sections still loading so they are indexed only once
 * their own stylesheets are ready.
 */
export const refreshReadableColors = (doc, look) => {
    if (!doc || !docContrastStates.has(doc)) return
    applyReadableColors(doc, look)
}

/**
 * The language whose hyphenation the page measures for the panel's warning: the book's own. None for
 * a book that declares none, which no browser hyphenates, nor for Chinese, Japanese and Korean, which
 * are not hyphenated and leave no wide spaces when justified.
 */
export const probeLanguage = lang => {
    if (typeof lang !== 'string' || lang === '') return null
    return ['zh', 'ja', 'ko'].includes(lang.toLowerCase().split('-')[0]) ? null : lang
}

/**
 * Whether this WebView hyphenates [lang], or null when it cannot tell: long words in a narrow box
 * break over more lines with hyphens on than off only where a dictionary exists. One Portuguese and
 * one English word, so a dictionary of either kind of language has something to break.
 */
export const hyphenatesIn = (doc, lang) => {
    const body = doc.body
    if (!body || !lang) return null
    const probe = doc.createElement('div')
    probe.lang = lang
    probe.style.cssText = 'position: absolute; visibility: hidden; left: 0; top: 0; width: 5em; font-size: 16px; line-height: 20px; overflow-wrap: normal; word-break: normal;'
    probe.textContent = 'inconstitucionalmente internationalization'
    body.append(probe)
    try {
        probe.style.hyphens = 'manual'
        const plain = probe.getBoundingClientRect().height
        probe.style.hyphens = 'auto'
        return probe.getBoundingClientRect().height > plain
    } finally {
        probe.remove()
    }
}
