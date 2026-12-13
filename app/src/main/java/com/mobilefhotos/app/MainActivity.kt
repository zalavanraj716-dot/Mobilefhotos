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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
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

class MainActivity : ComponentActivity() {
    private var server: PhotoServer? = null
    private val tvVolumeState = mutableStateOf(1.0f)
    private val volumeHudTs = mutableStateOf(0L)
    private val isVideoOpen = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = PhotoServer(applicationContext, 8080).apply { try { start() } catch (_: Exception) {} }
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

    override fun onDestroy() { super.onDestroy(); server?.stop() }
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

    val bgColor = if (isDark) Color(0xFF0B0C10) else Color(0xFFF5F6FA)
    val cardBg = if (isDark) Color(0xFF161822) else Color(0xFFFFFFFF)
    val cardBorder = if (isDark) Color(0x28FFFFFF) else Color(0x1A000000)
    val textPrimary = if (isDark) Color(0xFFF5F6FA) else Color(0xFF12141A)
    val textSecondary = if (isDark) Color(0xFF9AA0B4) else Color(0xFF5F667A)
    val accentColor = if (isDark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    val chipBg = if (isDark) Color(0xFF1D202C) else Color(0xFFE8ECF4)
    val ipPillBg = if (isDark) Color(0x220A84FF) else Color(0x18007AFF)

    val imageLoader = remember {
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.30).build() }
            .crossfade(false)
            .build()
    }

    var allMedia by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf("All") }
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

    val folders = remember(allMedia) { listOf("All") + allMedia.map { it.folder }.distinct() }
    val filtered = remember(allMedia, selectedFolder) {
        if (selectedFolder == "All") allMedia else allMedia.filter { it.folder == selectedFolder }
    }

    BackHandler(enabled = selectedIndex != null) {
        selectedIndex = null
        isVideoOpen.value = false
        server?.clearMedia()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    Box(Modifier.fillMaxSize().background(bgColor)) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .border(1.dp, cardBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column {
                        Text("Photos", color = textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("${filtered.size} items", color = textSecondary, fontSize = 12.sp)
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ipPillBg)
                            .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("TV • $ip", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(folders, key = { it }) { folder ->
                    val active = folder == selectedFolder
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) accentColor else chipBg)
                            .clickable { selectedFolder = folder }
                            .padding(horizontal = 15.dp, vertical = 8.dp)
                    ) {
                        Text(
                            folder,
                            color = if (active) Color.White else textPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            if (hasPerm) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var cumulativeZoom = 1f
                                do {
                                    val event = awaitPointerEvent()
                                    val pointers = event.changes.count { it.pressed }
                                    if (pointers >= 2) {
                                        cumulativeZoom *= event.calculateZoom()
                                        if (cumulativeZoom > 1.22f && gridColumns > 2) {
                                            gridColumns -= 1
                                            cumulativeZoom = 1f
                                        } else if (cumulativeZoom < 0.80f && gridColumns < 5) {
                                            gridColumns += 1
                                            cumulativeZoom = 1f
                                        }
                                        event.changes.forEach { it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(gridColumns),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (gridColumns >= 4) 3.dp else 6.dp),
                        verticalArrangement = Arrangement.spacedBy(if (gridColumns >= 4) 3.dp else 6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(filtered, key = { _, item -> item.uri.toString() }) { idx, item ->
                            val thumbReq = remember(item.uri) {
                                ImageRequest.Builder(context)
                                    .data(item.uri)
                                    .size(260)
                                    .crossfade(false)
                                    .build()
                            }
                            val corner = if (gridColumns >= 4) 6.dp else 12.dp
                            Box(
                                Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(corner))
                                    .background(chipBg)
                                    .clickable {
                                        selectedIndex = idx
                                        isVideoOpen.value = item.isVideo
                                        server?.setMedia(item)
                                    }
                            ) {
                                AsyncImage(
                                    model = thumbReq,
                                    imageLoader = imageLoader,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (item.isVideo) {
                                    Box(
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(5.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xB3000000))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text("▶", color = Color.White, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Gallery permission aapo", color = textPrimary)
                }
            }
        }
        selectedIndex?.let { start ->
            val pager = rememberPagerState(initialPage = start) { filtered.size }
            var scale by remember { mutableStateOf(1f) }
            var offX by remember { mutableStateOf(0f) }
            var offY by remember { mutableStateOf(0f) }
            var isLandscape by remember { mutableStateOf(false) }
            var tvRot by remember { mutableStateOf(0) }
            var showUi by remember { mutableStateOf(true) }
            var showVolHud by remember { mutableStateOf(false) }
            var isScrubbing by remember { mutableStateOf(false) }

            LaunchedEffect(volumeHudTs.value) {
                if (volumeHudTs.value > 0L) {
                    showVolHud = true
                    delay(1500)
                    showVolHud = false
                }
            }

            LaunchedEffect(pager.currentPage) {
                if (filtered.isNotEmpty()) {
                    val curItem = filtered[pager.currentPage]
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
                    val item = filtered[p]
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
                        Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .onSizeChanged { boxSize = it }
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
                                onNext = { if (pager.currentPage < filtered.lastIndex) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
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
            }
            delay(250)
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
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                if (isDragging) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE6111111))
                            .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                            .padding(6.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            previewBmp?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .width(150.dp)
                                        .height(92.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${formatTime(dragPosMs)} / ${formatTime(durMs)}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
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
                        if (!isDragging) {
                            isDragging = true
                            onScrubbingChange(true)
                        }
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
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color(0x55FFFFFF)
                    )
                )
            }
        }
    }
}
