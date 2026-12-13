package com.mobilefhotos.tv

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class TvActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var statusBox: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var ipInput: EditText
    private val handler = Handler(Looper.getMainLooper())
    private var currentIp = "192.168.43.1"
    private var isConnected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        currentIp = getGatewayIp()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#0A0A0F")) }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.mediaPlaybackRequiresUserGesture = false
            clearCache(true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isConnected) statusBox.visibility = View.GONE
                }
                override fun onReceivedError(view: WebView?, req: WebResourceRequest?, err: WebResourceError?) {
                    if (req?.isForMainFrame == true) {
                        isConnected = false
                        statusBox.visibility = View.VISIBLE
                        statusText.text = "Phone sathe connect nathi thayu ($currentIp:8080)\nPhone nu Hotspot ane App chalu rakho..."
                        handler.postDelayed({ if (!isConnected) connectTo(currentIp) }, 3000)
                    }
                }
            }
        }

        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0A0A0F"))
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply {
            text = "Phone sathe connect thai rahyu che ($currentIp)..."
            setTextColor(Color.parseColor("#64FFDA"))
            textSize = 18f
            gravity = Gravity.CENTER
        }

        ipInput = EditText(this).apply {
            setText(currentIp)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = "Phone IP (e.g. 192.168.43.1)"
            gravity = Gravity.CENTER
        }

        val btn = Button(this).apply {
            text = "Connect / Retry"
            setOnClickListener {
                currentIp = ipInput.text.toString().trim()
                connectTo(currentIp)
            }
        }

        statusBox.addView(statusText)
        statusBox.addView(ipInput)
        statusBox.addView(btn)
        root.addView(webView)
        root.addView(statusBox)
        setContentView(root)

        connectTo(currentIp)
    }

    private fun connectTo(ip: String) {
        isConnected = true
        statusText.text = "Connecting to http://$ip:8080 ..."
        webView.clearCache(true)
        webView.loadUrl("http://$ip:8080/")
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        webView.clearCache(true)
        webView.clearHistory()
        webView.clearFormData()
        cacheDir.deleteRecursively()
        webView.destroy()
        super.onDestroy()
    }

    private fun getGatewayIp(): String {
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val gw = wm.dhcpInfo.gateway
            if (gw != 0) "${gw and 0xff}.${gw shr 8 and 0xff}.${gw shr 16 and 0xff}.${gw shr 24 and 255}"
            else "192.168.43.1"
        } catch (_: Exception) { "192.168.43.1" }
    }
}
