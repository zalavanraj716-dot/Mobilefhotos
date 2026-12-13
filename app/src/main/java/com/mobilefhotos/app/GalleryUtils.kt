package com.mobilefhotos.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

data class MediaItem(
    val uri: Uri,
    val isVideo: Boolean,
    val folder: String,
    val dateAdded: Long,
    val size: Long
)

fun requiredPermissions(): Array<String> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

fun checkPermission(context: Context): Boolean {
    return requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

fun loadAllMedia(context: Context): List<MediaItem> {
    val list = mutableListOf<MediaItem>()
    fun query(contentUri: Uri, isVideo: Boolean) {
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE
        )
        context.contentResolver.query(contentUri, proj, null, null, null)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val folderCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val folder = c.getString(folderCol) ?: "Other"
                val date = c.getLong(dateCol)
                val sz = c.getLong(sizeCol)
                list.add(MediaItem(ContentUris.withAppendedId(contentUri, id), isVideo, folder, date, sz))
            }
        }
    }
    query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
    query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    return list.sortedByDescending { it.dateAdded }
}

fun getLocalIpAddress(): String {
    try {
        for (intf in NetworkInterface.getNetworkInterfaces()) {
            for (addr in intf.inetAddresses) {
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    val ip = addr.hostAddress ?: ""
                    if (ip.startsWith("192.168.") || ip.startsWith("10.")) return ip
                }
            }
        }
    } catch (_: Exception) {}
    return "192.168.43.1"
}
