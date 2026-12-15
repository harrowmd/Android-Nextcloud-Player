package com.manytwo.ncplayer

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.io.File

/** Paths of files on the phone start with this, so they never clash with Nextcloud paths in history or stats. */
const val LOCAL = "local:"

fun isLocal(p: String) = p.startsWith(LOCAL)

/** Helper lists at the top of local storage (not real folders). */
const val LOCAL_RECENT = LOCAL + "#recent"
const val LOCAL_FOLDERS = LOCAL + "#folders"

fun isHelper(p: String) = p == LOCAL_RECENT || p == LOCAL_FOLDERS

/** An audio or video file from Android's media index. [added] and [modified] are in ms. */
data class MediaFile(val path: String, val mime: String, val size: Long, val added: Long, val modified: Long) {
    val name get() = path.substringAfterLast('/')
    val folder get() = path.substringBeforeLast('/')
    val isVideo get() = mime.startsWith("video/")
}

/** A folder holding media files: how many of each, and when the newest one arrived. */
data class MediaFolder(val path: String, val audio: Int, val video: Int, val size: Long, val newest: Long)

/** Browses the phone's own storage (phone memory and SD card) with plain file access. */
object LocalStorage {
    /** (name, absolute path) of each mounted volume, e.g. ("Internal shared storage", "/storage/emulated/0"). */
    fun roots(context: Context): List<Pair<String, String>> {
        val sm = context.getSystemService(StorageManager::class.java)
        val vols = if (Build.VERSION.SDK_INT >= 30) sm.storageVolumes.mapNotNull { v ->
            v.directory?.takeIf { v.state == Environment.MEDIA_MOUNTED }?.let {
                // A card's own label (e.g. "disk") says little on its own: call it an SD card.
                val d = v.getDescription(context)
                (if (v.isRemovable && !d.contains("SD", ignoreCase = true)) "SD card ($d)" else d) to it.path
            }
        } else emptyList()
        return vols.ifEmpty { listOf("Phone storage" to Environment.getExternalStorageDirectory().path) }
    }

    /**
     * Every audio and video file on the phone (all volumes), from Android's media index, so it is quick
     * however scattered they are. Hidden folders (".something") are left out, as in browsing.
     */
    @Suppress("DEPRECATION")
    fun mediaFiles(context: Context): List<MediaFile> {
        val out = ArrayList<MediaFile>()
        val cols = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_MODIFIED)
        for ((uri, kind) in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "audio/", MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video/")) {
            runCatching {
                context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val path = c.getString(0) ?: continue
                        if ("/." in path) continue
                        val mime = c.getString(1)?.takeIf { it.startsWith(kind) } ?: kind
                        out += MediaFile(path, mime, c.getLong(2), c.getLong(3) * 1000, c.getLong(4) * 1000)
                    }
                }
            }.onFailure { AppLog.log("media index ($kind) failed: $it") }
        }
        return out
    }

    /** Folders that hold media files, the one with the newest arrival first. */
    fun mediaFolders(files: List<MediaFile>): List<MediaFolder> =
        files.groupBy { it.folder }.map { (dir, l) ->
            MediaFolder(dir, l.count { !it.isVideo }, l.count { it.isVideo }, l.sumOf { it.size }, l.maxOf { it.added })
        }.sortedByDescending { it.newest }

    /** The newest arrivals (downloaded, recorded, copied on), newest first; files since deleted are left out. */
    fun recent(files: List<MediaFile>, limit: Int = 200): List<MediaFile> =
        files.sortedByDescending { it.added }.asSequence().filter { File(it.path).isFile }.take(limit).toList()

    /** Folder contents, or null if it can't be read. Hidden (dot) files are left out. */
    fun list(path: String): List<Entry>? =
        File(path.removePrefix(LOCAL)).listFiles()?.filter { !it.name.startsWith(".") }?.map {
            Entry(it.name, it.isDirectory, if (it.isFile) it.length() else 0, it.lastModified(), "")
        }

    /** Files and folders below [path] whose names match [filter]; stops after [limit] results or 20,000 entries looked at. */
    fun search(path: String, filter: String, limit: Int = 200): List<Pair<String, Entry>> {
        val out = ArrayList<Pair<String, Entry>>()
        var seen = 0
        File(path.removePrefix(LOCAL)).walkTopDown().maxDepth(8)
            .onEnter { !it.name.startsWith(".") }
            .drop(1)
            .forEach { f ->
                if (out.size >= limit || ++seen > 20_000) return out
                if (!f.name.startsWith(".") && matches(f.name, filter))
                    out += (LOCAL + f.path) to Entry(f.name, f.isDirectory, if (f.isFile) f.length() else 0, f.lastModified(), "")
            }
        return out
    }
}
