package com.mobilefhotos.tv

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.wifi.WifiManager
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
import java.net.HttpURLConnection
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
    private val uiHandler = Handler(Looper.getMainLooper())

    @Volatile private var currentIp = "192.168.43.1"
    @Volatile private var ignoredMediaTs = 0L
    private var lastMediaTs = 0L
    private var lastZoomTs = 0L
    private var lastSeekTs = 0L
    private var currentIsVideo = false
    private var hdLoadedForTs = 0L
    private var mediaRatio = 1f
    private var currentRot = 0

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
                val p = player
                if (p != null) {
                    // Progressive speed: increases smoothly the longer button is held
                    val stepMs = when {
                        heldSec < 1.5f -> 10_000L
                        heldSec < 3.0f -> 25_000L
                        heldSec < 5.0f -> 50_000L
                        else -> 90_000L
                    }
                    val dur = p.duration.coerceAtLeast(1L)
                    val target = (p.currentPosition + dir * stepMs).coerceIn(0L, dur)
                    p.seekTo(target)
                    val speedLabel = when {
                        heldSec < 1.5f -> "1x"
                        heldSec < 3.0f -> "2.5x"
                        heldSec < 5.0f -> "5x"
                        else -> "9x"
                    }
                    showHud("${if (dir > 0) "⏩" else "⏪"} $speedLabel  •  ${formatTime(target)} / ${formatTime(dur)}")
                }
                uiHandler.postDelayed(this, 320L)
            } else {
                // Fast photo scroll while holding Left/Right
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

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isFocusable = true; isFocusableInTouchMode = true }

        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }

        textureView = TextureView(this).apply { visibility = View.GONE }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2500, 15000, 1000, 2000)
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
            text = "Loading..."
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

        pollExecutor.scheduleWithFixedDelay({ pollPhone() }, 0, 100, TimeUnit.MILLISECONDS)
    }

    private fun showHud(msg: String) {
        uiHandler.removeCallbacks(hideHudRunnable)
        hudText.text = msg
        hudText.visibility = View.VISIBLE
        uiHandler.postDelayed(hideHudRunnable, 1600L)
    }

    private fun formatTime(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
    }

    private fun sendRemoteCmd(cmd: String) {
        imgExecutor.execute {
            try {
                val conn = (URL("http://$currentIp:8081/remote?cmd=$cmd").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1000; readTimeout = 1000
                }
                conn.inputStream.use { it.readBytes() }
                conn.disconnect()
            } catch (_: Exception) {}
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (loadingBox.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)

        // Center / OK / Play-Pause button -> Toggle Video Play/Pause
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && currentIsVideo) {
                val p = player ?: return true
                val nextPlay = !p.playWhenReady
                p.playWhenReady = nextPlay
                sendRemoteCmd(if (nextPlay) "play" else "pause")
                showHud(if (nextPlay) "▶ Play" else "⏸ Stop")
            }
            return true
        }

        // Left / Right D-Pad buttons
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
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
                if (wasLong) return true

                val now = System.currentTimeMillis()
                val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1

                // Double-tap detection (< 320ms)
                if (lastTapKey == code && (now - lastTapTime) < 480L) {
                    pendingSingleTap?.let { uiHandler.removeCallbacks(it) }
                    lastTapKey = 0
                    if (currentIsVideo) {
                        val p = player
                        if (p != null) {
                            val dur = p.duration.coerceAtLeast(1L)
                            val target = (p.currentPosition + dir * 10_000L).coerceIn(0L, dur)
                            p.seekTo(target)
                            showHud(if (dir > 0) "+10s ⏩  (${formatTime(target)})" else "⏪ -10s  (${formatTime(target)})")
                        }
                    } else {
                        sendRemoteCmd(if (dir > 0) "next" else "prev")
                    }
                    return true
                }

                lastTapKey = code
                lastTapTime = now

                if (!currentIsVideo) {
                    // Photo: single press immediately changes photo
                    sendRemoteCmd(if (dir > 0) "next" else "prev")
                    showHud(if (dir > 0) "Next ⏭" else "⏮ Previous")
                } else {
                    // Video: wait briefly to ensure it's not a double-tap
                    val task = Runnable {
                        val isPaused = !(player?.playWhenReady ?: true)
                        if (isPaused) {
                            // Video is stopped/paused -> single tap goes to Next/Prev photo or video
                            sendRemoteCmd(if (dir > 0) "next" else "prev")
                            showHud(if (dir > 0) "Next ⏭" else "⏮ Previous")
                        }
                        // If video is playing -> single tap does nothing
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

    private fun pollPhone() {
        try {
            val conn = (URL("http://$currentIp:8081/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1500; readTimeout = 1500
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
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

            if (!hasMedia || (ignoredMediaTs != 0L && mediaTs == ignoredMediaTs)) {
                runOnUiThread {
                    if (lastMediaTs != 0L) {
                        lastMediaTs = 0L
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

            if (ignoredMediaTs != 0L && mediaTs != ignoredMediaTs) {
                ignoredMediaTs = 0L
            }

            if (mediaTs != lastMediaTs) {
                lastMediaTs = mediaTs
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
                runOnUiThread {
                    if (player?.volume != volume) player?.volume = volume
                    if (player?.playWhenReady != playing) player?.playWhenReady = playing
                    if (seekTs != lastSeekTs) {
                        lastSeekTs = seekTs
                        val cur = player?.currentPosition ?: 0L
                        if (abs(cur - seekMs) > 800) player?.seekTo(seekMs)
                    }
                }
            }
        } catch (_: Exception) {
            currentIp = getGatewayIp()
            runOnUiThread {
                if (lastMediaTs == 0L) {
                    loadingBox.visibility = View.VISIBLE
                    statusText.text = "Connecting to Phone..."
                }
            }
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        pollExecutor.shutdownNow()
        imgExecutor.shutdownNow()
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
