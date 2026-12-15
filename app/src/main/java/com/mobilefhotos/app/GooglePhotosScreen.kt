package com.mobilefhotos.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GooglePhotosScreen(accentColor: Color, textPrimary: Color) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    Column(Modifier.fillMaxSize().padding(bottom = 84.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(accentColor.copy(alpha = 0.15f))
                        .clickable { webViewRef?.goBack() }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) { Text("← Back", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(accentColor.copy(alpha = 0.15f))
                        .clickable { webViewRef?.reload() }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) { Text("↻ Reload", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
            }
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(accentColor.copy(alpha = 0.15f))
                    .clickable {
                        try {
                            val url = webViewRef?.url ?: "https://photos.google.com/"
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: Exception) {}
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) { Text("🌐 Chrome", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
        }

        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = progress / 100f,
                color = accentColor,
                modifier = Modifier.fillMaxWidth().height(3.dp)
            )
        }

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    val chromeUa = "Mozilla/5.0 (Linux; Android 14; SM-A156E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36"
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        userAgentString = chromeUa
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                        javaScriptCanOpenWindowsAutomatically = true
                    }
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url.toString()
                            return if (u.startsWith("http://") || u.startsWith("https://")) {
                                false
                            } else {
                                true
                            }
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            canGoBack = view.canGoBack()
                            CookieManager.getInstance().flush()
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    loadUrl("https://photos.google.com/")
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
