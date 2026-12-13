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
