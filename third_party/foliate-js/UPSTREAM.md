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
| `paginator.js` | `7984a10fc68c002788cc8b44485cbd55a89e88b26c2c05406252168f50aeda85` | `b88d81ea156cccb1226946ccc7a8126a6fc05f59c76ddcc416e9bfc9642ec05f` |
| `progress.js` | `e9a6ba8b0b45802677de2ac7c6722299ab1d45df2cb780ea623ab2dc6d7cfd15` | `e9a6ba8b0b45802677de2ac7c6722299ab1d45df2cb780ea623ab2dc6d7cfd15` |
| `reflow-anchor.js` | `none` | `de780a928a1c98a44ef359c662a963069b3496612150f9a444519a9f621b78c2` |
| `section-chunks.js` | `0d84803c201ce5b7d29f158f3bd7715291a01c697247aecd9fa6dde45e779f46` | `0d84803c201ce5b7d29f158f3bd7715291a01c697247aecd9fa6dde45e779f46` |
| `text-walker.js` | `a9ba231c192ee214ef664b2e01f712d199700bcf2be1c20a38c1b26024428aff` | `a9ba231c192ee214ef664b2e01f712d199700bcf2be1c20a38c1b26024428aff` |
| `view.js` | `3221d59577e196eb5001f71d6feba87deb684645149e8643671860f5f79265a1` | `3221d59577e196eb5001f71d6feba87deb684645149e8643671860f5f79265a1` |

## Changes

| File | What changed and why | Commit |
|---|---|---|
| `paginator.js` | Line 783: the book's frame loses `allow-scripts` and keeps only `allow-same-origin`, so no script of the book runs, not even one the CSP would let through (tests in `HostileBookSandboxTest`). The comment above the line, about the WebKit bug, stays as it came. | the commit "Take allow-scripts out of the book's frame" |
| `paginator.js` | After `primaryIndex`: a getter `primaryUnitIndex`, the place of the page's unit in `sections`. `primaryIndex` gives the section, while `sections` counts the chunks of a large section, so the reader could not tell which chunk is on screen (end block past the last chunk, `TextReaderEndOfChunkTest`; chapter of a page in a chunk, `TextReaderSplitTest`). | the commit "Show the end block past the last chunk of a large section" |
| `paginator.js` | After `primaryUnitIndex`: a method `unitIndexOf(doc)`, the place in `sections` of the unit that renders a document. In scrolled mode the primary unit follows the scroll late, so the chunk of a reported place is found by the place's own document (`TextReaderSplitTest`). | the commit "Find the piece of a page by its own document" |
| `reflow-anchor.js` | New module beside `paginator.js` with pure DOM-free helpers (`chooseReflowPage`, `isAnchorVisible`) for paginated reflow anchoring, so Node tests (`app/src/jsTest/reflow-anchor.test.mjs`) can verify the thresholds without a DOM. | the commit "Test the footer guard on paginated reflow anchors, with no effect yet" |
| `paginator.js` | Import `chooseReflowPage` and `isAnchorVisible` from `./reflow-anchor.js`; route paginated non-collapsed `Range` anchors in `#scrollToAnchor` (for `'anchor'` and `'navigation'`) through `#resolveReflowPage`, and delegate `#anchorIsVisible` to `isAnchorVisible` (`TextReflowAnchorTest`, `TextReaderReflowAnchorTest`). | the commit "Test the footer guard on paginated reflow anchors, with no effect yet" |
