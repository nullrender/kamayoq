# foliate-js: copy and record

A partial copy, with no build step, of Readest's fork of foliate-js. Why this fork: `docs/decisions/stack-2026-10-23.md`; design: `docs/research/epub-step-4-design.md`, piece 4.

- Repository: https://github.com/readest/foliate-js (MIT license)
- Default branch, by the API: `main`
- Commit: `35773338fb06b22a7224c0ba6e36e05b35b4433c`, of 15/12/2026 (first copy: `0c7a0edcda672218e958fb92b4cdf090d7ca9daa`, of 26/10/2026, downloaded on 02/11/2026)
- Updated on 15/12/2026: `git diff 0c7a0ed..3577333` of the copied files, applied with no conflict; our three changes below kept

Left out on purpose: `vendor/`, `pdf.js` and the other formats. `view.js` imports them only when asked, with `import()`. `fixed-layout.js` is left out too, so a fixed-layout EPUB needs a clear message (piece 13).

Updating is a deliberate act: in a clone of the fork, `git diff <old>..<new> -- <files>`; apply it with `git apply --directory=third_party/foliate-js`; run the emulator suite and redo the columns below. The test `third_party/upstream-check.test.mjs` turns red if a file changes without a record here.

## Files

| File | SHA-256 in the fork | SHA-256 here |
|---|---|---|
| `LICENSE` | `b621ffc351fe263bc9b09dd0bc1c9332fda9c462a3904c1e4f0b4d3236b9c28c` | `b621ffc351fe263bc9b09dd0bc1c9332fda9c462a3904c1e4f0b4d3236b9c28c` |
| `epub.js` | `4e1a060f5528a929382779fe15ec4d5f685b04fc41ea5386560ad19e277dbcd6` | `4e1a060f5528a929382779fe15ec4d5f685b04fc41ea5386560ad19e277dbcd6` |
| `epubcfi.js` | `7849e1d06485904b08a4d93407b26d8bc9d13fbfbb796c837c7c94e1fe164e14` | `7849e1d06485904b08a4d93407b26d8bc9d13fbfbb796c837c7c94e1fe164e14` |
| `overlayer.js` | `6a73fc50d66dcc5dea3de85ca8c369c4284db0be181396c782f4ee7d2d0ab742` | `6a73fc50d66dcc5dea3de85ca8c369c4284db0be181396c782f4ee7d2d0ab742` |
| `paginator.js` | `7984a10fc68c002788cc8b44485cbd55a89e88b26c2c05406252168f50aeda85` | `353e70791e8de4ce0c63bc4c23f8b8a54dcb8cf47732519f73e950a8f8d33ac4` |
| `progress.js` | `e9a6ba8b0b45802677de2ac7c6722299ab1d45df2cb780ea623ab2dc6d7cfd15` | `e9a6ba8b0b45802677de2ac7c6722299ab1d45df2cb780ea623ab2dc6d7cfd15` |
| `reflow-anchor.js` | `none` | `2e662b5902e2f4ece195aa4123f5eab0eed9da0049a34f87ee515cc43ab5c7fe` |
| `section-chunks.js` | `0d84803c201ce5b7d29f158f3bd7715291a01c697247aecd9fa6dde45e779f46` | `c296277354232f6c9f9e0a5c1375788b47e274aa0cf82e62a801f59d865ac4ac` |
| `text-walker.js` | `a9ba231c192ee214ef664b2e01f712d199700bcf2be1c20a38c1b26024428aff` | `a9ba231c192ee214ef664b2e01f712d199700bcf2be1c20a38c1b26024428aff` |
| `view.js` | `3221d59577e196eb5001f71d6feba87deb684645149e8643671860f5f79265a1` | `3221d59577e196eb5001f71d6feba87deb684645149e8643671860f5f79265a1` |

## Changes

| File | What changed and why | Commit |
|---|---|---|
| `paginator.js` | Line 783: the book's frame loses `allow-scripts` and keeps only `allow-same-origin`, so no script of the book runs, not even one the CSP would let through (tests in `HostileBookSandboxTest`). The comment above the line, about the WebKit bug, stays as it came. | the commit "Take allow-scripts out of the book's frame" |
| `paginator.js` | After `primaryIndex`: a getter `primaryUnitIndex`, the place of the page's unit in `sections`. `primaryIndex` gives the section, while `sections` counts the chunks of a large section, so the reader could not tell which chunk is on screen (end block past the last chunk, `TextReaderEndOfChunkTest`; chapter of a page in a chunk, `TextReaderSplitTest`). | the commit "Show the end block past the last chunk of a large section" |
| `paginator.js` | After `primaryUnitIndex`: a method `unitIndexOf(doc)`, the place in `sections` of the unit that renders a document. In scrolled mode the primary unit follows the scroll late, so the chunk of a reported place is found by the place's own document (`TextReaderSplitTest`). | the commit "Find the piece of a page by its own document" |
| `reflow-anchor.js` | New module beside `paginator.js` with pure DOM-free helpers (`chooseReflowPage`, `isAnchorVisible`) for the paginated reflow footer guard: keep the passage's start page unless its start fell into the last four lines (capped at one quarter of the column height) of the last column in a horizontal spread while its midpoint moved to a later page, and preserve non-collapsed anchors on non-empty overlap so repeated reflows do not drift (`app/src/jsTest/reflow-anchor.test.mjs`). | the commit "Enable the footer guard on paginated reflow anchors" |
| `paginator.js` | Import `chooseReflowPage` and `isAnchorVisible` from `./reflow-anchor.js`; route paginated non-collapsed `Range` anchors in `#scrollToAnchor` (for `'anchor'` and `'navigation'`) through `#resolveReflowPage` with direct start, ancestor-block line-height and visible-text midpoint measurements, and delegate `#anchorIsVisible` to `isAnchorVisible` (`TextReflowAnchorTest`, `TextReaderReflowAnchorTest`). | the commit "Enable the footer guard on paginated reflow anchors" |
| `section-chunks.js` | In `resolve` (called by `locate`), return `null` on the skeleton when a `Range` with `startOffset > 0` lands between siblings of `body` or a cut wrapper that belong to different chunks (or past the last child). An empty placeholder turns a CFI's `/1:offset` text step into `after` that placeholder, placing the range at the start of the next sibling; away from a chunk boundary both sides stay in the same chunk (fast path), while on a boundary `locate` falls back to the full document (`TextReaderChunkPlaceTest`). | the commit "Resolve saved places in the right chunk of a split section" |
| `paginator.js` | In `#afterScroll` (only when `this.scrolled`) and `#inSection`, attach `detail.scrolled` (`visibleStart`, `visibleEnd`, `viewSize`, `chunks`, `lastChunk`) for the relocated view. Scrolled relocates report only the viewport's leading edge, and `renderer.start`/`end`/`viewSize` track `#primaryIndex` rather than the view covering the viewport centre, so the reader needs the relocated view's geometry to compute trailing-edge progress without changing paginated mode (`TextReaderScrollProgressTest`, `app/src/jsTest/messages.test.mjs`). | the commit "Report trailing-edge progress in scrolled mode" |
| `paginator.js` | After `unitIndexOf(doc)`: a method `unitSpan(index)`, returning `{ start, end }` along the reading axis relative to the viewport's leading edge for a loaded, rendered unit, or `null` while unloaded or still loading. `primaryUnitIndex` tracks the leading edge of the viewport, so short trailing units can already fit inside a multi-column spread or above the bottom of Scroll; exposing each unit's rendered span lets `atLastPage()` distinguish units already whole on screen from unloaded, loading, or overflowing later chunks (`TextReaderEndOfChunkTest`, `app/src/jsTest/moves.test.mjs`). | the commit "Count visible trailing units as the end of the book" |
| `paginator.js` | In `#goTo` and `#display`, stop swallowing `section.load()` / `loadContent()` failures into `{}` (which set `#primaryIndex = undefined` and left navigation silent); treat missing/non-string `src` as a load error, unload `section` if `loadContent()` throws, keep a valid `#primaryIndex` (existing primary or first remaining view / `-1`), restore `#container` opacity and `#stabilizing = false`, emit `stabilized`, and dispatch a `load-error` event with `{ index, error }` so the host can report the failure while adjacent preloads in `#loadAdjacentSection` stay silent (`ReaderUnreadableSectionTest`, `TextReaderUnreadableSectionTest`). | the commit "Report section load failures instead of swallowing them" |
| `paginator.js` | Add `#absorbScrollShift` and call it on scrolled-mode `onExpand`, `#loadAdjacentSection` (`compensatePrepend`) and `#trimDistantViews` so `#visibleRangeAt` and `#anchoredAt` follow shifts of `containerPosition` caused by view resizing, prepending or trimming above the viewport without swallowing an in-progress user scroll (`ReaderPositionTest`). | the commit "Keep scrolled anchor aligned on paginator scroll shifts" |
