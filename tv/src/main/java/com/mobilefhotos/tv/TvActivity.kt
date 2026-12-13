package com.mobilefhotos.tv

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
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
    private lateinit var statusBox: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var ipInput: EditText
    private var player: ExoPlayer? = null
    private val executor = Executors.newSingleThreadScheduledExecutor()

    @Volatile private var currentIp = "192.168.43.1"
    private var lastMediaTs = 0L
    private var lastZoomTs = 0L
    private var lastSeekTs = 0L
    private var currentIsVideo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        currentIp = getGatewayIp()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }

        textureView = TextureView(this).apply { visibility = View.GONE }

        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setVideoTextureView(textureView)
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width > 0 && size.height > 0 && root.width > 0 && root.height > 0) {
                        val videoRatio = size.width.toFloat() / size.height.toFloat()
                        val screenRatio = root.width.toFloat() / root.height.toFloat()
                        val lp = FrameLayout.LayoutParams(
                            if (videoRatio > screenRatio) root.width else (root.height * videoRatio).toInt(),
                            if (videoRatio > screenRatio) (root.width / videoRatio).toInt() else root.height,
                            Gravity.CENTER
                        )
                        textureView.layoutParams = lp
                    }
                }
            })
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
            gravity = Gravity.CENTER
        }
        val btn = Button(this).apply {
            text = "Connect / Retry"
            setOnClickListener {
                currentIp = ipInput.text.toString().trim()
                lastMediaTs = 0L
                statusText.text = "Connecting to $currentIp..."
            }
        }
        statusBox.addView(statusText)
        statusBox.addView(ipInput)
        statusBox.addView(btn)

        root.addView(imageView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(textureView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(statusBox, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        executor.scheduleWithFixedDelay({ pollPhone() }, 0, 200, TimeUnit.MILLISECONDS)
    }

    private fun pollPhone() {
        try {
            val conn = (URL("http://$currentIp:8080/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1000; readTimeout = 1000
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val json = JSONObject(text)
            val hasMedia = json.optBoolean("hasMedia", false)
            val isVideo = json.optBoolean("isVideo", false)
            val mediaTs = json.optLong("mediaTs", 0L)
            val zoomTs = json.optLong("zoomTs", 0L)
            val scale = json.optDouble("scale", 1.0).toFloat().coerceIn(1f, 5f)
            val panX = json.optDouble("panX", 0.0).toFloat()
            val panY = json.optDouble("panY", 0.0).toFloat()
            val rot = json.optInt("rot", 0).toFloat()
            val playing = json.optBoolean("playing", true)
            val volume = json.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f)
            val seekMs = json.optLong("seekMs", 0L)
            val seekTs = json.optLong("seekTs", 0L)

            if (!hasMedia) {
                runOnUiThread {
                    if (lastMediaTs != 0L) {
                        lastMediaTs = 0L
                        player?.stop()
                        imageView.visibility = View.GONE
                        textureView.visibility = View.GONE
                    }
                    statusBox.visibility = View.VISIBLE
                    statusText.text = "Connected! Phone ma photo ke video open karo..."
                }
                return
            }

            if (mediaTs != lastMediaTs) {
                lastMediaTs = mediaTs
                currentIsVideo = isVideo
                val mediaUrl = "http://$currentIp:8080/media?t=$mediaTs"
                if (isVideo) {
                    runOnUiThread {
                        statusBox.visibility = View.GONE
                        imageView.visibility = View.GONE
                        textureView.visibility = View.VISIBLE
                        textureView.scaleX = 1f; textureView.scaleY = 1f
                        textureView.translationX = 0f; textureView.translationY = 0f
                        player?.setMediaItem(MediaItem.fromUri(mediaUrl))
                        player?.prepare()
                        player?.volume = volume
                        player?.playWhenReady = playing
                    }
                } else {
                    val bmp = URL(mediaUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    runOnUiThread {
                        statusBox.visibility = View.GONE
                        player?.stop()
                        textureView.visibility = View.GONE
                        imageView.visibility = View.VISIBLE
                        imageView.scaleX = 1f; imageView.scaleY = 1f
                        imageView.translationX = 0f; imageView.translationY = 0f
                        imageView.setImageBitmap(bmp)
                    }
                }
            }

            if (zoomTs != lastZoomTs) {
                lastZoomTs = zoomTs
                runOnUiThread {
                    val v: View = if (currentIsVideo) textureView else imageView
                    v.scaleX = scale
                    v.scaleY = scale
                    val maxX = (v.width * (scale - 1f)) / 2f
                    val maxY = (v.height * (scale - 1f)) / 2f
                    v.translationX = if (maxX > 0f) (panX * v.width).coerceIn(-maxX, maxX) else 0f
                    v.translationY = if (maxY > 0f) (panY * v.height).coerceIn(-maxY, maxY) else 0f
                    v.rotation = rot
                }
            }

            if (currentIsVideo) {
                runOnUiThread {
                    player?.volume = volume
                    if (player?.playWhenReady != playing) {
                        player?.playWhenReady = playing
                    }
                    if (seekTs != lastSeekTs) {
                        lastSeekTs = seekTs
                        val cur = player?.currentPosition ?: 0L
                        if (abs(cur - seekMs) > 1000) player?.seekTo(seekMs)
                    }
                }
            }
        } catch (_: Exception) {
            runOnUiThread {
                if (lastMediaTs == 0L) {
                    statusBox.visibility = View.VISIBLE
                    statusText.text = "Phone sathe connect nathi thayu ($currentIp)\nHotspot ane Phone App chalu rakho..."
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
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
