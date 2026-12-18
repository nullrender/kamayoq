package app.kamayoq.android

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.Log
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.kamayoq.core.progress.StripContinuation
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.StripReading
import app.kamayoq.core.reader.ImageMode
import app.kamayoq.core.reader.ImageModeSettings
import app.kamayoq.core.reader.ImageScope
import app.kamayoq.core.reader.StripBands
import app.kamayoq.data.LibraryStore
import app.kamayoq.data.ProgressSaving
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

/**
 * The image reader: the chapter in [mode], the Strip or Pages, with the same saving and controls. The
 * position is saved at each change of image; reaching the end block marks the chapter read (progress
 * contract, section 9). The image it opened on saves nothing while it is the only one shown (P1).
 */
@Composable
fun ImageReader(
    store: LibraryStore,
    chapter: OpenedChapter,
    turns: OpeningTurns,
    round: Long,
    title: String,
    nextChapterName: String?,
    deviceId: String,
    modeSettings: ImageModeSettings,
    onNext: () -> Unit,
    onBack: () -> Unit,
    place: ChapterPlace? = null,
    onPreviousChapter: (() -> Unit)? = null,
    onModeSettings: (ImageModeSettings) -> Unit = {},
    chapterRows: List<ReaderChapterRow>? = null,
    onOpenChapter: (String) -> Unit = {},
    chapterName: String? = null,
    workTitle: String? = null,
    rightToLeftHint: Boolean = false,
    onRightToLeftHintSeen: () -> Unit = {},
    onMarkCompleted: (() -> Unit)? = null,
    notices: SnackbarHostState? = null,
    onProgressSaved: () -> Unit = {},
) {
    // Kept with the screen's saved state: a screen made again (the phone turned) goes on with this
    // opening, at its place and with what it counted, instead of a new opening from the saved progress.
    var continued by rememberSaveable(chapter.chapterId) { mutableStateOf<IntArray?>(null) }
    val reading = remember(chapter) {
        val going = continued?.let { StripContinuation(it[0], endCounted = it[1] == 1, moved = it[2] == 1) }
        StripReading.open(chapter.progress, chapter.pages.size, deviceId, going)
    }
    if (reading == null) {
        ReaderMessage(stringResource(R.string.reader_no_pages), onBack, notices = notices)
        return
    }
    var showControls by rememberSaveable { mutableStateOf(false) }
    val saving = remember(store) { ProgressSaving(store) }
    // The last save failed: said on screen until a later one works; the reading goes on.
    var saveFailed by remember { mutableStateOf(false) }
    // The image on screen, for the bars; a jump asked by the slider, until the pages reach it.
    var shownPage by remember(reading) { mutableIntStateOf(reading.startPage) }
    var seek by remember(reading) { mutableStateOf<Int?>(null) }
    var controlsHeight by remember { mutableIntStateOf(0) }
    // A change applies at once and is kept; the chapter goes on at the image on screen.
    var settings by remember(modeSettings) { mutableStateOf(modeSettings) }
    val mode = settings.effective
    var quickOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var chaptersOpen by rememberSaveable { mutableStateOf(false) }
    val change: (ImageModeSettings) -> Unit = {
        settings = it
        onModeSettings(it)
    }
    val currentOnProgressSaved by rememberUpdatedState(onProgressSaved)
    val onShown: (Int) -> Unit = { page ->
        shownPage = page
        val next = reading.show(page, Instant.now())
        continued = reading.continuation.let { intArrayOf(it.page, if (it.endCounted) 1 else 0, if (it.moved) 1 else 0) }
        next?.let { progress ->
            val notifySaved = currentOnProgressSaved
            // Not waited for: a page reached while this save waits must be asked for too. The save
            // outlives the screen, so it logs and reports its own failure.
            turns.inLine(round) {
                val failure = saving.save(chapter.chapterId, progress)
                failure?.let { Log.e("Kamayoq", "Saving the reading position failed", it) }
                saveFailed = failure != null
                if (failure == null) notifySaved()
            }
        }
    }

    // Once in the app, the first time a chapter shows in Pages right to left (DESIGN, "Leitor de imagem", 4).
    var hintShown by remember(rightToLeftHint) { mutableStateOf(rightToLeftHint) }
    // While the hint shows, nothing behind it takes focus or a touch: it is read first, as in the text reader.
    val hintShowing = hintShown && mode == ImageMode.PAGES_RIGHT_TO_LEFT
    ImmersiveScreen(showControls && !hintShowing)
    val controlsAction = stringResource(if (showControls) R.string.reader_hide_controls else R.string.reader_show_controls)
    // The touch zones are physical, left and right of the screen: the reader lays out left to right
    // whatever the system's language, and only its sheets, which are text, keep the system's direction.
    val systemDirection = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (mode == ImageMode.STRIP) MaterialTheme.colorScheme.background else Color.Black)
                // The same as the tap in the middle, for TalkBack.
                .semantics {
                    if (!hintShowing) {
                        onClick(label = controlsAction) {
                            showControls = !showControls
                            true
                        }
                    }
                },
        ) {
            val toggle = { showControls = !showControls }
            // Room at the end of the chapter for the bars below while they show, so the end block's
            // buttons scroll above them (S24 test of r859, 27/11/2026).
            val bottomInset = if (showControls) with(LocalDensity.current) { controlsHeight.toDp() } else 0.dp
            val sought = { seek = null }
            val end: @Composable () -> Unit = {
                ImageEndBlock(
                    chapterName,
                    workTitle,
                    nextChapterName,
                    onNext,
                    chapterRows?.let { { chaptersOpen = true } },
                    onBack,
                    onMarkCompleted = onMarkCompleted,
                )
            }
            // A new mode lays the chapter out again from the image on screen, not from where it opened.
            key(mode) {
                Box(modifier = if (hintShowing) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                    val from = remember { shownPage }
                    if (mode == ImageMode.STRIP) {
                        StripPages(chapter, from, end, onShown, toggle, seek, sought, bottomInset)
                    } else {
                        PagedPages(chapter, from, end, mode, onShown, toggle, seek, sought, bottomInset)
                    }
                }
            }
            if (!showControls) {
                ImageReaderTrace(shownPage, chapter.pages.size, mode, Modifier.align(Alignment.BottomCenter))
            }
            if (saveFailed) {
                Text(
                    stringResource(R.string.reader_save_failed),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .safeDrawingPadding()
                        .padding(16.dp)
                        .announced(),
                )
            }
            if (showControls && !hintShowing) {
                val placeText = place?.let { stringResource(R.string.reader_chapter_of, it.number, it.total) }
                // Each bar keeps only its own edge: with the system bars back, a bar padded on all four sides
                // would carry the other edge's bar inside it, and the bottom one would measure taller.
                ImageReaderTopBar(
                    title,
                    placeText,
                    mode,
                    onBack,
                    Modifier.align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { controlsHeight = it.height }
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    ImageReaderBottomBar(
                        page = shownPage,
                        total = chapter.pages.size,
                        mode = mode,
                        onSeek = { seek = it },
                        onPreviousChapter = onPreviousChapter,
                        onNextChapter = nextChapterName?.let { onNext },
                    )
                    ImageReaderActions(
                        onChapters = chapterRows?.let { { chaptersOpen = true } },
                        onMode = { quickOpen = true },
                        onSettings = { settingsOpen = true },
                    )
                }
            }
            // Above the bottom bars and the end block so Undo stays reachable whether controls show or not.
            notices?.let {
                val snackbarInsets = if (showControls && !hintShowing) {
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(bottom = with(LocalDensity.current) { controlsHeight.toDp() })
                } else {
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    )
                }
                CompositionLocalProvider(LocalLayoutDirection provides systemDirection) {
                    SnackbarHost(it, modifier = Modifier.align(Alignment.BottomCenter).then(snackbarInsets))
                }
            }
            if (hintShowing) {
                PagesHint(
                    onDismiss = {
                        hintShown = false
                        onRightToLeftHintSeen()
                    },
                    rightToLeft = true,
                )
            }
            CompositionLocalProvider(LocalLayoutDirection provides systemDirection) {
                if (quickOpen) {
                    ImageModeQuickSheet(settings, onChoose = { change(settings.choose(ImageScope.THIS_WORK, it)) }, onDismiss = { quickOpen = false })
                }
                if (settingsOpen) {
                    ImageSettingsSheet(settings, onSettings = change, onDismiss = { settingsOpen = false })
                }
                if (chaptersOpen && chapterRows != null) {
                    // The open chapter as this reading leaves it now, not as it was when the chapter opened.
                    val progress = reading.progress
                    val read = progress.readMark != null
                    val percent = (progress.position as? StripPosition)?.let { it.page * 100 / it.totalPages }?.takeIf { !read && it in 1..99 }
                    val rows = chapterRows.map { row -> if (row.id == chapter.chapterId) row.copy(read = read, percent = percent) else row }
                    ReaderChaptersSheet(rows, chapter.chapterId, onOpen = { chaptersOpen = false; onOpenChapter(it) }, onDismiss = { chaptersOpen = false })
                }
            }
        }
    }
}

/** The Strip: pages one under another at the screen width, with no gap, then the end-of-chapter block. */
@Composable
private fun StripPages(
    chapter: OpenedChapter,
    startPage: Int,
    end: @Composable () -> Unit,
    onShown: (Int) -> Unit,
    onToggleControls: () -> Unit,
    seek: Int?,
    onSought: () -> Unit,
    bottomInset: Dp,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startPage)
    LaunchedEffect(seek) {
        seek?.let {
            listState.scrollToItem(it)
            onSought()
        }
    }
    LaunchedEffect(chapter) {
        snapshotFlow {
            val endVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == chapter.pages.size }
            if (endVisible) chapter.pages.size else listState.firstVisibleItemIndex
        }.distinctUntilChanged().collect { onShown(it) }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // A tap in the middle third shows or hides the controls; the rest of the screen
                // is left for scrolling.
                detectTapGestures { offset ->
                    val middle = offset.y > size.height / 3f && offset.y < size.height * 2 / 3f
                    if (middle) onToggleControls()
                }
            },
    ) {
        val screenWidth = constraints.maxWidth
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomInset)) {
            itemsIndexed(chapter.pages) { index, page ->
                val label = stringResource(R.string.reader_page_label, index + 1, chapter.pages.size)
                Box(modifier = Modifier.semantics { contentDescription = label }) { StripPage(page, screenWidth) }
            }
            item { end() }
        }
    }
}

/** One page at the screen width, with its final height before any pixel is decoded. */
@Composable
private fun StripPage(page: PageImage, screenWidth: Int) {
    val width = page.width
    val height = page.height
    val density = LocalDensity.current
    if (width == null || height == null) {
        Text(
            stringResource(R.string.reader_page_failed),
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    val displayHeight = with(density) { StripBands.displayHeight(width, height, screenWidth).toDp() }
    var bands by remember(page) { mutableStateOf<List<Bitmap>?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    LaunchedEffect(page) {
        try {
            bands = withContext(Dispatchers.IO) { decodeBands(page, width, height, screenWidth) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not only IOException: access can be lost, or the file swapped for a smaller one
            // after its header was read.
            Log.e("Kamayoq", "Decoding a page failed", e)
            failed = true
        }
    }
    // Bands of pages that left the screen are freed; the page decodes again if it comes back.
    DisposableEffect(page) {
        onDispose { bands?.forEach(Bitmap::recycle) }
    }
    Box(modifier = Modifier.fillMaxWidth().height(displayHeight), contentAlignment = Alignment.Center) {
        val decoded = bands
        when {
            failed -> Text(stringResource(R.string.reader_page_failed), style = MaterialTheme.typography.bodyMedium)
            decoded != null -> Column(modifier = Modifier.fillMaxSize()) {
                decoded.forEach { band ->
                    Image(
                        bitmap = band.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
        }
    }
}

/** Decodes a page shrunk to about the screen width, cut into bands that fit memory (StripBands). */
private fun decodeBands(page: PageImage, width: Int, height: Int, screenWidth: Int): List<Bitmap> {
    val sample = StripBands.sampleSize(width, screenWidth)
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    // Region decoding covers JPEG, PNG, WebP and HEIF; for other formats (GIF, AVIF) it gives no
    // decoder or fails, and the page decodes whole, still shrunk. They are rarely tall.
    val decoder = try {
        page.open().use { BitmapRegionDecoder.newInstance(it) }
    } catch (e: IOException) {
        Log.w("Kamayoq", "No region decoder for a page; decoding it whole", e)
        null
    }
    if (decoder == null) {
        val whole = page.open().use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Undecodable page")
        return listOf(whole)
    }
    try {
        return StripBands.bands(width, height, sample).map { band ->
            decoder.decodeRegion(Rect(0, band.first, width, band.last + 1), options)
                ?: throw IOException("Undecodable band $band")
        }
    } finally {
        decoder.recycle()
    }
}

@Composable
fun ReaderMessage(text: String, onBack: () -> Unit, notices: SnackbarHostState? = null) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
            Text(text, modifier = Modifier.padding(12.dp).announced(), style = MaterialTheme.typography.bodyLarge)
        }
        notices?.let { SnackbarHost(it, modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding()) }
    }
}

/**
 * Full screen, into the camera cutout, with the screen kept on, while a reader is shown (5.14).
 * System bars follow [systemBarsShown] so they return with the controls without recreating the
 * window effect on every toggle.
 */
@Composable
internal fun ImmersiveScreen(systemBarsShown: Boolean) {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as Activity).window
        val controller = WindowCompat.getInsetsController(window, view)
        val cutoutBefore = window.attributes.layoutInDisplayCutoutMode
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = cutoutBefore }
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(view, systemBarsShown) {
        val window = (view.context as Activity).window
        val controller = WindowCompat.getInsetsController(window, view)
        if (systemBarsShown) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
