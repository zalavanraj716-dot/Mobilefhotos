package com.mobilefhotos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.exifinterface.media.ExifInterface
import fi.iki.elonen.NanoHTTPD
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket

class PhotoServer(private val context: Context, port: Int = 8080) : NanoHTTPD(port) {
    @Volatile var currentUri: Uri? = null
    @Volatile var isVideo: Boolean = false
    @Volatile var mediaTs: Long = 0L

    @Volatile var zoomScale: Float = 1f
    @Volatile var panX: Float = 0f
    @Volatile var panY: Float = 0f
    @Volatile var rotationDeg: Int = 0
    @Volatile var zoomTs: Long = 0L

    @Volatile var isPlaying: Boolean = true
    @Volatile var volume: Float = 1.0f
    @Volatile var seekPosMs: Long = 0L
    @Volatile var stateTs: Long = 0L
    @Volatile var seekTs: Long = 0L

    @Volatile var controlMode: String = "PHONE"
    @Volatile var remoteCmd: String = ""
    @Volatile var remoteCmdTs: Long = 0L

    @Volatile var tvPosMs: Long = 0L
    @Volatile var tvDurMs: Long = 0L
    @Volatile var tvPlaying: Boolean = false
    @Volatile var tvLastSeenMs: Long = 0L

    @Volatile private var cachedUri1080: Uri? = null
    @Volatile private var cachedJpeg1080: ByteArray? = null
    @Volatile private var cachedUriHd: Uri? = null
    @Volatile private var cachedJpegHd: ByteArray? = null

    fun setMedia(item: MediaItem) {
        currentUri = item.uri
        isVideo = item.isVideo
        zoomScale = 1f; panX = 0f; panY = 0f; rotationDeg = 0
        isPlaying = true; seekPosMs = 0L
        tvPosMs = 0L; tvDurMs = 0L; tvPlaying = item.isVideo
        val now = System.currentTimeMillis()
        mediaTs = now; zoomTs = now; stateTs = now; seekTs = now
    }

    fun clearMedia() {
        currentUri = null
        isPlaying = false
        tvPlaying = false
        val now = System.currentTimeMillis()
        mediaTs = now; stateTs = now
    }

    fun setTransform(scale: Float, px: Float, py: Float, rot: Int = rotationDeg) {
        zoomScale = scale; panX = px; panY = py; rotationDeg = rot
        zoomTs = System.currentTimeMillis()
    }

    fun setVideoState(playing: Boolean, vol: Float, seekMs: Long? = null) {
        isPlaying = playing
        volume = vol.coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        stateTs = now
        if (seekMs != null) {
            seekPosMs = seekMs
            seekTs = now
        }
    }

    fun buildStatusJson(): String {
        return """{"hasMedia":${currentUri != null},"isVideo":$isVideo,"mediaTs":$mediaTs,"zoomTs":$zoomTs,"scale":$zoomScale,"panX":$panX,"panY":$panY,"rot":$rotationDeg,"playing":$isPlaying,"volume":$volume,"stateTs":$stateTs,"seekMs":$seekPosMs,"seekTs":$seekTs,"controlMode":"$controlMode"}"""
    }

    fun handleRemoteCmd(cmd: String) {
        if (cmd == "next" || cmd == "prev") {
            remoteCmd = cmd
            remoteCmdTs = System.currentTimeMillis()
        } else if (cmd == "play") {
            isPlaying = true; tvPlaying = true; stateTs = System.currentTimeMillis()
        } else if (cmd == "pause") {
            isPlaying = false; tvPlaying = false; stateTs = System.currentTimeMillis()
        }
    }

    fun handleTvSync(pos: Long?, dur: Long?, pl: String?) {
        if (pos != null) tvPosMs = pos.coerceAtLeast(0L)
        if (dur != null && dur > 0L) tvDurMs = dur
        if (pl != null) {
            tvPlaying = (pl == "1" || pl == "true")
            if (controlMode == "TV") isPlaying = tvPlaying
        }
        tvLastSeenMs = System.currentTimeMillis()
    }

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/status" -> newFixedLengthResponse(Response.Status.OK, "application/json", buildStatusJson())
            "/remote" -> {
                handleRemoteCmd(session.parameters["cmd"]?.firstOrNull() ?: "")
                newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "OK")
            }
            "/tv_sync" -> {
                handleTvSync(
                    session.parameters["pos"]?.firstOrNull()?.toLongOrNull(),
                    session.parameters["dur"]?.firstOrNull()?.toLongOrNull(),
                    session.parameters["playing"]?.firstOrNull()
                )
                newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "OK")
            }
            "/media" -> {
                val uri = currentUri ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No media")
                val hd = session.parameters["hd"]?.firstOrNull() == "1"
                if (isVideo) serveVideoWithRange(session, uri) else servePhoto(uri, hd)
            }
            else -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Mobilefhotos Server Active")
        }
    }

    private fun servePhoto(uri: Uri, hd: Boolean): Response {
        return try {
            val bytes = if (hd) {
                if (cachedUriHd == uri && cachedJpegHd != null) cachedJpegHd!! else {
                    val enc = encodePhoto(uri, 3840, 94)
                    cachedUriHd = uri; cachedJpegHd = enc; enc
                }
            } else {
                if (cachedUri1080 == uri && cachedJpeg1080 != null) cachedJpeg1080!! else {
                    val enc = encodePhoto(uri, 1920, 92)
                    cachedUri1080 = uri; cachedJpeg1080 = enc; enc
                }
            }
            newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(bytes), bytes.size.toLong())
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, e.message ?: "Photo error")
        }
    }

    private fun encodePhoto(uri: Uri, maxDimTarget: Int, quality: Int): ByteArray {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        val maxDim = maxOf(opts.outWidth, opts.outHeight)
        while (maxDim / (sample * 2) >= maxDimTarget) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: throw IllegalStateException("Decode failed")

        val orientation = context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val deg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg != 0f) {
            val m = Matrix().apply { postRotate(deg) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            bmp.recycle(); bmp = rotated
        }

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun getFileLength(uri: Uri, pfd: ParcelFileDescriptor): Long {
        if (pfd.statSize > 0) return pfd.statSize
        try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val sz = c.getLong(0)
                    if (sz > 0) return sz
                }
            }
        } catch (_: Exception) {}
        return try { FileInputStream(pfd.fileDescriptor).channel.size() } catch (_: Exception) { -1L }
    }

    private fun serveVideoWithRange(session: IHTTPSession, uri: Uri): Response {
        return try {
            val mime = context.contentResolver.getType(uri) ?: "video/mp4"
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Open error")
            val fileLen = getFileLength(uri, pfd)
            val range = session.headers["range"]

            val fis = object : FileInputStream(pfd.fileDescriptor) {
                override fun close() {
                    try { super.close() } finally { try { pfd.close() } catch (_: Exception) {} }
                }
            }

            if (range != null && range.startsWith("bytes=") && fileLen > 0) {
                val parts = range.removePrefix("bytes=").split("-")
                val start = (parts[0].toLongOrNull() ?: 0L).coerceIn(0L, fileLen - 1)
                val end = if (parts.size > 1 && parts[1].isNotEmpty()) {
                    (parts[1].toLongOrNull() ?: (fileLen - 1)).coerceIn(start, fileLen - 1)
                } else {
                    fileLen - 1
                }
                val len = (end - start + 1).coerceAtLeast(1)
                try {
                    Os.lseek(pfd.fileDescriptor, start, OsConstants.SEEK_SET)
                } catch (_: Exception) {
                    var rem = start
                    while (rem > 0) {
                        val skipped = fis.skip(rem)
                        if (skipped <= 0) break
                        rem -= skipped
                    }
                }
                val bis = BufferedInputStream(fis, 65536)
                newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, bis, len).apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Range", "bytes $start-$end/$fileLen")
                }
            } else {
                val bis = BufferedInputStream(fis, 65536)
                newFixedLengthResponse(Response.Status.OK, mime, bis, fileLen).apply {
                    addHeader("Accept-Ranges", "bytes")
                }
            }
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, e.message ?: "Video error")
        }
    }
}

class ControlServer(private val main: PhotoServer, port: Int = 8081) : NanoHTTPD(port) {
    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/status", "/remote", "/tv_sync" -> main.serve(session)
            else -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Control Active")
        }
    }
}

class UdpControlServer(private val main: PhotoServer, private val port: Int = 8082) {
    @Volatile private var running = false
    private var socket: DatagramSocket? = null

    fun start() {
        if (running) return
        running = true
        Thread {
            try {
                val sock = DatagramSocket(port)
                socket = sock
                val buf = ByteArray(1024)
                while (running) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                    val replyStr = when {
                        msg == "DISCOVER" -> "MOBILEFHOTOS_OK"
                        msg == "STATUS" -> main.buildStatusJson()
                        msg.startsWith("REMOTE:") -> {
                            main.handleRemoteCmd(msg.removePrefix("REMOTE:"))
                            "OK"
                        }
                        msg.startsWith("SYNC:") -> {
                            val parts = msg.removePrefix("SYNC:").split(":")
                            if (parts.size >= 3) {
                                main.handleTvSync(parts[0].toLongOrNull(), parts[1].toLongOrNull(), parts[2])
                            }
                            "OK"
                        }
                        else -> "OK"
                    }
                    val out = replyStr.toByteArray(Charsets.UTF_8)
                    sock.send(DatagramPacket(out, out.size, pkt.address, pkt.port))
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Exception) {}
    }
}
