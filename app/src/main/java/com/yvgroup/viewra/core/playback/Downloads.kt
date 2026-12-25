package com.yvgroup.viewra.core.playback

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.Offline
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.StreamFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Saves files the publisher offers for download. The system DownloadManager does the work, so no service of ours runs. */
class Downloads(private val context: Context, private val library: LibraryRepository) {
    private val manager = context.getSystemService<DownloadManager>()!!

    enum class Status { WAITING, RUNNING, DONE, FAILED }
    data class Progress(val status: Status, val percent: Int)

    suspend fun start(item: ContentItem, file: StreamFile) {
        library.offlineEntry(item.key)?.let { remove(item.key) }
        val name = "${item.externalId.substringAfter('/').filter { it.isLetterOrDigit() || it == '-' }}-${file.height}.mp4"
        val request = DownloadManager.Request(file.url.toUri())
            .setTitle(item.title)
            .setMimeType("video/mp4")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_MOVIES, name)
        val id = withContext(Dispatchers.IO) { manager.enqueue(request) }
        library.saveOffline(item, Offline(item.key, id, name, file.height, System.currentTimeMillis()))
    }

    suspend fun progress(id: Long): Progress = withContext(Dispatchers.IO) {
        manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return@use null
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            Progress(when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> Status.DONE
                DownloadManager.STATUS_FAILED -> Status.FAILED
                DownloadManager.STATUS_RUNNING -> Status.RUNNING
                else -> Status.WAITING
            }, if (total > 0) (done * 100 / total).toInt() else 0)
        } ?: Progress(Status.FAILED, 0)
    }

    suspend fun remove(key: String) {
        val entry = library.offlineEntry(key) ?: return
        withContext(Dispatchers.IO) {
            manager.remove(entry.downloadId)
            File(dir(context), entry.fileName).delete()
        }
        library.deleteOffline(key)
    }

    companion object {
        fun dir(context: Context): File? = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
    }
}
