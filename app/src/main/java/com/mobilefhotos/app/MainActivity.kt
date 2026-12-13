package com.mobilefhotos.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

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
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var hasPerm by remember { mutableStateOf(checkPermission(context)) }
    val ip = remember { getLocalIpAddress() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        hasPerm = ok; if (ok) photos = loadGalleryPhotos(context)
    }

    LaunchedEffect(hasPerm) {
        if (hasPerm) photos = loadGalleryPhotos(context)
        else launcher.launch(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0F))) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF))))
                .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp)).padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mobilefhotos v1.2", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("TV IP: http://$ip:8080", color = Color(0xFF64FFDA), fontSize = 13.sp)
                    }
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x3364FFDA))
                        .border(1.dp, Color(0x8864FFDA), RoundedCornerShape(12.dp))
                        .clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/zalavanraj716-dot/Mobilefhotos/releases"))) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Update", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (hasPerm) {
                LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(photos) { idx, uri ->
                        AsyncImage(model = uri, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable {
                                selectedIndex = idx
                                server?.setPhoto(uri)
                            })
                    }
                }
            } else Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Gallery permission aapo", color = Color.White) }
        }

        selectedIndex?.let { start ->
            val pager = rememberPagerState(initialPage = start) { photos.size }
            var scale by remember { mutableStateOf(1f) }
            var pivotX by remember { mutableStateOf(0.5f) }
            var pivotY by remember { mutableStateOf(0.5f) }
            val animScale by animateFloatAsState(targetValue = scale, label = "zoom")

            LaunchedEffect(pager.currentPage) {
                if (photos.isNotEmpty()) {
                    scale = 1f; pivotX = 0.5f; pivotY = 0.5f
                    server?.setPhoto(photos[pager.currentPage])
                }
            }

            Box(Modifier.fillMaxSize().background(Color(0xF5000000))) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { p ->
                    var boxSize by remember { mutableStateOf(IntSize.Zero) }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .onSizeChanged { boxSize = it }
                            .pointerInput(p) {
                                detectTapGestures(
                                    onDoubleTap = { offset ->
                                        if (scale > 1f) {
                                            scale = 1f; pivotX = 0.5f; pivotY = 0.5f
                                        } else {
                                            pivotX = if (boxSize.width > 0) (offset.x / boxSize.width).coerceIn(0f, 1f) else 0.5f
                                            pivotY = if (boxSize.height > 0) (offset.y / boxSize.height).coerceIn(0f, 1f) else 0.5f
                                            scale = 2.8f
                                        }
                                        server?.setZoom(scale, pivotX, pivotY)
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = photos[p],
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = if (p == pager.currentPage) animScale else 1f
                                    scaleY = if (p == pager.currentPage) animScale else 1f
                                    transformOrigin = TransformOrigin(pivotX, pivotY)
                                }
                        )
                    }
                }
                Box(Modifier.align(Alignment.TopEnd).padding(20.dp).clip(RoundedCornerShape(50)).background(Color(0x55FFFFFF))
                    .clickable { selectedIndex = null }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Bandh", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.align(Alignment.BottomCenter).padding(24.dp).clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(50)).padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Text(
                        if (scale > 1f) "Zoom Live on TV • Reset mate Double-Tap" else "TV par Live • Zoom mate Double-Tap",
                        color = Color.White, fontSize = 13.sp
                    )
                }
            }
        }
    }
}
