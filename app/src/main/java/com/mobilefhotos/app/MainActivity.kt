package com.mobilefhotos.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SortMode(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    LARGEST("Largest"),
    SMALLEST("Smallest")
}

enum class MediaFilter(val label: String) {
    ALL("All"),
    VIDEOS("Videos"),
    PHOTOS("Photos")
}

class MainActivity : ComponentActivity() {
    private var server: PhotoServer? = null
    private var controlServer: ControlServer? = null
    private val tvVolumeState = mutableStateOf(1.0f)
    private val volumeHudTs = mutableStateOf(0L)
    private val isVideoOpen = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = PhotoServer(applicationContext, 8080).apply { try { start() } catch (_: Exception) {} }
        controlServer = server?.let { ControlServer(it, 8081).apply { try { start() } catch (_: Exception) {} } }
        setContent { MobilefhotosApp(server, tvVolumeState, volumeHudTs, isVideoOpen) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isVideoOpen.value && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            val delta = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 0.1f else -0.1f
            val newVol = ((tvVolumeState.value + delta) * 10f).toInt().coerceIn(0, 10) / 10f
            tvVolumeState.value = newVol
            volumeHudTs.value = System.currentTimeMillis()
            server?.let { s -> s.setVideoState(s.isPlaying, newVol) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() { super.onDestroy(); controlServer?.stop(); server?.stop() }
}

fun formatTime(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return "${totalSec / 60}:${(totalSec % 60).toString().padStart(2, '0')}"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MobilefhotosApp(
    server: PhotoServer?,
    tvVolumeState: MutableState<Float>,
    volumeHudTs: MutableState<Long>,
    isVideoOpen: MutableState<Boolean>
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val isDark = isSystemInDarkTheme()

    val bgColor = if (isDark) Color(0xFF000000) else Color(0xFFF5F6FA)
    val cardBg = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
    val sheetBg = if (isDark) Color(0xFF222226) else Color(0xFFFFFFFF)
    val cardBorder = if (isDark) Color(0x28FFFFFF) else Color(0x1A000000)
    val textPrimary = if (isDark) Color(0xFFF5F6FA) else Color(0xFF12141A)
    val textSecondary = if (isDark) Color(0xFF9AA0B4) else Color(0xFF5F667A)
    val accentColor = if (isDark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    val pillBg = if (isDark) Color(0xE6252529) else Color(0xF2FFFFFF)
    val pillActive = if (isDark) Color(0xFF3A3A40) else Color(0xFFE5ECFF)
    val iconCircleBg = if (isDark) Color(0xFF333338) else Color(0xFFEDEFF5)

    val imageLoader = remember {
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.30).build() }
            .crossfade(false)
            .build()
    }

    var allMedia by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var currentTab by remember { mutableStateOf("Pictures") }
    var openedAlbum by remember { mutableStateOf<String?>(null) }
    var mediaFilter by remember { mutableStateOf(MediaFilter.ALL) }
    var sortMode by remember { mutableStateOf(SortMode.NEWEST) }
    var showMenuSheet by remember { mutableStateOf(false) }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var hasPerm by remember { mutableStateOf(checkPermission(context)) }
    var gridColumns by remember { mutableStateOf(3) }
    val ip = remember { getLocalIpAddress() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasPerm = res.values.all { it }
        if (hasPerm) allMedia = loadAllMedia(context)
    }

    LaunchedEffect(hasPerm) {
        if (hasPerm) {
            allMedia = withContext(Dispatchers.IO) { loadAllMedia(context) }
        } else {
            launcher.launch(requiredPermissions())
        }
    }

    val displayedMedia = remember(allMedia, openedAlbum, mediaFilter, sortMode) {
        var list = allMedia
        if (openedAlbum != null && openedAlbum != "Recent") {
            list = list.filter { it.folder == openedAlbum }
        }
        list = when (mediaFilter) {
            MediaFilter.ALL -> list
            MediaFilter.VIDEOS -> list.filter { it.isVideo }
            MediaFilter.PHOTOS -> list.filter { !it.isVideo }
        }
        when (sortMode) {
            SortMode.NEWEST -> list.sortedByDescending { it.dateAdded }
            SortMode.OLDEST -> list.sortedBy { it.dateAdded }
            SortMode.LARGEST -> list.sortedByDescending { it.size }
            SortMode.SMALLEST -> list.sortedBy { it.size }
        }
    }

    val albumList = remember(allMedia) {
        val grouped = allMedia.groupBy { it.folder }
        val list = mutableListOf<Pair<String, List<MediaItem>>>()
        if (allMedia.isNotEmpty()) list.add("Recent" to allMedia)
        grouped.entries.sortedByDescending { it.value.size }.forEach { list.add(it.key to it.value) }
        list
    }

    BackHandler(enabled = selectedIndex != null || showMenuSheet || openedAlbum != null) {
        when {
            selectedIndex != null -> {
                selectedIndex = null
                isVideoOpen.value = false
                server?.clearMedia()
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            showMenuSheet -> showMenuSheet = false
            openedAlbum != null -> openedAlbum = null
        }
    }

    Box(Modifier.fillMaxSize().background(bgColor)) {
        Column(Modifier.fillMaxSize()) {
            // Top Bar
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (openedAlbum != null) {
                        Text(
                            "← ",
                            color = textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { openedAlbum = null }.padding(end = 6.dp)
                        )
                    }
                    Column {
                        val title = when {
                            openedAlbum != null -> openedAlbum!!
                            currentTab == "Albums" -> "Albums"
                            mediaFilter == MediaFilter.VIDEOS -> "Videos"
                            mediaFilter == MediaFilter.PHOTOS -> "Photos"
                            else -> "Pictures"
                        }
                        Text(title, color = textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        val sub = if (currentTab == "Albums" && openedAlbum == null) {
                            "${albumList.size} albums"
                        } else {
                            "${displayedMedia.size} items • ${sortMode.label}"
                        }
                        Text(sub, color = textSecondary, fontSize = 12.sp)
                    }
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(accentColor.copy(alpha = 0.16f))
                        .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text("TV • $ip", color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!hasPerm) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Gallery permission aapo", color = textPrimary)
                }
            } else if (currentTab == "Albums" && openedAlbum == null) {
                // Samsung-style 3-column Albums Grid
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(albumList, key = { it.first }) { (name, itemsInAlbum) ->
                        val cover = itemsInAlbum.firstOrNull()
                        val req = remember(cover?.uri) {
                            ImageRequest.Builder(context).data(cover?.uri).size(260).crossfade(false).build()
                        }
                        Box(
                            Modifier.aspectRatio(0.88f).clip(RoundedCornerShape(16.dp))
                                .background(cardBg)
                                .clickable { openedAlbum = name }
                        ) {
                            if (cover != null) {
                                AsyncImage(
                                    model = req, imageLoader = imageLoader, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                                )
                            }
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB000000)), startY = 120f)
                                )
                            )
                            Column(
                                Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${itemsInAlbum.size}", color = Color(0xCCFFFFFF), fontSize = 11.sp)
                            }
                        }
                    }
                }
            } else {
                // Pictures / Opened Album Grid with Pinch-to-Zoom Columns
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var cumulativeZoom = 1f
                            do {
                                val event = awaitPointerEvent()
                                val pointers = event.changes.count { it.pressed }
                                if (pointers >= 2) {
                                    cumulativeZoom *= event.calculateZoom()
                                    if (cumulativeZoom > 1.22f && gridColumns > 2) {
                                        gridColumns -= 1; cumulativeZoom = 1f
                                    } else if (cumulativeZoom < 0.80f && gridColumns < 5) {
                                        gridColumns += 1; cumulativeZoom = 1f
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(gridColumns),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (gridColumns >= 4) 2.dp else 4.dp),
                        verticalArrangement = Arrangement.spacedBy(if (gridColumns >= 4) 2.dp else 4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(displayedMedia, key = { _, item -> item.uri.toString() }) { idx, item ->
                            val thumbReq = remember(item.uri) {
                                ImageRequest.Builder(context).data(item.uri).size(260).crossfade(false).build()
                            }
                            Box(
                                Modifier.aspectRatio(1f)
                                    .clip(RoundedCornerShape(if (gridColumns >= 4) 4.dp else 8.dp))
                                    .background(cardBg)
                                    .clickable {
                                        selectedIndex = idx
                                        isVideoOpen.value = item.isVideo
                                        server?.setMedia(item)
                                    }
                            ) {
                                AsyncImage(
                                    model = thumbReq, imageLoader = imageLoader, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                                )
                                if (item.isVideo) {
                                    Box(
                                        Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                            .clip(RoundedCornerShape(6.dp)).background(Color(0xB3000000))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text("▶", color = Color.White, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Bottom Navigation Pill (Pictures | Albums | Menu)
        if (selectedIndex == null) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(pillBg)
                    .border(1.dp, cardBorder, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Pictures" to "🖼", "Albums" to "📁", "Menu" to "☰").forEach { (tab, icon) ->
                    val active = (tab == currentTab && !showMenuSheet) || (tab == "Menu" && showMenuSheet)
                    Column(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (active) pillActive else Color.Transparent)
                            .clickable {
                                if (tab == "Menu") {
                                    showMenuSheet = !showMenuSheet
                                } else {
                                    showMenuSheet = false
                                    currentTab = tab
                                    openedAlbum = null
                                }
                            }
                            .padding(horizontal = 22.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(icon, fontSize = 16.sp)
                        Text(tab, color = if (active) accentColor else textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Menu Bottom Sheet (Videos, Photos, Recent, Sort by Date & Size)
        if (showMenuSheet && selectedIndex == null) {
            Box(
                Modifier.fillMaxSize().background(Color(0x88000000))
                    .clickable { showMenuSheet = false }
            ) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(14.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(sheetBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(26.dp))
                        .clickable(enabled = false) {}
                        .padding(20.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                        listOf(
                            Triple("Videos", "▶", MediaFilter.VIDEOS),
                            Triple("Photos", "🖼", MediaFilter.PHOTOS),
                            Triple("Recent", "🕒", MediaFilter.ALL)
                        ).forEach { (label, ico, filt) ->
                            val sel = mediaFilter == filt
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    mediaFilter = filt
                                    currentTab = "Pictures"
                                    openedAlbum = null
                                    showMenuSheet = false
                                }
                            ) {
                                Box(
                                    Modifier.size(52.dp).clip(CircleShape)
                                        .background(if (sel) accentColor else iconCircleBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(ico, color = if (sel) Color.White else textPrimary, fontSize = 20.sp)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(label, color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    Text("Sort by (Date & Size)", color = textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))

                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        SortMode.values().forEach { mode ->
                            val sel = sortMode == mode
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) accentColor else iconCircleBg)
                                    .clickable {
                                        sortMode = mode
                                        showMenuSheet = false
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    mode.label,
                                    color = if (sel) Color.White else textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
        selectedIndex?.let { start ->
            val pager = rememberPagerState(initialPage = start) { displayedMedia.size }
            var scale by remember { mutableStateOf(1f) }
            var offX by remember { mutableStateOf(0f) }
            var offY by remember { mutableStateOf(0f) }
            var isLandscape by remember { mutableStateOf(false) }
            var tvRot by remember { mutableStateOf(0) }
            var showUi by remember { mutableStateOf(true) }
            var showVolHud by remember { mutableStateOf(false) }
            var isScrubbing by remember { mutableStateOf(false) }

            LaunchedEffect(server, displayedMedia) {
                var handledCmdTs = server?.remoteCmdTs ?: 0L
                while (true) {
                    val ts = server?.remoteCmdTs ?: 0L
                    if (ts != 0L && ts != handledCmdTs) {
                        handledCmdTs = ts
                        when (server?.remoteCmd) {
                            "next" -> if (pager.currentPage < displayedMedia.lastIndex) {
                                scope.launch { pager.scrollToPage(pager.currentPage + 1) }
                            }
                            "prev" -> if (pager.currentPage > 0) {
                                scope.launch { pager.scrollToPage(pager.currentPage - 1) }
                            }
                        }
                    }
                    delay(120)
                }
            }

            LaunchedEffect(volumeHudTs.value) {
                if (volumeHudTs.value > 0L) {
                    showVolHud = true
                    delay(1500)
                    showVolHud = false
                }
            }

            LaunchedEffect(pager.currentPage) {
                if (displayedMedia.isNotEmpty()) {
                    val curItem = displayedMedia[pager.currentPage]
                    isVideoOpen.value = curItem.isVideo
                    scale = 1f; offX = 0f; offY = 0f; tvRot = 0; isScrubbing = false
                    server?.setMedia(curItem)
                }
            }

            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(
                    state = pager,
                    userScrollEnabled = scale <= 1.02f && !isScrubbing,
                    modifier = Modifier.fillMaxSize()
                ) { p ->
                    val item = displayedMedia[p]
                    var boxSize by remember { mutableStateOf(IntSize.Zero) }
                    var mediaRatio by remember { mutableStateOf(1f) }

                    fun clampAndSync() {
                        val bw = boxSize.width.toFloat().coerceAtLeast(1f)
                        val bh = boxSize.height.toFloat().coerceAtLeast(1f)
                        val boxRatio = bw / bh
                        val dispW = if (mediaRatio > boxRatio) bw else bh * mediaRatio
                        val dispH = if (mediaRatio > boxRatio) bw / mediaRatio else bh
                        val maxX = ((dispW * scale - bw) / 2f).coerceAtLeast(0f)
                        val maxY = ((dispH * scale - bh) / 2f).coerceAtLeast(0f)
                        offX = if (maxX > 0f) offX.coerceIn(-maxX, maxX) else 0f
                        offY = if (maxY > 0f) offY.coerceIn(-maxY, maxY) else 0f
                        val normX = if (maxX > 0f) (offX / maxX).coerceIn(-1f, 1f) else 0f
                        val normY = if (maxY > 0f) (offY / maxY).coerceIn(-1f, 1f) else 0f
                        server?.setTransform(scale, normX, normY, tvRot)
                    }

                    Box(
                        Modifier.fillMaxSize().clipToBounds().onSizeChanged { boxSize = it }
                            .pointerInput(p) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    do {
                                        val event = awaitPointerEvent()
                                        val pointers = event.changes.count { it.pressed }
                                        val zoom = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        if ((pointers >= 2 || scale > 1.02f) && !isScrubbing) {
                                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                                            if (newScale > 1.02f) {
                                                scale = newScale
                                                offX += pan.x
                                                offY += pan.y
                                            } else {
                                                scale = 1f; offX = 0f; offY = 0f
                                            }
                                            clampAndSync()
                                            event.changes.forEach { it.consume() }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.isVideo) {
                            VideoPlayerSynced(
                                uri = item.uri, server = server, tvVolume = tvVolumeState.value,
                                scale = scale, offX = offX, offY = offY,
                                isActive = p == pager.currentPage, showUi = showUi,
                                onToggleUi = { showUi = !showUi },
                                onVideoRatio = { r -> mediaRatio = r },
                                onScrubbingChange = { s -> isScrubbing = s },
                                onPrev = { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                                onNext = { if (pager.currentPage < displayedMedia.lastIndex) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                                onDoubleTapCenter = {
                                    if (scale > 1.1f) { scale = 1f; offX = 0f; offY = 0f } else { scale = 2.5f }
                                    clampAndSync()
                                }
                            )
                        } else {
                            val req = remember(item.uri) {
                                ImageRequest.Builder(context).data(item.uri).size(Size.ORIGINAL).build()
                            }
                            AsyncImage(
                                model = req, contentDescription = null, contentScale = ContentScale.Fit,
                                onSuccess = { state ->
                                    val d = state.result.drawable
                                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                        mediaRatio = d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat()
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                                    .pointerInput(p) {
                                        detectTapGestures(
                                            onTap = { showUi = !showUi },
                                            onDoubleTap = { tap ->
                                                if (scale > 1.1f) {
                                                    scale = 1f; offX = 0f; offY = 0f
                                                } else {
                                                    scale = 2.6f
                                                    offX = ((boxSize.width / 2f) - tap.x) * 1.4f
                                                    offY = ((boxSize.height / 2f) - tap.y) * 1.4f
                                                }
                                                clampAndSync()
                                            }
                                        )
                                    }
                                    .graphicsLayer {
                                        scaleX = if (p == pager.currentPage) scale else 1f
                                        scaleY = if (p == pager.currentPage) scale else 1f
                                        translationX = if (p == pager.currentPage) offX else 0f
                                        translationY = if (p == pager.currentPage) offY else 0f
                                    }
                            )
                        }
                    }
                }

                if (showVolHud) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 72.dp).clip(RoundedCornerShape(50))
                        .background(Color(0xCC000000)).border(1.dp, Color(0xFF0A84FF), RoundedCornerShape(50))
                        .padding(horizontal = 20.dp, vertical = 8.dp)) {
                        val pct = (tvVolumeState.value * 100).toInt()
                        Text(if (pct == 0) "🔇 TV Volume: 0%" else "🔊 TV Volume: $pct%",
                            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }

                if (showUi) {
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp), Arrangement.SpaceBetween) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                            .clickable {
                                selectedIndex = null
                                isVideoOpen.value = false
                                server?.clearMedia()
                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text("← Back", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (scale > 1.05f) {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                                    .clickable { scale = 1f; offX = 0f; offY = 0f; server?.setTransform(1f, 0f, 0f, tvRot) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text("Reset", color = Color(0xFFFF8A80), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                                .clickable {
                                    tvRot = (tvRot + 90) % 360
                                    server?.setTransform(scale, 0f, 0f, tvRot)
                                }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("↻ TV", color = Color(0xFF64FFDA), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                                .clickable {
                                    isLandscape = !isLandscape
                                    activity?.requestedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(if (isLandscape) "Portrait" else "Landscape", color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VideoPlayerSynced(
    uri: Uri, server: PhotoServer?, tvVolume: Float, scale: Float, offX: Float, offY: Float,
    isActive: Boolean, showUi: Boolean, onToggleUi: () -> Unit, onVideoRatio: (Float) -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onPrev: () -> Unit, onNext: () -> Unit, onDoubleTapCenter: () -> Unit
) {
    val context = LocalContext.current
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var posMs by remember { mutableStateOf(0) }
    var durMs by remember { mutableStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }
    var dragPosMs by remember { mutableStateOf(0) }
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var boxW by remember { mutableStateOf(1) }

    val retriever = remember(uri) {
        MediaMetadataRetriever().apply {
            try { setDataSource(context, uri) } catch (_: Exception) {}
        }
    }
    DisposableEffect(uri) {
        onDispose { try { retriever.release() } catch (_: Exception) {} }
    }

    LaunchedEffect(isDragging, dragPosMs / 350) {
        if (isDragging) {
            val frame = withContext(Dispatchers.IO) {
                try {
                    retriever.getFrameAtTime(dragPosMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (_: Exception) { null }
            }
            if (frame != null) previewBmp = frame
        }
    }

    LaunchedEffect(isActive) {
        if (!isActive) videoViewRef?.pause()
        while (isActive) {
            videoViewRef?.let { vv ->
                if (vv.duration > 0) durMs = vv.duration
                if (!isDragging) posMs = vv.currentPosition
                val srvPlaying = server?.isPlaying ?: isPlaying
                if (srvPlaying != isPlaying) {
                    isPlaying = srvPlaying
                    if (isPlaying) vv.start() else vv.pause()
                }
            }
            delay(200)
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { boxW = it.width.coerceAtLeast(1) }
        .pointerInput(uri) {
            detectTapGestures(
                onTap = { onToggleUi() },
                onDoubleTap = { tap ->
                    when {
                        tap.x < boxW * 0.32f -> {
                            val np = (posMs - 10000).coerceAtLeast(0)
                            posMs = np
                            videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, tvVolume, np.toLong())
                        }
                        tap.x > boxW * 0.68f -> {
                            val np = (posMs + 10000).coerceAtMost(durMs)
                            posMs = np
                            videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, tvVolume, np.toLong())
                        }
                        else -> onDoubleTapCenter()
                    }
                }
            )
        }) {
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(uri)
                    setOnPreparedListener { mp ->
                        mp.isLooping = true
                        mp.setVolume(0f, 0f)
                        if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                            onVideoRatio(mp.videoWidth.toFloat() / mp.videoHeight.toFloat())
                        }
                        durMs = mp.duration.coerceAtLeast(1)
                        start()
                    }
                    videoViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = if (isActive) scale else 1f
                scaleY = if (isActive) scale else 1f
                translationX = if (isActive) offX else 0f
                translationY = if (isActive) offY else 0f
            }
        )

        if (showUi) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0x55000000))
                    .clickable { onPrev() }, contentAlignment = Alignment.Center) {
                    Text("⏮", color = Color.White, fontSize = 24.sp)
                }
                Box(Modifier.size(68.dp).clip(CircleShape).background(Color(0x77000000))
                    .clickable {
                        isPlaying = !isPlaying
                        if (isPlaying) videoViewRef?.start() else videoViewRef?.pause()
                        server?.setVideoState(isPlaying, tvVolume, posMs.toLong())
                    }, contentAlignment = Alignment.Center) {
                    Text(if (isPlaying) "⏸" else "▶", color = Color.White, fontSize = 30.sp)
                }
                Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0x55000000))
                    .clickable { onNext() }, contentAlignment = Alignment.Center) {
                    Text("⏭", color = Color.White, fontSize = 24.sp)
                }
            }

            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                if (isDragging) {
                    Box(
                        Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xE6111111))
                            .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                            .padding(6.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            previewBmp?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(), contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.width(150.dp).height(92.dp).clip(RoundedCornerShape(10.dp))
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("${formatTime(dragPosMs)} / ${formatTime(durMs)}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                val displayPos = if (isDragging) dragPosMs else posMs
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(formatTime(displayPos), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(formatTime(durMs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Slider(
                    value = displayPos.toFloat().coerceIn(0f, durMs.toFloat()),
                    onValueChange = { v ->
                        if (!isDragging) { isDragging = true; onScrubbingChange(true) }
                        dragPosMs = v.toInt()
                    },
                    onValueChangeFinished = {
                        posMs = dragPosMs
                        isDragging = false
                        onScrubbingChange(false)
                        videoViewRef?.seekTo(posMs)
                        server?.setVideoState(isPlaying, tvVolume, posMs.toLong())
                    },
                    valueRange = 0f..durMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x55FFFFFF)
                    )
                )
            }
        }
    }
}
