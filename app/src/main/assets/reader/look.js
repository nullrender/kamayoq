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
    if (value.toLowerCase() === 'transparent') return { r: 0, g: 0, b: 0, a: 0 }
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

const WHITE = { r: 255, g: 255, b: 255, a: 1 }
const BLACK = { r: 0, g: 0, b: 0, a: 1 }

const compositeOver = (fg, bg) => ({
    r: fg.r * fg.a + bg.r * (1 - fg.a),
    g: fg.g * fg.a + bg.g * (1 - fg.a),
    b: fg.b * fg.a + bg.b * (1 - fg.a),
    a: 1,
})

const contrastRatio = (fg, bg) => {
    const shown = fg.a < 1 ? compositeOver(fg, bg) : fg
    const l1 = luminance(shown.r, shown.g, shown.b)
    const l2 = luminance(bg.r, bg.g, bg.b)
    return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05)
}

const readableAgainstParsed = (color, bg, fallback) => {
    if (typeof color !== 'string' || !bg || bg.a < 1 || typeof fallback !== 'string' || !fallback) return color
    const fg = parseColor(color)
    // Alpha-zero text (such as `color: transparent` spoilers or off-screen labels) is hidden on
    // purpose; replacing it would reveal text the book hid.
    if (!fg || fg.a <= 0) return color
    return contrastRatio(fg, bg) >= WCAG_NORMAL_TEXT ? color : fallback
}

// Picks a fallback that stays readable on a book-painted box: prefers the active theme's text color,
// then its background color (opposite polarity on inverted boxes), and finally pure white or black.
const fallbackFor = (bg, themeText, themeBackground) => {
    const textParsed = parseColor(themeText)
    if (textParsed && contrastRatio(textParsed, bg) >= WCAG_NORMAL_TEXT) return themeText
    const bgParsed = parseColor(themeBackground)
    if (bgParsed && contrastRatio(bgParsed, bg) >= WCAG_NORMAL_TEXT) return themeBackground
    return contrastRatio(WHITE, bg) >= contrastRatio(BLACK, bg) ? '#FFFFFF' : '#000000'
}

/**
 * [color] when its WCAG contrast against [background] is at least 4.5:1 (normal text), otherwise
 * [fallback]. Keeps [color] when it is fully transparent, when the background is missing or not
 * opaque, or when a color cannot be parsed.
 */
export const readableColor = (color, background, fallback) => {
    if (typeof background !== 'string' || !background) return color
    return readableAgainstParsed(color, parseColor(background), fallback)
}

const CHUNK_ATTRIBUTE = 'data-foliate-chunk'
const BOX_ATTRIBUTE = 'data-kamayoq-box'
const BOX_BASE_ATTRIBUTE = 'data-kamayoq-box-base'
const CONTRAST_STYLE_ATTRIBUTE = 'data-kamayoq-contrast'
// Inherited keywords follow their ancestor's color, which this pass already keeps readable.
const INHERITED_COLOR = /^(?:inherit|currentcolor|unset|revert|revert-layer)$/i
// Custom properties and currentColor expressions can resolve differently per element, so they
// cannot be rewritten as a single static color on a stylesheet rule.
const DYNAMIC_COLOR = /\bvar\s*\(|\bcurrentcolor\b/i
// Chromium's default UA link color; checked when the book sets no link color of its own.
const UA_LINK_COLOR = 'rgb(0, 0, 238)'
// Selectors that can only match html or body never paint a box over the theme, because stylesOf
// overrides html and body with the theme background.
const ROOT_SIMPLE = /^(?:html|body|:root)(?:[.#][a-zA-Z0-9_-]+)*$/i
const HTML_BODY_SIMPLE = /^(?:html|:root)(?:[.#][a-zA-Z0-9_-]+)*\s*>?\s*body(?:[.#][a-zA-Z0-9_-]+)*$/i
const TRAILING_PSEUDO_ELEMENT = /(::[a-zA-Z0-9_-]+(?:\([^)]*\))?|:(?:before|after|first-line|first-letter))$/i

const splitSelectors = text => {
    const parts = []
    let start = 0, parens = 0, brackets = 0, quote = ''
    for (let i = 0; i < text.length; i++) {
        const ch = text[i]
        if (quote) {
            if (ch === '\\') { i++; continue }
            if (ch === quote) quote = ''
            continue
        }
        if (ch === '"' || ch === "'") quote = ch
        else if (ch === '(') parens++
        else if (ch === ')') parens = Math.max(0, parens - 1)
        else if (ch === '[') brackets++
        else if (ch === ']') brackets = Math.max(0, brackets - 1)
        else if (ch === ',' && parens === 0 && brackets === 0) {
            const part = text.slice(start, i).trim()
            if (part) parts.push(part)
            start = i + 1
        }
    }
    const tail = text.slice(start).trim()
    if (tail) parts.push(tail)
    return parts
}

const isSingleRootSelector = sel => ROOT_SIMPLE.test(sel) || HTML_BODY_SIMPLE.test(sel)

const isRootOnlySelector = selectorText => {
    const parts = splitSelectors(selectorText)
    return parts.length > 0 && parts.every(isSingleRootSelector)
}

const isPseudoElementOnlySelector = selectorText => {
    const parts = splitSelectors(selectorText)
    return parts.length > 0 && parts.every(sel => TRAILING_PSEUDO_ELEMENT.test(sel))
}

const qualifySelector = (selectorText, parentSelector) => {
    if (!parentSelector) return selectorText
    return splitSelectors(selectorText)
        .map(part => part.includes('&')
            ? part.replaceAll('&', `:is(${parentSelector})`)
            : `:is(${parentSelector}) ${part}`)
        .join(', ')
}

// Re-scopes a book selector to a painted box layer without adding specificity (:where adds 0), so
// the book's own specificity and cascade order stay intact inside boxes.
const scopeSelectorToBox = (selectorText, boxSelector) => {
    const scoped = []
    for (const raw of splitSelectors(selectorText)) {
        if (isSingleRootSelector(raw)) continue
        const match = TRAILING_PSEUDO_ELEMENT.exec(raw)
        const pseudo = match ? match[0] : ''
        const base = (match ? raw.slice(0, match.index) : raw).trim() || '*'
        // CSS drops pseudo-elements placed inside :is(), so keep any trailing pseudo-element outside.
        if (base.includes('::')) continue
        scoped.push(`:where(${boxSelector}):is(${base})${pseudo}`, `:where(${boxSelector}) :is(${base})${pseudo}`)
    }
    return scoped.join(', ')
}

const wrapConditions = (ruleText, conditions) => {
    let wrapped = ruleText
    for (let i = conditions.length - 1; i >= 0; i--) wrapped = `${conditions[i]} { ${wrapped} }`
    return wrapped
}

const groupingHeader = rule => {
    if (rule.type === 4) {
        const media = rule.conditionText ?? rule.media?.mediaText
        return media ? `@media ${media}` : null
    }
    if (rule.type === 12 && rule.conditionText) return `@supports ${rule.conditionText}`
    const name = rule.constructor?.name
    if (name === 'CSSContainerRule' && rule.conditionText)
        return `@container ${rule.containerName ? `${rule.containerName} ` : ''}${rule.conditionText}`
    if (name === 'CSSLayerBlockRule' && rule.name) return `@layer ${rule.name}`
    return null
}

const hasPotentialBackground = (style, resolve) => {
    const rawBg = style.getPropertyValue('background-color').trim()
    if (rawBg) {
        if (INHERITED_COLOR.test(rawBg) || /^initial$/i.test(rawBg)) return false
        if (DYNAMIC_COLOR.test(rawBg)) return true
        const resolved = resolve(rawBg)
        const parsed = resolved ? parseColor(resolved) : null
        return Boolean(parsed && parsed.a > 0)
    }
    // Shorthands containing var() leave the background-color longhand empty in CSSOM.
    const shorthand = style.getPropertyValue('background').trim()
    return Boolean(shorthand && DYNAMIC_COLOR.test(shorthand))
}

// Resolves a static non-transparent background-color declared directly on a rule, so pseudo-elements
// (which cannot be queried or marked as DOM boxes) can judge their own text color against it.
const resolveOwnBackground = (style, resolve) => {
    const rawBg = style.getPropertyValue('background-color').trim()
    if (!rawBg || INHERITED_COLOR.test(rawBg) || /^initial$/i.test(rawBg) || DYNAMIC_COLOR.test(rawBg)) return null
    const resolved = resolve(rawBg)
    const parsed = resolved ? parseColor(resolved) : null
    return parsed && parsed.a > 0 ? parsed : null
}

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

// Indexes book-authored color declarations and painted box containers once per loaded document.
// Rewriting stylesheet rules directly and grouping painted boxes by effective background keeps
// large chapters proportional to the number of CSS rules rather than DOM elements.
const indexDocument = doc => {
    const { resolve, dispose } = createColorResolver(doc)
    try {
        const rules = []
        const boxRules = []
        const dynamicSelectors = []
        const boxSelectors = new Set()
        const seenSheets = new Set()

        const visitRules = (cssRules, conditions = [], parentSelector = '') => {
            if (!cssRules) return
            for (const rule of cssRules) {
                let effectiveSelector = ''
                // Exclude CSSPageRule (type 6): it exposes selectorText and style like CSSStyleRule
                // but styles print page boxes rather than DOM elements.
                if (rule.type !== 6 && typeof rule.selectorText === 'string' && rule.style) {
                    effectiveSelector = qualifySelector(rule.selectorText, parentSelector)
                    const rootOnly = isRootOnlySelector(effectiveSelector)
                    const raw = rule.style.getPropertyValue('color')
                    if (raw) {
                        const trimmed = raw.trim()
                        const priority = rule.style.getPropertyPriority('color')
                        if (INHERITED_COLOR.test(trimmed)) {
                            if (!rootOnly) boxRules.push({
                                selectorText: effectiveSelector, conditions, value: raw, priority, resolved: null,
                            })
                        } else if (DYNAMIC_COLOR.test(raw)) {
                            dynamicSelectors.push(effectiveSelector)
                            if (!rootOnly) boxRules.push({
                                selectorText: effectiveSelector, conditions, value: raw, priority, resolved: null,
                            })
                        } else {
                            const resolved = resolve(raw)
                            const parsed = resolved ? parseColor(resolved) : null
                            if (parsed && parsed.a > 0) {
                                const ownBg = isPseudoElementOnlySelector(effectiveSelector)
                                    ? resolveOwnBackground(rule.style, resolve)
                                    : null
                                rules.push({
                                    style: rule.style, value: raw, priority, resolved,
                                    ownBg, overridden: false, applied: null,
                                })
                                if (!rootOnly) boxRules.push({
                                    selectorText: effectiveSelector, conditions, value: raw, priority, resolved, ownBg,
                                })
                            } else if (parsed && parsed.a <= 0 && !rootOnly) {
                                // Keep transparent rules in box cascade order so earlier rules cannot
                                // shadow them inside a painted box.
                                boxRules.push({
                                    selectorText: effectiveSelector, conditions, value: raw, priority, resolved: null,
                                })
                            }
                        }
                    }
                    if (hasPotentialBackground(rule.style, resolve)) {
                        for (const sel of splitSelectors(effectiveSelector)) {
                            if (!isSingleRootSelector(sel) && !sel.includes('::')) boxSelectors.add(sel)
                        }
                    }
                }
                if (rule.styleSheet && !seenSheets.has(rule.styleSheet)) {
                    seenSheets.add(rule.styleSheet)
                    const media = rule.media?.mediaText?.trim()
                    const nextConditions = media && media.toLowerCase() !== 'all'
                        ? [...conditions, `@media ${media}`]
                        : conditions
                    try { visitRules(rule.styleSheet.cssRules, nextConditions, '') } catch { /* cross-origin sheet */ }
                }
                if (rule.cssRules) {
                    if (effectiveSelector) {
                        try { visitRules(rule.cssRules, conditions, effectiveSelector) } catch { /* nested rules unavailable */ }
                    } else {
                        const header = groupingHeader(rule)
                        const nextConditions = header ? [...conditions, header] : conditions
                        try { visitRules(rule.cssRules, nextConditions, parentSelector) } catch { /* nested rules unavailable */ }
                    }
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
        const boxCandidates = new Set()

        for (const el of doc.querySelectorAll('[style*="color" i], [style*="background" i]')) {
            if (isChunkPlaceholder(el) || !el.style) continue
            const raw = el.style.getPropertyValue('color')
            if (raw && !INHERITED_COLOR.test(raw.trim())) {
                const priority = el.style.getPropertyPriority('color')
                inlineSet.add(el)
                if (DYNAMIC_COLOR.test(raw)) {
                    dynamicElements.push({
                        el, hadInline: true, value: raw, priority, boxGroup: null, overridden: false, applied: null,
                    })
                } else {
                    const resolved = resolve(raw)
                    const parsed = resolved ? parseColor(resolved) : null
                    if (parsed && parsed.a > 0) inlines.push({
                        el, style: el.style, hadInline: true, value: raw, priority, resolved,
                        boxGroup: null, overridden: false, applied: null,
                    })
                }
            }
            if (el !== doc.documentElement && el !== doc.body && hasPotentialBackground(el.style, resolve)) {
                boxCandidates.add(el)
            }
        }

        for (const el of doc.querySelectorAll('font[color]')) {
            if (isChunkPlaceholder(el) || inlineSet.has(el) || !el.style) continue
            const raw = el.getAttribute('color')
            if (!raw) continue
            const resolved = resolve(raw)
            const parsed = resolved ? parseColor(resolved) : null
            if (parsed && parsed.a > 0) {
                inlineSet.add(el)
                inlines.push({
                    el, style: el.style, hadInline: false, value: '', priority: '', resolved,
                    boxGroup: null, overridden: false, applied: null,
                })
            }
        }

        const bodyText = doc.body?.getAttribute('text')
        if (bodyText && !inlineSet.has(doc.body)) {
            const resolved = resolve(bodyText)
            const parsed = resolved ? parseColor(resolved) : null
            if (parsed && parsed.a > 0) {
                inlineSet.add(doc.body)
                inlines.push({
                    el: doc.body, style: doc.body.style, hadInline: false, value: '', priority: '', resolved,
                    boxGroup: null, overridden: false, applied: null,
                })
            }
        }

        for (const el of doc.querySelectorAll('[bgcolor]')) {
            if (isChunkPlaceholder(el) || el === doc.documentElement || el === doc.body) continue
            const raw = el.getAttribute('bgcolor')
            if (!raw) continue
            const resolved = resolve(raw)
            const parsed = resolved ? parseColor(resolved) : null
            if (parsed && parsed.a > 0) boxCandidates.add(el)
        }

        if (dynamicSelectors.length) {
            const matched = new Set()
            collectMatchingLive(doc, dynamicSelectors, matched)
            for (const el of matched) {
                if (inlineSet.has(el) || !el.style) continue
                dynamicElements.push({
                    el, hadInline: false, value: '', priority: '', boxGroup: null, overridden: false, applied: null,
                })
            }
        }

        if (boxSelectors.size) {
            collectMatchingLive(doc, [...boxSelectors], boxCandidates)
            boxCandidates.delete(doc.documentElement)
            boxCandidates.delete(doc.body)
        }

        const boxGroups = []
        const boxLevels = []
        if (boxCandidates.size && doc.defaultView) {
            const win = doc.defaultView
            // Read all candidate backgrounds before marking elements so reads and writes never interleave.
            const painted = new Map()
            for (const el of boxCandidates) {
                const parsed = parseColor(win.getComputedStyle(el).backgroundColor)
                if (parsed && parsed.a > 0) painted.set(el, parsed)
            }
            if (painted.size) {
                const info = new Map()
                const describe = el => {
                    if (info.has(el)) return info.get(el)
                    let parentEl = null
                    for (let p = el.parentElement; p && p !== doc.body && p !== doc.documentElement; p = p.parentElement) {
                        if (painted.has(p)) { parentEl = p; break }
                    }
                    const parent = parentEl ? describe(parentEl) : null
                    const own = painted.get(el)
                    const depth = parent ? parent.depth + 1 : 0
                    // An opaque box completely hides everything behind it; a translucent box
                    // composites over its enclosing box or over the theme background.
                    const needsThemeBase = own.a < 1 ? (parent ? parent.needsThemeBase : true) : false
                    const layers = own.a < 1 && parent ? [...parent.layers, own] : [own]
                    const entry = { el, depth, parentEl, needsThemeBase, layers }
                    info.set(el, entry)
                    return entry
                }
                const entries = [...painted.keys()].map(describe)
                // Order parents before nested children so deeper box layers always win in cascade order.
                entries.sort((a, b) => a.depth - b.depth)

                const elToGroup = new Map()
                const groupByKey = new Map()
                for (const entry of entries) {
                    const parentGroup = entry.parentEl ? elToGroup.get(entry.parentEl) : null
                    const layersKey = entry.layers.map(c => `${c.r},${c.g},${c.b},${c.a}`).join(';')
                    const key = `${entry.depth}|${parentGroup ?? -1}|${entry.needsThemeBase ? 1 : 0}|${layersKey}`
                    let id = groupByKey.get(key)
                    if (id === undefined) {
                        id = boxGroups.length
                        groupByKey.set(key, id)
                        boxGroups.push({
                            id,
                            depth: entry.depth,
                            parentGroup,
                            needsThemeBase: entry.needsThemeBase,
                            layers: entry.layers,
                        })
                    }
                    elToGroup.set(entry.el, id)
                    let level = boxLevels[entry.depth]
                    if (!level) {
                        level = []
                        boxLevels[entry.depth] = level
                    }
                    level.push({ el: entry.el, groupId: id, hasBase: false })
                }
                for (const [el, id] of elToGroup) el.setAttribute(BOX_ATTRIBUTE, String(id))
            }
        }

        if (boxGroups.length) {
            const boxGroupOf = el => {
                const box = el.closest?.(`[${BOX_ATTRIBUTE}]`)
                return box ? Number(box.getAttribute(BOX_ATTRIBUTE)) : null
            }
            for (const entry of inlines) entry.boxGroup = boxGroupOf(entry.el)
            for (const entry of dynamicElements) entry.boxGroup = boxGroupOf(entry.el)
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

        return {
            rules,
            boxRules: boxGroups.length ? boxRules : [],
            boxGroups,
            boxLevels,
            inlines,
            dynamicElements,
            uaLinkColors,
            linkStyle: null,
            boxStyle: null,
            background: null,
            text: null,
        }
    } finally {
        dispose()
    }
}

const resolveGroupBg = (group, themeBg) => {
    let acc = group.needsThemeBase ? themeBg : null
    for (const layer of group.layers) acc = acc ? compositeOver(layer, acc) : layer
    return acc
}

const applyEntryWith = (entry, next) => {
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

const makeDecider = (bgParsed, fallback) => {
    const cache = new Map()
    return resolved => {
        if (!cache.has(resolved)) cache.set(resolved, readableAgainstParsed(resolved, bgParsed, fallback))
        return cache.get(resolved)
    }
}

// Translucent pseudo-element backgrounds composite over the background behind them, matching boxes.
const decideAgainstOwnBg = (resolved, ownBg, underBg, themeText, themeBackground) => {
    if (!underBg || (ownBg.a < 1 && underBg.a < 1) || !themeText) return resolved
    const bg = ownBg.a < 1 ? compositeOver(ownBg, underBg) : ownBg
    return readableAgainstParsed(resolved, bg, fallbackFor(bg, themeText, themeBackground))
}

const ensureStyle = (doc, current, prepend) => {
    if (current || !doc.head) return current
    const style = doc.createElement('style')
    style.setAttribute(CONTRAST_STYLE_ATTRIBUTE, '')
    if (prepend) doc.head.prepend(style)
    else doc.head.append(style)
    return style
}

const applyContrastState = (doc, state, background, text) => {
    if (state.background === background && state.text === text) return
    state.background = background
    state.text = text

    const themeBgParsed = background ? parseColor(background) : null
    const decideTheme = makeDecider(themeBgParsed, text)
    const decideEntry = (resolved, ownBg, underBg, decideUnder) => (
        ownBg
            ? decideAgainstOwnBg(resolved, ownBg, underBg, text, background)
            : decideUnder(resolved)
    )

    for (const entry of state.rules) {
        const next = decideEntry(entry.resolved, entry.ownBg, themeBgParsed, decideTheme)
        applyEntryWith(entry, next)
    }

    const groupStyles = []
    let themeLinkCss = null
    const boxCss = []
    if (themeBgParsed && text) {
        const needsThemeLink = state.uaLinkColors.some(color => decideTheme(color) !== color)
        const themeLinkColor = needsThemeLink ? text : state.uaLinkColors[0]
        if (needsThemeLink) themeLinkCss = `:where(a:any-link) { color: ${text}; }`

        if (state.boxGroups.length) {
            const themeRuleColors = state.boxRules.map(rule => (
                rule.resolved ? decideEntry(rule.resolved, rule.ownBg, themeBgParsed, decideTheme) : null
            ))
            const layerRuleColors = []
            const layerLinkColors = []

            for (const group of state.boxGroups) {
                const bgParsed = resolveGroupBg(group, themeBgParsed)
                const fallback = fallbackFor(bgParsed, text, background)
                const decideGroup = makeDecider(bgParsed, fallback)
                const boxSelector = `[${BOX_ATTRIBUTE}="${group.id}"]`

                const parentRuleColors = group.parentGroup === null
                    ? themeRuleColors
                    : layerRuleColors[group.parentGroup]
                const parentLinkColor = group.parentGroup === null
                    ? themeLinkColor
                    : layerLinkColors[group.parentGroup]

                const nextLinkColor = state.uaLinkColors.some(color => decideGroup(color) !== color)
                    ? fallback
                    : state.uaLinkColors[0]
                const groupLinkCss = nextLinkColor !== parentLinkColor
                    ? `:where(${boxSelector} a:any-link, a${boxSelector}:any-link) { color: ${nextLinkColor}; }`
                    : null
                layerLinkColors.push(nextLinkColor)
                groupStyles.push({
                    group, boxSelector, bgParsed, fallback, decideGroup, baseCss: null, linkCss: groupLinkCss,
                })

                const nextRuleColors = state.boxRules.map(rule => (
                    rule.resolved ? decideEntry(rule.resolved, rule.ownBg, bgParsed, decideGroup) : null
                ))
                const rulesDiffer = nextRuleColors.some((color, i) => color !== parentRuleColors[i])
                if (rulesDiffer) {
                    for (let i = 0; i < state.boxRules.length; i++) {
                        const rule = state.boxRules[i]
                        const scoped = scopeSelectorToBox(rule.selectorText, boxSelector)
                        if (!scoped) continue
                        const color = rule.resolved && nextRuleColors[i] !== rule.resolved
                            ? nextRuleColors[i]
                            : rule.value
                        const priority = rule.priority ? ` !${rule.priority}` : ''
                        boxCss.push(wrapConditions(`${scoped} { color: ${color}${priority}; }`, rule.conditions))
                    }
                    layerRuleColors.push(nextRuleColors)
                } else {
                    layerRuleColors.push(parentRuleColors)
                }
            }
        }
    }

    for (const entry of state.inlines) {
        const next = entry.boxGroup !== null && groupStyles[entry.boxGroup]
            ? groupStyles[entry.boxGroup].decideGroup(entry.resolved)
            : decideTheme(entry.resolved)
        applyEntryWith(entry, next)
    }

    // Zero-specificity rules sit before the book's stylesheets so any book rule still wins: they
    // only replace unstyled UA link colors and failing inherited colors entering painted boxes.
    // Emit each box group's base rule before its link rule so a painted link keeps its link color.
    const renderLinkStyle = () => {
        const parts = []
        if (themeLinkCss) parts.push(themeLinkCss)
        for (const gs of groupStyles) {
            if (gs.baseCss) parts.push(gs.baseCss)
            if (gs.linkCss) parts.push(gs.linkCss)
        }
        if (parts.length) {
            state.linkStyle = ensureStyle(doc, state.linkStyle, true)
            if (state.linkStyle) state.linkStyle.textContent = parts.join('\n')
        } else if (state.linkStyle) {
            state.linkStyle.textContent = ''
        }
    }
    renderLinkStyle()

    // Box-scoped rule rewrites sit after the book's stylesheets so rules rewritten for the theme
    // background can keep or adjust their color against each painted box.
    if (boxCss.length) {
        state.boxStyle = ensureStyle(doc, state.boxStyle, false)
        if (state.boxStyle) state.boxStyle.textContent = boxCss.join('\n')
    } else if (state.boxStyle) {
        state.boxStyle.textContent = ''
    }

    if (state.dynamicElements.length) {
        // Resolve dynamic colors before measuring painted boxes so a box without its own color
        // sees the settled color of any var()-colored ancestor, keeping restore, read, and write
        // in separate passes.
        for (const entry of state.dynamicElements) {
            if (!entry.overridden) continue
            if (entry.hadInline) entry.el.style.setProperty('color', entry.value, entry.priority)
            else entry.el.style.removeProperty('color')
            entry.overridden = false
            entry.applied = null
        }
        if (themeBgParsed && text && doc.defaultView) {
            const win = doc.defaultView
            const measured = state.dynamicElements.map(entry => [entry, win.getComputedStyle(entry.el).color])
            for (const [entry, computed] of measured) {
                const next = entry.boxGroup !== null && groupStyles[entry.boxGroup]
                    ? groupStyles[entry.boxGroup].decideGroup(computed)
                    : decideTheme(computed)
                if (next !== computed) {
                    entry.el.style.setProperty('color', next, entry.hadInline ? entry.priority : 'important')
                    entry.overridden = true
                    entry.applied = next
                }
            }
        }
    }

    if (state.boxLevels.length) {
        if (!themeBgParsed || !text) {
            for (const level of state.boxLevels) {
                for (const entry of level) {
                    if (!entry.hasBase) continue
                    entry.el.removeAttribute(BOX_BASE_ATTRIBUTE)
                    entry.hasBase = false
                }
            }
        } else if (doc.defaultView) {
            const win = doc.defaultView
            // Read each nesting depth in one batch before writing so outer boxes update their
            // inherited color before nested boxes read it, without interleaving reads and writes.
            for (const level of state.boxLevels) {
                const measured = level.map(entry => [
                    entry,
                    entry.el.parentElement ? win.getComputedStyle(entry.el.parentElement).color : null,
                ])
                let addedBase = false
                for (const [entry, inherited] of measured) {
                    const gs = groupStyles[entry.groupId]
                    const needsBase = inherited !== null && gs.decideGroup(inherited) !== inherited
                    if (needsBase) {
                        if (!entry.hasBase) {
                            entry.el.setAttribute(BOX_BASE_ATTRIBUTE, '')
                            entry.hasBase = true
                        }
                        if (!gs.baseCss) {
                            gs.baseCss = `:where(${gs.boxSelector}[${BOX_BASE_ATTRIBUTE}]) { color: ${gs.fallback}; }`
                            addedBase = true
                        }
                    } else if (entry.hasBase) {
                        entry.el.removeAttribute(BOX_BASE_ATTRIBUTE)
                        entry.hasBase = false
                    }
                }
                if (addedBase) renderLinkStyle()
            }
        }
    }
}

/**
 * Ensures book-authored text colors in [doc] reach at least 4.5:1 WCAG contrast against the
 * background actually behind them (a book-painted box when present, otherwise [look]'s theme
 * background), keeping fully transparent text untouched. Call when a section finishes loading;
 * call [refreshReadableColors] when the theme changes on an already loaded section.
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
