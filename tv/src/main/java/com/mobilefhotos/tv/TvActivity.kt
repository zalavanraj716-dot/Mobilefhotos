package com.mobilefhotos.tv

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.Gravity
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
    private var player: ExoPlayer? = null
    private val pollExecutor = Executors.newSingleThreadScheduledExecutor()
    private val imgExecutor = Executors.newSingleThreadExecutor()

    @Volatile private var currentIp = "192.168.43.1"
    @Volatile private var ignoredMediaTs = 0L
    private var lastMediaTs = 0L
    private var lastZoomTs = 0L
    private var lastSeekTs = 0L
    private var currentIsVideo = false
    private var hdLoadedForTs = 0L
    private var mediaRatio = 1f
    private var currentRot = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        currentIp = getGatewayIp()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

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
        root.addView(loadingBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        pollExecutor.scheduleWithFixedDelay({ pollPhone() }, 0, 100, TimeUnit.MILLISECONDS)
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
            val conn = (URL("http://$currentIp:8080/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 600; readTimeout = 600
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
