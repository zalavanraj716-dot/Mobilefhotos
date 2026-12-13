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
