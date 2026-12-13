package com.mobilefhotos.app

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val imageLoader = remember {
        ImageLoader.Builder(context).components { add(VideoFrameDecoder.Factory()) }.build()
    }
    var allMedia by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf("All") }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var hasPerm by remember { mutableStateOf(checkPermission(context)) }
    val ip = remember { getLocalIpAddress() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasPerm = res.values.all { it }
        if (hasPerm) allMedia = loadAllMedia(context)
    }

    LaunchedEffect(hasPerm) {
        if (hasPerm) allMedia = loadAllMedia(context) else launcher.launch(requiredPermissions())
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

    Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0F))) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF))))
                .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp)).padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mobilefhotos v3.4", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("TV IP: $ip", color = Color(0xFF64FFDA), fontSize = 13.sp)
                    }
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x3364FFDA))
                        .border(1.dp, Color(0x8864FFDA), RoundedCornerShape(12.dp))
                        .clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/zalavanraj716-dot/Mobilefhotos/releases"))) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Update", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(folders) { folder ->
                    val active = folder == selectedFolder
                    Box(Modifier.clip(RoundedCornerShape(50))
                        .background(if (active) Color(0xFF64FFDA) else Color(0x22FFFFFF))
                        .clickable { selectedFolder = folder }
                        .padding(horizontal = 14.dp, vertical = 7.dp)) {
                        Text(folder, color = if (active) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            if (hasPerm) {
                LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(filtered) { idx, item ->
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable {
                            selectedIndex = idx
                            isVideoOpen.value = item.isVideo
                            server?.setMedia(item)
                        }) {
                            AsyncImage(model = item.uri, imageLoader = imageLoader, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (item.isVideo) {
                                Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xAA000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    Text("▶ Video", color = Color.White, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            } else Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Gallery permission aapo", color = Color.White) }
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
                    scale = 1f; offX = 0f; offY = 0f; tvRot = 0
                    server?.setMedia(curItem)
                }
            }

            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(state = pager, userScrollEnabled = scale <= 1.02f, modifier = Modifier.fillMaxSize()) { p ->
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

                    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { boxSize = it }
                        .pointerInput(p) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pointers = event.changes.count { it.pressed }
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    if (pointers >= 2 || scale > 1.02f) {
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
                        }, contentAlignment = Alignment.Center) {

                        if (item.isVideo) {
                            VideoPlayerSynced(
                                uri = item.uri, server = server, tvVolume = tvVolumeState.value,
                                scale = scale, offX = offX, offY = offY,
                                isActive = p == pager.currentPage, showUi = showUi,
                                onToggleUi = { showUi = !showUi },
                                onVideoRatio = { r -> mediaRatio = r },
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
                        .background(Color(0xCC000000)).border(1.dp, Color(0xFF64FFDA), RoundedCornerShape(50))
                        .padding(horizontal = 20.dp, vertical = 8.dp)) {
                        val pct = (tvVolumeState.value * 100).toInt()
                        Text(if (pct == 0) "🔇 TV Volume: 0%" else "🔊 TV Volume: $pct%",
                            color = Color(0xFF64FFDA), fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
    onPrev: () -> Unit, onNext: () -> Unit, onDoubleTapCenter: () -> Unit
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var posMs by remember { mutableStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    var durMs by remember { mutableStateOf(1) }
    var boxW by remember { mutableStateOf(1) }

    LaunchedEffect(isActive) {
        if (!isActive) videoViewRef?.pause()
        while (isActive) {
            videoViewRef?.let { vv ->
                if (vv.duration > 0) durMs = vv.duration
                if (!isDragging) posMs = vv.currentPosition
            }
            delay(300)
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
                            videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, tvVolume, np.toLong())
                        }
                        tap.x > boxW * 0.68f -> {
                            val np = (posMs + 10000).coerceAtMost(durMs)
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

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(formatTime(posMs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(formatTime(durMs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Slider(
                    value = posMs.toFloat().coerceIn(0f, durMs.toFloat()),
                    onValueChange = { v -> isDragging = true; posMs = v.toInt() },
                    onValueChangeFinished = {
                        isDragging = false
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
