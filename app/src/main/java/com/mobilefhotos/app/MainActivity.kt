package com.mobilefhotos.app

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var server: PhotoServer? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = PhotoServer(applicationContext, 8080).apply { try { start() } catch (_: Exception) {} }
        setContent { MobilefhotosApp(server) }
    }
    override fun onDestroy() { super.onDestroy(); server?.stop() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MobilefhotosApp(server: PhotoServer?) {
    val context = LocalContext.current
    val activity = context as? Activity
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
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0F))) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF))))
                .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp)).padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mobilefhotos v3.0", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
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
                            selectedIndex = idx; server?.setMedia(item)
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

            LaunchedEffect(pager.currentPage) {
                if (filtered.isNotEmpty()) {
                    scale = 1f; offX = 0f; offY = 0f; tvRot = 0
                    server?.setMedia(filtered[pager.currentPage])
                }
            }

            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(state = pager, userScrollEnabled = scale <= 1.05f, modifier = Modifier.fillMaxSize()) { p ->
                    val item = filtered[p]
                    var boxSize by remember { mutableStateOf(IntSize.Zero) }

                    fun syncTv() {
                        val nx = if (boxSize.width > 0) offX / boxSize.width else 0f
                        val ny = if (boxSize.height > 0) offY / boxSize.height else 0f
                        server?.setTransform(scale, nx, ny, tvRot)
                    }

                    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { boxSize = it }
                        .pointerInput(p) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 5f)
                                if (newScale > 1.02f) {
                                    val maxX = (boxSize.width * (newScale - 1f)) / 2f
                                    val maxY = (boxSize.height * (newScale - 1f)) / 2f
                                    offX = (offX + pan.x).coerceIn(-maxX, maxX)
                                    offY = (offY + pan.y).coerceIn(-maxY, maxY)
                                } else {
                                    offX = 0f; offY = 0f
                                }
                                scale = newScale
                                syncTv()
                            }
                        }, contentAlignment = Alignment.Center) {

                        if (item.isVideo) {
                            VideoPlayerSynced(
                                uri = item.uri, server = server, scale = scale, offX = offX, offY = offY,
                                isActive = p == pager.currentPage, showUi = showUi,
                                onToggleUi = { showUi = !showUi },
                                onDoubleTapCenter = {
                                    if (scale > 1.1f) { scale = 1f; offX = 0f; offY = 0f } else { scale = 2.5f }
                                    syncTv()
                                }
                            )
                        } else {
                            AsyncImage(
                                model = item.uri, contentDescription = null, contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                                    .pointerInput(p) {
                                        detectTapGestures(
                                            onTap = { showUi = !showUi },
                                            onDoubleTap = { tap ->
                                                if (scale > 1.1f) {
                                                    scale = 1f; offX = 0f; offY = 0f
                                                } else {
                                                    scale = 2.8f
                                                    offX = ((boxSize.width / 2f) - tap.x) * 1.5f
                                                    offY = ((boxSize.height / 2f) - tap.y) * 1.5f
                                                    val maxX = (boxSize.width * (scale - 1f)) / 2f
                                                    val maxY = (boxSize.height * (scale - 1f)) / 2f
                                                    offX = offX.coerceIn(-maxX, maxX)
                                                    offY = offY.coerceIn(-maxY, maxY)
                                                }
                                                syncTv()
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

                if (showUi) {
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp), Arrangement.SpaceBetween) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                            .clickable {
                                selectedIndex = null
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
    uri: Uri, server: PhotoServer?, scale: Float, offX: Float, offY: Float,
    isActive: Boolean, showUi: Boolean, onToggleUi: () -> Unit, onDoubleTapCenter: () -> Unit
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0) }
    var durMs by remember { mutableStateOf(1) }
    var boxW by remember { mutableStateOf(1) }

    LaunchedEffect(isActive, isPlaying) {
        while (isActive) {
            videoViewRef?.let { vv ->
                if (vv.duration > 0) durMs = vv.duration
                posMs = vv.currentPosition
            }
            delay(350)
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { boxW = it.width.coerceAtLeast(1) }
        .pointerInput(uri) {
            detectTapGestures(
                onTap = { onToggleUi() },
                onDoubleTap = { tap ->
                    when {
                        tap.x < boxW * 0.35f -> {
                            val np = (posMs - 10000).coerceAtLeast(0)
                            videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, isMuted, np.toLong())
                        }
                        tap.x > boxW * 0.65f -> {
                            val np = (posMs + 10000).coerceAtMost(durMs)
                            videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, isMuted, np.toLong())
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
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp)
                .clip(RoundedCornerShape(16.dp)).background(Color(0xBB000000)).padding(12.dp)) {
                Slider(
                    value = posMs.toFloat().coerceIn(0f, durMs.toFloat()),
                    onValueChange = { v ->
                        posMs = v.toInt()
                        videoViewRef?.seekTo(posMs)
                        server?.setVideoState(isPlaying, isMuted, posMs.toLong())
                    },
                    valueRange = 0f..durMs.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = Color(0xFF64FFDA), activeTrackColor = Color(0xFF64FFDA))
                )
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Text("⏪ 10s", color = Color.White, modifier = Modifier.clickable {
                        val np = (posMs - 10000).coerceAtLeast(0)
                        videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, isMuted, np.toLong())
                    }.padding(8.dp))
                    Text(if (isPlaying) "⏸ Pause" else "▶ Play", color = Color(0xFF64FFDA), fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            isPlaying = !isPlaying
                            if (isPlaying) videoViewRef?.start() else videoViewRef?.pause()
                            server?.setVideoState(isPlaying, isMuted, posMs.toLong())
                        }.padding(8.dp))
                    Text("10s ⏩", color = Color.White, modifier = Modifier.clickable {
                        val np = (posMs + 10000).coerceAtMost(durMs)
                        videoViewRef?.seekTo(np); server?.setVideoState(isPlaying, isMuted, np.toLong())
                    }.padding(8.dp))
                    Text(if (isMuted) "🔇 Mute" else "🔊 Sound", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            isMuted = !isMuted
                            server?.setVideoState(isPlaying, isMuted)
                        }.padding(8.dp))
                }
            }
        }
    }
}
