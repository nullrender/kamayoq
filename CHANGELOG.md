# Changelog

All notable changes to Kamayoq are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0] - Unreleased

The first release. Requires Android 12 or higher.

### Added

- **Library from your own folders.** Choose a base folder; the works in its `Library` folder are read by type (`Comics`, `Novels`, `Books`), one folder per work, with chapters as CBZ/ZIP files, folders of images or EPUB files. Files that do not fit are listed with the reason, never dropped silently.
- **Home and Library.** Continue reading, chapters that arrived and works added; the Library by type, with search and reading-state filters.
- **Image reader.** Strip, or Pages left to right or right to left, detected for each chapter and changeable per work or for all works; pinch zoom in Pages; the position kept at each image.
- **Text reader** for EPUB, built on foliate-js. Pages or Scroll; four bundled fonts; size, line spacing, margins, indent and justification; five page themes; colours a book sets that would be unreadable are adjusted. The position is kept in the same words after turning the phone or changing the font.
- **Novels in one EPUB** are split into chapters by their table of contents, each with its own progress.
- **Reading states** (Reading, Want to read, On hold, Dropped, Completed) and marking chapters read or unread by hand, with Undo.
- **Kavita server, optional.** Connect with the address and API key, choose libraries, read chapters straight from the server or download them, and keep the reading position in step both ways. When this phone and the server disagree, the app asks where to continue.
- **Backup** of everything except the works' files to the `Backups` folder, and restore into an empty app.
- **English and Brazilian Portuguese.**
- **Untrusted books stay contained:** a book's scripts do not run, it has no network or file access, and a link to the web opens only after you confirm the real address.

### Known limitations

- **In Scroll, the end of a file is not marked read by scrolling.** A chapter that is a file of its own, and the last chapter of a novel compiled in one EPUB, become read only at the end block, which in Scroll comes through the Next page action of TalkBack, switch access or a keyboard, not by scrolling to the end by hand. Mark them by hand, or read them in Pages. To be fixed in 0.2.

[0.1.0]: https://github.com/nullrender/kamayoq/releases/tag/v0.1.0
