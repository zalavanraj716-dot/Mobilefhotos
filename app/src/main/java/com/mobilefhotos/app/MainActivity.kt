package com.mobilefhotos.app

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.material3.LinearProgressIndicator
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
    NEWEST("Newest"), OLDEST("Oldest"), LARGEST("Largest"), SMALLEST("Smallest")
}

enum class MediaFilter(val label: String) {
    ALL("All"), VIDEOS("Videos"), PHOTOS("Photos")
}

class MainActivity : ComponentActivity() {
    private var server: PhotoServer? = null
    private val tvVolumeState = mutableStateOf(1.0f)
    private val volumeHudTs = mutableStateOf(0L)
    private val isVideoOpen = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svcIntent = Intent(this, CastServerService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent)
            else startService(svcIntent)
        } catch (_: Exception) {}
        server = CastServerService.getOrCreateServer(applicationContext)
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
}

fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    else "$m:${s.toString().padStart(2, '0')}"
}

@Composable
fun ControlModeToggle(controlMode: String, onToggle: (String) -> Unit) {
    val isTv = controlMode == "TV"
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x33888888))
            .border(1.dp, if (isTv) Color(0xFF34C759) else Color(0xFF0A84FF), RoundedCornerShape(50))
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (!isTv) Color(0xFF0A84FF) else Color.Transparent)
                .clickable { onToggle("PHONE") }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text("📱", fontSize = 13.sp)
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (isTv) Color(0xFF34C759) else Color.Transparent)
                .clickable { onToggle("TV") }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text("📺", fontSize = 13.sp)
        }
    }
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
    var showDirectSheet by remember { mutableStateOf(false) }
    val p2pHelper = remember { WifiDirectHelper(context) }
    DisposableEffect(Unit) { onDispose { p2pHelper.release() } }
    val p2pPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        p2pHelper.startDiscovery()
    }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var hasPerm by remember { mutableStateOf(checkPermission(context)) }
    var gridColumns by remember { mutableStateOf(3) }
    var controlMode by remember { mutableStateOf(server?.controlMode ?: "PHONE") }

    // Live TV playback status for Home screen & Viewer
    var tvPosMs by remember { mutableStateOf(server?.tvPosMs ?: 0L) }
    var tvDurMs by remember { mutableStateOf(server?.tvDurMs ?: 0L) }
    var tvPlaying by remember { mutableStateOf(server?.tvPlaying ?: false) }
    var activeCastUri by remember { mutableStateOf(server?.currentUri) }
    var activeCastIsVideo by remember { mutableStateOf(server?.isVideo ?: false) }

    LaunchedEffect(server) {
        while (true) {
            server?.let { s ->
                tvPosMs = s.tvPosMs
                tvDurMs = s.tvDurMs
                tvPlaying = s.tvPlaying
                activeCastUri = s.currentUri
                activeCastIsVideo = s.isVideo
            }
            delay(400)
        }
    }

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
                if (controlMode == "PHONE") server?.clearMedia()
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            showMenuSheet -> showMenuSheet = false
            openedAlbum != null -> openedAlbum = null
        }
    }

    Box(Modifier.fillMaxSize().background(bgColor)) {
        Column(Modifier.fillMaxSize()) {
            // Top Bar with Phone / TV Control Toggle
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (openedAlbum != null) {
                        Text(
                            "← ", color = textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { openedAlbum = null }.padding(end = 6.dp)
                        )
                    }
                    Column {
                        val title = when {
                            openedAlbum != null -> openedAlbum!!
                            currentTab == "Albums" -> "Albums"
                            currentTab == "Google" -> "Google Photos"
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (p2pHelper.isConnected.value) Color(0xFF34C759).copy(alpha = 0.2f) else accentColor.copy(alpha = 0.16f))
                            .border(1.dp, if (p2pHelper.isConnected.value) Color(0xFF34C759) else accentColor.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .clickable {
                                showDirectSheet = true
                                val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    arrayOf("android.permission.NEARBY_WIFI_DEVICES", "android.permission.ACCESS_FINE_LOCATION")
                                } else {
                                    arrayOf("android.permission.ACCESS_FINE_LOCATION")
                                }
                                p2pPermLauncher.launch(perms)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            if (p2pHelper.isConnected.value) "📡 TV OK" else "📡 Direct",
                            color = if (p2pHelper.isConnected.value) Color(0xFF34C759) else accentColor,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                    ControlModeToggle(controlMode) { mode ->
                        controlMode = mode
                        server?.controlMode = mode
                    }
                }
            }

            // Live "Now Playing on TV" Banner (shows exact TV video progress when phone is reopened)
            if (activeCastUri != null && activeCastIsVideo && selectedIndex == null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardBg)
                        .border(1.dp, Color(0xFF34C759).copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .clickable {
                            val idx = displayedMedia.indexOfFirst { it.uri == activeCastUri }
                            if (idx >= 0) {
                                selectedIndex = idx
                                isVideoOpen.value = true
                            }
                        }
                        .padding(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(
                            if (tvPlaying) "📺 TV par chalu che" else "📺 TV par pause che",
                            color = Color(0xFF34C759), fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            "${formatTime(tvPosMs)} / ${formatTime(tvDurMs)}",
                            color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val prog = if (tvDurMs > 0L) (tvPosMs.toFloat() / tvDurMs.toFloat()).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(
                        progress = prog,
                        color = Color(0xFF34C759),
                        trackColor = cardBorder,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
                    )
                }
            }

            if (currentTab == "Google") {
                GooglePhotosScreen(accentColor = accentColor, textPrimary = textPrimary)
            } else if (!hasPerm) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Gallery permission aapo", color = textPrimary)
                }
            } else if (currentTab == "Albums" && openedAlbum == null) {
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
                                .background(cardBg).clickable { openedAlbum = name }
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
                                        if (server?.currentUri != item.uri) {
                                            server?.setMedia(item)
                                        }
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

        if (selectedIndex == null) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
                    .clip(RoundedCornerShape(50)).background(pillBg)
                    .border(1.dp, cardBorder, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Pictures" to "🖼", "Albums" to "📁", "Google" to "☁️", "Menu" to "☰").forEach { (tab, icon) ->
                    val active = (tab == currentTab && !showMenuSheet) || (tab == "Menu" && showMenuSheet)
                    Column(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (active) pillActive else Color.Transparent)
                            .clickable {
                                if (tab == "Menu") showMenuSheet = !showMenuSheet
                                else { showMenuSheet = false; currentTab = tab; openedAlbum = null }
                            }
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(icon, fontSize = 16.sp)
                        Text(tab, color = if (active) accentColor else textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (showMenuSheet && selectedIndex == null) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)).clickable { showMenuSheet = false }) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp)
                        .clip(RoundedCornerShape(26.dp)).background(sheetBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(26.dp))
                        .clickable(enabled = false) {}.padding(20.dp)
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
                                    mediaFilter = filt; currentTab = "Pictures"; openedAlbum = null; showMenuSheet = false
                                }
                            ) {
                                Box(
                                    Modifier.size(52.dp).clip(CircleShape).background(if (sel) accentColor else iconCircleBg),
                                    contentAlignment = Alignment.Center
                                ) { Text(ico, color = if (sel) Color.White else textPrimary, fontSize = 20.sp) }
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
                                    .clickable { sortMode = mode; showMenuSheet = false }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(mode.label, color = if (sel) Color.White else textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        if (showDirectSheet && selectedIndex == null) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)).clickable { showDirectSheet = false }) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp)
                        .clip(RoundedCornerShape(26.dp)).background(sheetBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(26.dp))
                        .clickable(enabled = false) {}.padding(20.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("📡 Wi-Fi Direct (હોટસ્પોટ વગર)", color = textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("✕", color = textSecondary, fontSize = 18.sp, modifier = Modifier.clickable { showDirectSheet = false }.padding(4.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(p2pHelper.statusText.value, color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(12.dp))

                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(accentColor)
                                .clickable { p2pHelper.startDiscovery() }.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("🔄 Scan TV", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }

                        if (p2pHelper.isConnected.value) {
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFFE53935))
                                    .clickable { p2pHelper.disconnect() }.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("Disconnect", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                        } else {
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(iconCircleBg)
                                    .clickable { try { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) {} }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("📶 Wi-Fi Settings", color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }

                    if (p2pHelper.peers.value.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        p2pHelper.peers.value.take(5).forEach { dev ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(12.dp)).background(iconCircleBg)
                                    .clickable { p2pHelper.connectTo(dev) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                Arrangement.SpaceBetween, Alignment.CenterVertically
                            ) {
                                Text("📺 ${dev.deviceName.ifBlank { dev.deviceAddress }}", color = textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("Connect →", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                    if (server?.currentUri != curItem.uri) {
                        server?.setMedia(curItem)
                    }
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
                                                scale = newScale; offX += pan.x; offY += pan.y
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
                                controlMode = controlMode, tvPosMs = tvPosMs, tvDurMs = tvDurMs, tvPlaying = tvPlaying,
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
                                                if (scale > 1.1f) { scale = 1f; offX = 0f; offY = 0f }
                                                else {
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
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                            .clickable {
                                selectedIndex = null
                                isVideoOpen.value = false
                                if (controlMode == "PHONE") server?.clearMedia()
                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text("← Back", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            ControlModeToggle(controlMode) { mode ->
                                controlMode = mode
                                server?.controlMode = mode
                            }
                            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                                .clickable {
                                    tvRot = (tvRot + 90) % 360
                                    server?.setTransform(scale, 0f, 0f, tvRot)
                                }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text("↻", color = Color(0xFF64FFDA), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0x88000000))
                                .clickable {
                                    isLandscape = !isLandscape
                                    activity?.requestedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text(if (isLandscape) "Port" else "Land", color = Color.White, fontSize = 12.sp)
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
    uri: Uri, server: PhotoServer?, tvVolume: Float,
    controlMode: String, tvPosMs: Long, tvDurMs: Long, tvPlaying: Boolean,
    scale: Float, offX: Float, offY: Float,
    isActive: Boolean, showUi: Boolean, onToggleUi: () -> Unit, onVideoRatio: (Float) -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onPrev: () -> Unit, onNext: () -> Unit, onDoubleTapCenter: () -> Unit
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(true) }
    var posMs by remember { mutableStateOf(0L) }
    var durMs by remember { mutableStateOf(1L) }
    var isDragging by remember { mutableStateOf(false) }
    var dragPosMs by remember { mutableStateOf(0L) }
    var boxW by remember { mutableStateOf(1) }

    val isTvMode = controlMode == "TV"

    LaunchedEffect(tvPosMs, tvDurMs, tvPlaying, isDragging) {
        if (tvDurMs > 0L) durMs = tvDurMs
        if (!isDragging && tvPosMs >= 0L) posMs = tvPosMs
        isPlaying = tvPlaying
    }

    val effectivePos = if (isDragging && !isTvMode) dragPosMs else posMs
    val effectiveDur = durMs.coerceAtLeast(1L)
    val thumbReq = remember(uri) {
        ImageRequest.Builder(context)
            .data(uri)
            .decoderFactory(VideoFrameDecoder.Factory())
            .size(720)
            .crossfade(false)
            .build()
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { boxW = it.width.coerceAtLeast(1) }
            .pointerInput(uri, isTvMode) {
                detectTapGestures(
                    onTap = { onToggleUi() },
                    onDoubleTap = { tap ->
                        if (isTvMode) {
                            onDoubleTapCenter()
                        } else {
                            when {
                                tap.x < boxW * 0.32f -> {
                                    val np = (posMs - 10000L).coerceAtLeast(0L)
                                    posMs = np
                                    server?.setVideoState(isPlaying, tvVolume, np)
                                }
                                tap.x > boxW * 0.68f -> {
                                    val np = (posMs + 10000L).coerceAtMost(effectiveDur)
                                    posMs = np
                                    server?.setVideoState(isPlaying, tvVolume, np)
                                }
                                else -> onDoubleTapCenter()
                            }
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // Lightweight thumbnail instead of decoding 2GB video on phone
        AsyncImage(
            model = thumbReq,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = 0.55f
                    scaleX = if (isActive) scale else 1f
                    scaleY = if (isActive) scale else 1f
                    translationX = if (isActive) offX else 0f
                    translationY = if (isActive) offY else 0f
                }
        )

        if (showUi) {
            if (!isTvMode) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0x88000000))
                        .clickable { onPrev() }, contentAlignment = Alignment.Center) {
                        Text("⏮", color = Color.White, fontSize = 24.sp)
                    }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Color(0xAA000000))
                        .border(1.5.dp, Color(0xFF0A84FF), CircleShape)
                        .clickable {
                            isPlaying = !isPlaying
                            server?.setVideoState(isPlaying, tvVolume, posMs)
                        }, contentAlignment = Alignment.Center) {
                        Text(if (isPlaying) "⏸" else "▶", color = Color.White, fontSize = 32.sp)
                    }
                    Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0x88000000))
                        .clickable { onNext() }, contentAlignment = Alignment.Center) {
                        Text("⏭", color = Color.White, fontSize = 24.sp)
                    }
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000))))
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xBB1C1C1E))
                        .border(1.dp, if (isTvMode) Color(0xFF34C759) else Color(0xFF0A84FF), RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text(
                        if (isTvMode) {
                            if (isPlaying) "📺 TV Remote ON • Playing" else "📺 TV Remote ON • Paused"
                        } else {
                            if (isPlaying) "📱 Cast Mode • TV par chalu che" else "📱 Cast Mode • TV par pause che"
                        },
                        color = if (isTvMode) Color(0xFF34C759) else Color(0xFF64B5F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(formatTime(effectivePos), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(formatTime(effectiveDur), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Slider(
                    value = effectivePos.toFloat().coerceIn(0f, effectiveDur.toFloat()),
                    enabled = !isTvMode,
                    onValueChange = { v ->
                        if (!isDragging) { isDragging = true; onScrubbingChange(true) }
                        dragPosMs = v.toLong()
                    },
                    onValueChangeFinished = {
                        posMs = dragPosMs
                        isDragging = false
                        onScrubbingChange(false)
                        server?.setVideoState(isPlaying, tvVolume, posMs)
                    },
                    valueRange = 0f..effectiveDur.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = if (isTvMode) Color(0xFF34C759) else Color.White,
                        activeTrackColor = if (isTvMode) Color(0xFF34C759) else Color.White,
                        disabledThumbColor = Color(0xFF34C759),
                        disabledActiveTrackColor = Color(0xFF34C759),
                        inactiveTrackColor = Color(0x55FFFFFF)
                    )
                )
            }
        }
    }
}
