package com.mobilefhotos.app

import android.content.Context
import android.net.Uri
import fi.iki.elonen.NanoHTTPD

class PhotoServer(private val context: Context, port: Int = 8080) : NanoHTTPD(port) {
    @Volatile var currentPhotoUri: Uri? = null
    @Volatile var photoTimestamp: Long = 0L
    @Volatile var zoomScale: Float = 1f
    @Volatile var zoomX: Float = 0.5f
    @Volatile var zoomY: Float = 0.5f
    @Volatile var zoomTimestamp: Long = 0L

    fun setPhoto(uri: Uri) {
        currentPhotoUri = uri
        zoomScale = 1f
        zoomX = 0.5f
        zoomY = 0.5f
        val now = System.currentTimeMillis()
        photoTimestamp = now
        zoomTimestamp = now
    }

    fun setZoom(scale: Float, x: Float, y: Float) {
        zoomScale = scale
        zoomX = x
        zoomY = y
        zoomTimestamp = System.currentTimeMillis()
    }

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/" -> newFixedLengthResponse(Response.Status.OK, "text/html", """
                <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                    body{margin:0;background:#000;display:flex;justify-content:center;align-items:center;height:100vh;width:100vw;overflow:hidden;color:#64FFDA;font-family:sans-serif}
                    img{width:100vw;height:100vh;object-fit:contain;display:none;transition:transform 0.25s ease-out}
                </style>
                </head><body><div id="m">Phone ma photo open karo...</div><img id="p"/>
                <script>
                    let t=0, zt=0;
                    setInterval(async()=>{
                        try{
                            let r=await(await fetch('/status')).json();
                            let i=document.getElementById('p');
                            if(r.hasPhoto && r.timestamp!==t){
                                t=r.timestamp;
                                i.src='/current.jpg?t='+t;
                                i.style.display='block';
                                document.getElementById('m').style.display='none';
                            }
                            if(r.zoomTs!==zt){
                                zt=r.zoomTs;
                                i.style.transformOrigin=(r.x*100)+'% '+(r.y*100)+'%';
                                i.style.transform='scale('+r.scale+')';
                            }
                        }catch(e){}
                    },250);
                </script></body></html>
            """.trimIndent())
            "/status" -> newFixedLengthResponse(
                Response.Status.OK,
                "application/json",
                """{"timestamp":$photoTimestamp,"hasPhoto":${currentPhotoUri != null},"zoomTs":$zoomTimestamp,"scale":$zoomScale,"x":$zoomX,"y":$zoomY}"""
            )
            "/current.jpg" -> {
                val uri = currentPhotoUri ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No photo")
                val stream = context.contentResolver.openInputStream(uri) ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Error")
                newChunkedResponse(Response.Status.OK, "image/jpeg", stream)
            }
            else -> newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Active")
        }
    }
}
