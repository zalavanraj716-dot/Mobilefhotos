package com.mobilefhotos.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class TvActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var imageView: ImageView
    private lateinit var textureView: TextureView
    private lateinit var loadingBox: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var hudText: TextView
    private var player: ExoPlayer? = null
    private val pollExecutor = Executors.newSingleThreadScheduledExecutor()
    private val imgExecutor = Executors.newSingleThreadExecutor()
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())

    // Wi-Fi Direct
    private var p2pManager: WifiP2pManager? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var p2pReceiver: BroadcastReceiver? = null
    @Volatile private var p2pOwnerIp: String? = null
    private var lastP2pScanMs = 0L

    @Volatile private var currentIp = "192.168.43.1"
    @Volatile private var ignoredMediaTs = 0L
    @Volatile private var currentControlMode = "PHONE"
    private var lastMediaTs = 0L
    private var lastZoomTs = 0L
    private var lastSeekTs = 0L
    private var lastSyncSentMs = 0L
    private var currentIsVideo = false
    private var hdLoadedForTs = 0L
    private var mediaRatio = 1f
    private var currentRot = 0

    // Smart Jump (Debounced Seek)
    private var pendingSeekTargetMs: Long = -1L
    private val commitSeekRunnable = Runnable {
        val target = pendingSeekTargetMs
        pendingSeekTargetMs = -1L
        val p = player
        if (target >= 0L && p != null && currentIsVideo) {
            p.seekTo(target)
            pushTvSync(target, p.duration.coerceAtLeast(1L), p.playWhenReady)
        }
    }

    // Remote D-Pad State
    private var lastTapKey = 0
    private var lastTapTime = 0L
    private var holdKey = 0
    private var holdStartMs = 0L
    private var isLongPressing = false
    private var pendingSingleTap: Runnable? = null
    private val hideHudRunnable = Runnable { hudText.visibility = View.GONE }

    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (holdKey == 0) return
            isLongPressing = true
            val dir = if (holdKey == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
            val heldSec = (System.currentTimeMillis() - holdStartMs) / 1000f

            if (currentIsVideo) {
                val stepMs = when {
                    heldSec < 1.5f -> 10_000L
                    heldSec < 3.0f -> 25_000L
                    heldSec < 5.0f -> 50_000L
                    else -> 90_000L
                }
                val speedLabel = when {
                    heldSec < 1.5f -> "1x"
                    heldSec < 3.0f -> "2.5x"
                    heldSec < 5.0f -> "5x"
                    else -> "9x"
                }
                scheduleSmartSeek(dir * stepMs, "${if (dir > 0) "⏩" else "⏪"} $speedLabel")
                uiHandler.postDelayed(this, 300L)
            } else {
                sendRemoteCmd(if (dir > 0) "next" else "prev")
                showHud(if (dir > 0) "Next Photo ⏭" else "⏮ Previous Photo")
                val delayMs = if (heldSec < 2.0f) 450L else 220L
                uiHandler.postDelayed(this, delayMs)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        currentIp = getGatewayIp()

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
        }

        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }

        textureView = TextureView(this).apply { visibility = View.GONE }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4000, 12000, 1500, 2500)
            .build()

        player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                setVideoTextureView(textureView)
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(size: VideoSize) {
                        if (size.width > 0 && size.height > 0) {
                            mediaRatio = size.width.toFloat() / size.height.toFloat()
                            applyViewBounds(textureView, currentRot)
                        }
                    }
                })
            }

        hudText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            setBackgroundColor(Color.parseColor("#CC000000"))
            setPadding(36, 18, 36, 18)
            visibility = View.GONE
        }

        loadingBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(48, 48, 48, 48)
        }
        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#007AFF"))
        }
        statusText = TextView(this).apply {
            text = "Connecting... (Hotspot અથવા Wi-Fi Direct)"
            setTextColor(Color.parseColor("#222222"))
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 0)
        }
        loadingBox.addView(spinner)
        loadingBox.addView(statusText)

        root.addView(imageView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(textureView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(hudText, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = 56
        })
        root.addView(loadingBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        root.requestFocus()

        initWifiDirect()
        pollExecutor.scheduleWithFixedDelay({ pollPhone() }, 0, 220, TimeUnit.MILLISECONDS)
    }

    @SuppressLint("MissingPermission")
    private fun initWifiDirect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val need = mutableListOf<String>()
            if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
                need.add("android.permission.ACCESS_FINE_LOCATION")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED
            ) {
                need.add("android.permission.NEARBY_WIFI_DEVICES")
            }
            if (need.isNotEmpty()) {
                try { requestPermissions(need.toTypedArray(), 901) } catch (_: Exception) {}
            }
        }
        try {
            p2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
            p2pChannel = p2pManager?.initialize(this, mainLooper, null)
            p2pReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) {
                        try {
                            p2pManager?.requestConnectionInfo(p2pChannel) { info ->
                                if (info != null && info.groupFormed) {
                                    if (!info.isGroupOwner && info.groupOwnerAddress?.hostAddress != null) {
                                        p2pOwnerIp = info.groupOwnerAddress.hostAddress
                                        currentIp = p2pOwnerIp!!
                                    } else {
                                        p2pOwnerIp = null
                                    }
                                } else {
                                    p2pOwnerIp = null
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(p2pReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(p2pReceiver, filter)
            }
            startP2pDiscover()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun startP2pDiscover() {
        val now = System.currentTimeMillis()
        if (now - lastP2pScanMs < 12_000L) return
        lastP2pScanMs = now
        try {
            p2pManager?.discoverPeers(p2pChannel, null)
        } catch (_: Exception) {}
    }

    private fun scheduleSmartSeek(deltaMs: Long, labelPrefix: String) {
        val p = player ?: return
        val dur = p.duration.coerceAtLeast(1L)
        val base = if (pendingSeekTargetMs >= 0L) pendingSeekTargetMs else p.currentPosition
        val target = (base + deltaMs).coerceIn(0L, dur)
        pendingSeekTargetMs = target
        showHud("$labelPrefix  •  ${formatTime(target)} / ${formatTime(dur)}")
        uiHandler.removeCallbacks(commitSeekRunnable)
        uiHandler.postDelayed(commitSeekRunnable, 420L)
    }

    private fun showHud(msg: String) {
        uiHandler.removeCallbacks(hideHudRunnable)
        hudText.text = msg
        hudText.visibility = View.VISIBLE
        uiHandler.postDelayed(hideHudRunnable, 1700L)
    }

    private fun formatTime(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
        else "$m:${s.toString().padStart(2, '0')}"
    }

    private fun udpRequest(msg: String, timeoutMs: Int = 450, targetIp: String = currentIp): String? {
        var sock: DatagramSocket? = null
        return try {
            sock = DatagramSocket()
            sock.soTimeout = timeoutMs
            val data = msg.toByteArray(Charsets.UTF_8)
            val addr = InetAddress.getByName(targetIp)
            sock.send(DatagramPacket(data, data.size, addr, 8082))
            val buf = ByteArray(2048)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            String(resp.data, 0, resp.length, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        } finally {
            try { sock?.close() } catch (_: Exception) {}
        }
    }

    private fun sendRemoteCmd(cmd: String) {
        controlExecutor.execute {
            val ok = udpRequest("REMOTE:$cmd", 500)
            if (ok == null) {
                try {
                    val conn = (URL("http://$currentIp:8081/remote?cmd=$cmd").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 1000; readTimeout = 1000
                    }
                    conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                } catch (_: Exception) {}
            }
        }
    }

    private fun pushTvSync(pos: Long, dur: Long, playing: Boolean) {
        controlExecutor.execute {
            val pl = if (playing) "1" else "0"
            udpRequest("SYNC:$pos:$dur:$pl", 350)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (loadingBox.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)

        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        val isLeftRight = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT

        if ((isOk || isLeftRight) && currentControlMode != "TV") {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                showHud("📱 Phone Control ON che • Phone ma 📺 TV mode ON karo")
            }
            return true
        }

        if (isOk) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && currentIsVideo) {
                val p = player ?: return true
                val nextPlay = !p.playWhenReady
                p.playWhenReady = nextPlay
                sendRemoteCmd(if (nextPlay) "play" else "pause")
                pushTvSync(p.currentPosition, p.duration.coerceAtLeast(1L), nextPlay)
                showHud(if (nextPlay) "▶ Play" else "⏸ Stop")
            }
            return true
        }

        if (isLeftRight) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    holdKey = code
                    holdStartMs = System.currentTimeMillis()
                    isLongPressing = false
                    uiHandler.removeCallbacks(repeatRunnable)
                    uiHandler.postDelayed(repeatRunnable, 380L)
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                uiHandler.removeCallbacks(repeatRunnable)
                val wasLong = isLongPressing
                holdKey = 0
                isLongPressing = false
                if (wasLong) {
                    if (pendingSeekTargetMs >= 0L) {
                        uiHandler.removeCallbacks(commitSeekRunnable)
                        commitSeekRunnable.run()
                    }
                    return true
                }

                val now = System.currentTimeMillis()
                val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1

                if (lastTapKey == code && (now - lastTapTime) < 480L) {
                    pendingSingleTap?.let { uiHandler.removeCallbacks(it) }
                    lastTapKey = 0
                    if (currentIsVideo) {
                        scheduleSmartSeek(dir * 10_000L, if (dir > 0) "+10s ⏩" else "⏪ -10s")
                    } else {
                        sendRemoteCmd(if (dir > 0) "next" else "prev")
                    }
                    return true
                }

                lastTapKey = code
                lastTapTime = now

                if (!currentIsVideo) {
                    sendRemoteCmd(if (dir > 0) "next" else "prev")
                    showHud(if (dir > 0) "Next ⏭" else "⏮ Previous")
                } else {
                    val task = Runnable {
                        val isPaused = !(player?.playWhenReady ?: true)
                        if (isPaused) {
                            sendRemoteCmd(if (dir > 0) "next" else "prev")
                            showHud(if (dir > 0) "Next ⏭" else "⏮ Previous")
                        }
                    }
                    pendingSingleTap = task
                    uiHandler.postDelayed(task, 490L)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun applyViewBounds(v: View, rot: Int) {
        val sw = root.width
        val sh = root.height
        if (sw <= 0 || sh <= 0) return
        val swapped = (rot % 180 != 0)
        val availW = if (swapped) sh else sw
        val availH = if (swapped) sw else sh
        val availRatio = availW.toFloat() / availH.toFloat()
        val w = if (mediaRatio > availRatio) availW else (availH * mediaRatio).toInt()
        val h = if (mediaRatio > availRatio) (availW / mediaRatio).toInt() else availH
        v.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        v.rotation = rot.toFloat()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (loadingBox.visibility != View.VISIBLE) {
            ignoredMediaTs = lastMediaTs
            lastMediaTs = 0L
            lastZoomTs = 0L
            lastSeekTs = 0L
            pendingSeekTargetMs = -1L
            currentIsVideo = false
            player?.stop()
            imageView.visibility = View.GONE
            textureView.visibility = View.GONE
            loadingBox.visibility = View.VISIBLE
            statusText.text = "Connected • Phone ma navo photo ke video open karo"
        } else {
            super.onBackPressed()
        }
    }

    private fun fetchStatusJson(): String {
        val udpResp = udpRequest("STATUS", 450)
        if (udpResp != null && udpResp.startsWith("{")) return udpResp
        val conn = (URL("http://$currentIp:8081/status").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1500; readTimeout = 1500
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return text
    }

    private fun pollPhone() {
        try {
            val text = fetchStatusJson()
            val json = JSONObject(text)
            val hasMedia = json.optBoolean("hasMedia", false)
            val isVideo = json.optBoolean("isVideo", false)
            val mediaTs = json.optLong("mediaTs", 0L)
            val zoomTs = json.optLong("zoomTs", 0L)
            val scale = json.optDouble("scale", 1.0).toFloat().coerceIn(1f, 5f)
            val panX = json.optDouble("panX", 0.0).toFloat().coerceIn(-1f, 1f)
            val panY = json.optDouble("panY", 0.0).toFloat().coerceIn(-1f, 1f)
            val rot = json.optInt("rot", 0)
            val playing = json.optBoolean("playing", true)
            val volume = json.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f)
            val seekMs = json.optLong("seekMs", 0L)
            val seekTs = json.optLong("seekTs", 0L)
            val controlMode = json.optString("controlMode", "PHONE")
            currentControlMode = controlMode

            if (!hasMedia || (ignoredMediaTs != 0L && mediaTs == ignoredMediaTs)) {
                runOnUiThread {
                    if (lastMediaTs != 0L) {
                        lastMediaTs = 0L
                        pendingSeekTargetMs = -1L
                        currentIsVideo = false
                        player?.stop()
                        imageView.visibility = View.GONE
                        textureView.visibility = View.GONE
                    }
                    loadingBox.visibility = View.VISIBLE
                    statusText.text = "Connected • Phone ma photo ke video open karo"
                }
                return
            }

            if (ignoredMediaTs != 0L && mediaTs != ignoredMediaTs) ignoredMediaTs = 0L

            if (mediaTs != lastMediaTs) {
                lastMediaTs = mediaTs
                lastSeekTs = seekTs
                pendingSeekTargetMs = -1L
                currentIsVideo = isVideo
                hdLoadedForTs = 0L
                currentRot = 0
                val mediaUrl = "http://$currentIp:8080/media?t=$mediaTs"
                if (isVideo) {
                    runOnUiThread {
                        loadingBox.visibility = View.GONE
                        imageView.visibility = View.GONE
                        textureView.visibility = View.VISIBLE
                        textureView.scaleX = 1f; textureView.scaleY = 1f
                        textureView.translationX = 0f; textureView.translationY = 0f
                        textureView.rotation = 0f
                        player?.setMediaItem(MediaItem.fromUri(mediaUrl))
                        player?.prepare()
                        player?.volume = volume
                        player?.playWhenReady = playing
                    }
                } else {
                    imgExecutor.execute {
                        try {
                            val bmp = URL(mediaUrl).openStream().use { BitmapFactory.decodeStream(it) }
                            if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                                mediaRatio = bmp.width.toFloat() / bmp.height.toFloat()
                                runOnUiThread {
                                    loadingBox.visibility = View.GONE
                                    player?.stop()
                                    textureView.visibility = View.GONE
                                    imageView.visibility = View.VISIBLE
                                    imageView.scaleX = 1f; imageView.scaleY = 1f
                                    imageView.translationX = 0f; imageView.translationY = 0f
                                    applyViewBounds(imageView, currentRot)
                                    imageView.setImageBitmap(bmp)
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }

            if (!currentIsVideo && scale > 1.3f && hdLoadedForTs != lastMediaTs && lastMediaTs != 0L) {
                hdLoadedForTs = lastMediaTs
                val tsCopy = lastMediaTs
                imgExecutor.execute {
                    try {
                        val hdBmp = URL("http://$currentIp:8080/media?hd=1&t=$tsCopy").openStream().use { BitmapFactory.decodeStream(it) }
                        if (hdBmp != null && tsCopy == lastMediaTs) {
                            runOnUiThread { imageView.setImageBitmap(hdBmp) }
                        }
                    } catch (_: Exception) {}
                }
            }

            if (zoomTs != lastZoomTs) {
                lastZoomTs = zoomTs
                runOnUiThread {
                    val v: View = if (currentIsVideo) textureView else imageView
                    if (rot != currentRot) {
                        currentRot = rot
                        applyViewBounds(v, rot)
                    }
                    val sw = root.width.toFloat().coerceAtLeast(1f)
                    val sh = root.height.toFloat().coerceAtLeast(1f)
                    val dispW = if (rot % 180 != 0) v.height.toFloat() else v.width.toFloat()
                    val dispH = if (rot % 180 != 0) v.width.toFloat() else v.height.toFloat()
                    val maxX = ((dispW * scale - sw) / 2f).coerceAtLeast(0f)
                    val maxY = ((dispH * scale - sh) / 2f).coerceAtLeast(0f)

                    v.scaleX = scale
                    v.scaleY = scale
                    v.translationX = panX * maxX
                    v.translationY = panY * maxY
                }
            }

            if (currentIsVideo) {
                val now = System.currentTimeMillis()
                runOnUiThread {
                    val p = player ?: return@runOnUiThread
                    if (p.volume != volume) p.volume = volume

                    if (controlMode == "PHONE") {
                        if (p.playWhenReady != playing) p.playWhenReady = playing
                        if (seekTs != lastSeekTs) {
                            lastSeekTs = seekTs
                            if (abs(p.currentPosition - seekMs) > 900) p.seekTo(seekMs)
                        }
                    } else {
                        lastSeekTs = seekTs
                    }

                    if (now - lastSyncSentMs >= 600L) {
                        lastSyncSentMs = now
                        pushTvSync(p.currentPosition, p.duration.coerceAtLeast(1L), p.playWhenReady)
                    }
                }
            }
        } catch (_: Exception) {
            startP2pDiscover()
            currentIp = p2pOwnerIp ?: discoverPhoneIp() ?: getGatewayIp()
            runOnUiThread {
                if (lastMediaTs == 0L) {
                    loadingBox.visibility = View.VISIBLE
                    statusText.text = "Connecting... (Hotspot અથવા Wi-Fi Direct)"
                }
            }
        }
    }

    private fun discoverPhoneIp(): String? {
        for (target in listOf("192.168.49.1", "192.168.49.255", "255.255.255.255")) {
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 450
                }
                val data = "DISCOVER".toByteArray(Charsets.UTF_8)
                sock.send(DatagramPacket(data, data.size, InetAddress.getByName(target), 8082))
                val buf = ByteArray(128)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                val msg = String(resp.data, 0, resp.length, Charsets.UTF_8).trim()
                if (msg == "MOBILEFHOTOS_OK") return resp.address.hostAddress
            } catch (_: Exception) {
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
        }
        return null
    }

    override fun onDestroy() {
        p2pReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        uiHandler.removeCallbacksAndMessages(null)
        pollExecutor.shutdownNow()
        imgExecutor.shutdownNow()
        controlExecutor.shutdownNow()
        player?.release()
        cacheDir.deleteRecursively()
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
