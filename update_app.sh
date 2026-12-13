#!/bin/bash
mkdir -p app/src/main/java/com/mobilefhotos/app
mkdir -p .github/workflows

# 1. app/build.gradle.kts (Version 1.1)
cat << 'INNER' > app/build.gradle.kts
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mobilefhotos.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mobilefhotos.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
}
INNER

# 2. PhotoServer.kt (Live TV Web Viewer + API)
cat << 'INNER' > app/src/main/java/com/mobilefhotos/app/PhotoServer.kt
package com.mobilefhotos.app

import android.content.Context
import android.net.Uri
import fi.iki.elonen.NanoHTTPD

class PhotoServer(private val context: Context, port: Int = 8080) : NanoHTTPD(port) {
    @Volatile
    var currentPhotoUri: Uri? = null
    @Volatile
    var photoTimestamp: Long = 0L

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/" -> {
                val html = """
                    <!DOCTYPE html>
                    <html>
                    <head>
                        <meta name="viewport" content="width=device-width, initial-scale=1.0">
                        <title>Mobilefhotos TV</title>
                        <style>
                            body { margin: 0; background: #000; display: flex; justify-content: center; align-items: center; height: 100vh; overflow: hidden; font-family: sans-serif; color: #fff; }
                            img { max-width: 100vw; max-height: 100vh; object-fit: contain; display: none; }
                            #msg { font-size: 24px; color: #64FFDA; }
                        </style>
                    </head>
                    <body>
                        <div id="msg">Phone ma koi photo open karo...</div>
                        <img id="photo" />
                        <script>
                            let lastTs = 0;
                            setInterval(async () => {
                                try {
                                    const res = await fetch('/status');
                                    const data = await res.json();
                                    if (data.hasPhoto && data.timestamp !== lastTs) {
                                        lastTs = data.timestamp;
                                        const img = document.getElementById('photo');
                                        img.src = '/current.jpg?t=' + lastTs;
                                        img.style.display = 'block';
                                        document.getElementById('msg').style.display = 'none';
                                    }
                                } catch (e) {}
                            }, 500);
                        </script>
                    </body>
                    </html>
                """.trimIndent()
                newFixedLengthResponse(Response.Status.OK, "text/html", html)
            }
            "/status" -> {
                val json = """{"timestamp":$photoTimestamp,"hasPhoto":${currentPhotoUri != null}}"""
                newFixedLengthResponse(Response.Status.OK, "application/json", json)
            }
            "/current.jpg" -> {
                val uri = currentPhotoUri ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No photo")
                try {
                    val inputStream = context.contentResolver.openInputStream(uri)
                        ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Stream error")
                    newChunkedResponse(Response.Status.OK, "image/jpeg", inputStream)
                } catch (e: Exception) {
                    newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, e.message)
                }
            }
            else -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Mobilefhotos Server Active")
        }
    }
}
INNER

# 3. MainActivity.kt (Swipe Gallery + Auto TV Sync + Update Button)
cat << 'INNER' > app/src/main/java/com/mobilefhotos/app/MainActivity.kt
package com.mobilefhotos.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    private var server: PhotoServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = PhotoServer(applicationContext, 8080)
        try {
            server?.start()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        setContent {
            MobilefhotosApp(server)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.stop()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MobilefhotosApp(server: PhotoServer?) {
    val context = LocalContext.current
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    var hasPermission by remember { mutableStateOf(checkPermission(context)) }
    val ipAddress = remember { getLocalIpAddress() }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) {
            photos = loadGalleryPhotos(context)
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            photos = loadGalleryPhotos(context)
        } else {
            val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            launcher.launch(perm)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0F))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Frosted Glass Header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x33FFFFFF), Color(0x14FFFFFF))
                        )
                    )
                    .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp))
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mobilefhotos v1.1",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "TV IP: http://$ipAddress:8080",
                            color = Color(0xFF64FFDA),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x3364FFDA))
                            .border(1.dp, Color(0x8864FFDA), RoundedCornerShape(12.dp))
                            .clickable {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/zalavanraj716-dot/Mobilefhotos/releases")
                                )
                                context.startActivity(intent)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text("Update", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Photo Grid
            if (hasPermission) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(photos) { index, uri ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    selectedIndex = index
                                    server?.currentPhotoUri = uri
                                    server?.photoTimestamp = System.currentTimeMillis()
                                }
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Gallery permission aapo", color = Color.White)
                }
            }
        }

        // Fullscreen Swipeable Preview (Auto-Syncs to TV on Swipe)
        selectedIndex?.let { startIndex ->
            val pagerState = rememberPagerState(initialPage = startIndex) { photos.size }

            LaunchedEffect(pagerState.currentPage) {
                if (photos.isNotEmpty()) {
                    server?.currentPhotoUri = photos[pagerState.currentPage]
                    server?.photoTimestamp = System.currentTimeMillis()
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF5000000))
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = photos[page],
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(12.dp)
                        )
                    }
                }

                // Close Button
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(20.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x55FFFFFF))
                        .clickable { selectedIndex = null }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("Bandh", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }

                // Bottom Status Pill
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x33FFFFFF))
                        .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(50))
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text("TV par Live • Swipe karo photo badalva", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

fun checkPermission(context: Context): Boolean {
    val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
}

fun loadGalleryPhotos(context: Context): List<Uri> {
    val list = mutableListOf<Uri>()
    val projection = arrayOf(MediaStore.Images.Media._ID)
    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        projection,
        null,
        null,
        sortOrder
    )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            list.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id))
        }
    }
    return list
}

fun getLocalIpAddress(): String {
    try {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        for (intf in interfaces) {
            val addrs = intf.inetAddresses
            for (addr in addrs) {
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    val ip = addr.hostAddress ?: ""
                    if (ip.startsWith("192.168.")) return ip
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return "192.168.43.1"
}
INNER

# 4. GitHub Actions Workflow (Auto Build + Auto Release APK)
cat << 'INNER' > .github/workflows/build.yml
name: Build Mobilefhotos APK

on:
  push:
    branches: [ "main", "master" ]
  workflow_dispatch:

permissions:
  contents: write

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout code
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'

      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v3
        with:
          gradle-version: '8.4'

      - name: Build Debug APK
        run: gradle assembleDebug

      - name: Upload APK Artifact
        uses: actions/upload-artifact@v4
        with:
          name: Mobilefhotos-debug
          path: app/build/outputs/apk/debug/app-debug.apk

      - name: Publish GitHub Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: latest
          name: Mobilefhotos Latest APK
          files: app/build/outputs/apk/debug/app-debug.apk
INNER

echo "✅ Update files ready thai gai che!"
