package com.mobilefhotos.app

import android.content.Context
import android.net.Uri
import fi.iki.elonen.NanoHTTPD

class PhotoServer(private val context: Context, port: Int = 8080) : NanoHTTPD(port) {
    @Volatile var currentUri: Uri? = null
    @Volatile var isVideo: Boolean = false
    @Volatile var mediaTs: Long = 0L

    @Volatile var zoomScale: Float = 1f
    @Volatile var zoomX: Float = 0.5f
    @Volatile var zoomY: Float = 0.5f
    @Volatile var rotationDeg: Int = 0
    @Volatile var zoomTs: Long = 0L

    @Volatile var isPlaying: Boolean = true
    @Volatile var isMuted: Boolean = false
    @Volatile var seekPosSec: Float = 0f
    @Volatile var seekTs: Long = 0L

    fun setMedia(item: MediaItem) {
        currentUri = item.uri
        isVideo = item.isVideo
        zoomScale = 1f; zoomX = 0.5f; zoomY = 0.5f; rotationDeg = 0
        isPlaying = true; seekPosSec = 0f
        val now = System.currentTimeMillis()
        mediaTs = now; zoomTs = now; seekTs = now
    }

    fun setZoom(scale: Float, x: Float, y: Float, rot: Int = rotationDeg) {
        zoomScale = scale; zoomX = x; zoomY = y; rotationDeg = rot
        zoomTs = System.currentTimeMillis()
    }

    fun setVideoState(playing: Boolean, muted: Boolean, seekSec: Float? = null) {
        isPlaying = playing
        isMuted = muted
        if (seekSec != null) {
            seekPosSec = seekSec
            seekTs = System.currentTimeMillis()
        }
    }

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/" -> newFixedLengthResponse(Response.Status.OK, "text/html", """
                <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                    body{margin:0;background:#050508;display:flex;justify-content:center;align-items:center;height:100vh;width:100vw;overflow:hidden;color:#64FFDA;font-family:sans-serif}
                    #m{font-size:22px;text-align:center;padding:20px}
                    #p,#v{width:100vw;height:100vh;object-fit:contain;display:none;transition:transform 0.15s ease-out}
                </style>
                </head><body>
                <div id="m">TV Connected! Phone ma photo ke video open karo...</div>
                <img id="p"/><video id="v" autoplay playsinline></video>
                <script>
                    let mt=0, zt=0, st=0;
                    const img=document.getElementById('p'), vid=document.getElementById('v'), msg=document.getElementById('m');
                    setInterval(async()=>{
                        try{
                            let r=await(await fetch('/status')).json();
                            if(r.hasMedia && r.mediaTs!==mt){
                                mt=r.mediaTs;
                                msg.style.display='none';
                                if(r.isVideo){
                                    img.style.display='none';
                                    vid.style.display='block';
                                    vid.src='/media?t='+mt;
                                    vid.play().catch(()=>{});
                                }else{
                                    vid.pause(); vid.style.display='none';
                                    img.style.display='block';
                                    img.src='/media?t='+mt;
                                }
                            }
                            if(r.zoomTs!==zt){
                                zt=r.zoomTs;
                                const el=r.isVideo?vid:img;
                                el.style.transformOrigin=(r.x*100)+'% '+(r.y*100)+'%';
                                el.style.transform='scale('+r.scale+') rotate('+r.rot+'deg)';
                            }
                            if(r.isVideo){
                                vid.muted=r.muted;
                                if(r.playing && vid.paused) vid.play().catch(()=>{});
                                if(!r.playing && !vid.paused) vid.pause();
                                if(r.seekTs!==st){ st=r.seekTs; if(Math.abs(vid.currentTime-r.seekSec)>1.2) vid.currentTime=r.seekSec; }
                            }
                        }catch(e){}
                    },300);
                </script></body></html>
            """.trimIndent())

            "/status" -> newFixedLengthResponse(
                Response.Status.OK, "application/json",
                """{"hasMedia":${currentUri != null},"isVideo":$isVideo,"mediaTs":$mediaTs,"zoomTs":$zoomTs,"scale":$zoomScale,"x":$zoomX,"y":$zoomY,"rot":$rotationDeg,"playing":$isPlaying,"muted":$isMuted,"seekSec":$seekPosSec,"seekTs":$seekTs}"""
            )

            "/media" -> serveMediaWithRange(session)
            else -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Active")
        }
    }

    private fun serveMediaWithRange(session: IHTTPSession): Response {
        val uri = currentUri ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No media")
        val mime = context.contentResolver.getType(uri) ?: if (isVideo) "video/mp4" else "image/jpeg"
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Open error")
        val fileLen = pfd.statSize
        val range = session.headers["range"]

        return if (range != null && range.startsWith("bytes=") && fileLen > 0) {
            val parts = range.removePrefix("bytes=").split("-")
            val start = parts[0].toLongOrNull() ?: 0L
            val end = if (parts.size > 1 && parts[1].isNotEmpty()) parts[1].toLongOrNull() ?: (fileLen - 1) else (fileLen - 1)
            val len = (end - start + 1).coerceAtLeast(1)
            val fis = java.io.FileInputStream(pfd.fileDescriptor)
            fis.skip(start)
            newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, len).apply {
                addHeader("Accept-Ranges", "bytes")
                addHeader("Content-Range", "bytes $start-$end/$fileLen")
            }
        } else {
            val fis = java.io.FileInputStream(pfd.fileDescriptor)
            newFixedLengthResponse(Response.Status.OK, mime, fis, fileLen).apply {
                addHeader("Accept-Ranges", "bytes")
            }
        }
    }
}
