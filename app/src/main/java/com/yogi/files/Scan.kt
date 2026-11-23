package com.yogi.files

import android.content.Context
import android.provider.MediaStore
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Category lists from Android's media index (fast: no walking the storage). */
object Media {
    const val IMAGES = 0
    const val VIDEOS = 1
    const val AUDIO = 2
    const val DOCS = 3
    const val APKS = 4
    const val RECENT = 5

    @Suppress("DEPRECATION")
    fun query(ctx: Context, what: Int, limit: Int = 2000): List<File> {
        val uri = MediaStore.Files.getContentUri("external")
        val col = MediaStore.Files.FileColumns.DATA
        val (sel, args) = when (what) {
            IMAGES -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            VIDEOS -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            AUDIO -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
            DOCS -> "($col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ? OR $col LIKE ?)" to
                arrayOf("%.pdf", "%.doc", "%.docx", "%.xls", "%.xlsx", "%.ppt", "%.pptx", "%.txt", "%.csv")
            APKS -> "$col LIKE ?" to arrayOf("%.apk")
            else -> "${MediaStore.Files.FileColumns.SIZE}>0 AND ${MediaStore.Files.FileColumns.MEDIA_TYPE}!=0" to null
        }
        val out = ArrayList<File>()
        try {
            ctx.contentResolver.query(uri, arrayOf(col), sel, args, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val p = c.getString(0) ?: continue
                    if (p.contains("/.YogiTrash/")) continue
                    val f = File(p)
                    if (f.isFile) out.add(f)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }
}

/** Everything the cleaner found. */
class CleanResult {
    val big = ArrayList<File>()
    /** groups of identical files (newest first in each group) */
    val dupes = ArrayList<List<File>>()
    val oldDownloads = ArrayList<File>()
    val apks = ArrayList<File>()
    val emptyFolders = ArrayList<File>()
    /** WhatsApp media folders: (name, files) */
    val whatsapp = ArrayList<Pair<String, List<File>>>()
    var files = 0
}

/** Walks the storage once and finds what can be cleaned. Runs in the background; [progress] gets the files seen. */
object Cleaner {
    @Volatile var cancel = false

    fun scan(progress: (Int) -> Unit): CleanResult {
        cancel = false
        val r = CleanResult()
        val root = Fs.root
        val all = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty() && !cancel) {
            val d = stack.removeLast()
            val kids = d.listFiles() ?: continue
            if (kids.isEmpty() && d != root) r.emptyFolders.add(d)
            for (c in kids) {
                if (c.isDirectory) {
                    val n = c.name
                    // system and app-private folders are off limits; our trash is cleaned separately
                    if (n == ".YogiTrash") continue
                    if (c.absolutePath == File(root, "Android/data").absolutePath || c.absolutePath == File(root, "Android/obb").absolutePath) continue
                    stack.add(c)
                } else {
                    all.add(c)
                    if (all.size % 500 == 0) progress(all.size)
                }
            }
        }
        r.files = all.size
        val now = System.currentTimeMillis()
        val dl = File(root, "Download").absolutePath + "/"
        for (f in all) {
            val len = f.length()
            if (len >= 50L * 1024 * 1024) r.big.add(f)
            if (f.absolutePath.startsWith(dl) && now - f.lastModified() > 90L * 86400000) r.oldDownloads.add(f)
            if (Fs.ext(f) == "apk") r.apks.add(f)
        }
        r.big.sortByDescending { it.length() }
        r.oldDownloads.sortByDescending { it.length() }
        r.apks.sortByDescending { it.length() }

        // duplicates: same size → same start/end bytes → same full hash
        val bySize = all.filter { it.length() >= 100 * 1024 && !it.name.startsWith(".") }.groupBy { it.length() }.values.filter { it.size > 1 }
        for (g in bySize) {
            if (cancel) break
            val quick = g.groupBy { quickHash(it) }.values.filter { it.size > 1 }
            for (q in quick) {
                val full = if (q[0].length() <= 300L * 1024 * 1024) q.groupBy { fullHash(it) }.values.filter { it.size > 1 } else listOf(q)
                for (same in full) r.dupes.add(same.sortedByDescending { it.lastModified() })
            }
        }
        r.dupes.sortByDescending { it[0].length() * (it.size - 1) }

        // WhatsApp (new and old location)
        for (base in listOf(File(root, "Android/media/com.whatsapp/WhatsApp/Media"), File(root, "WhatsApp/Media"))) {
            if (!base.isDirectory) continue
            for (sub in base.listFiles() ?: continue) {
                if (!sub.isDirectory) continue
                val p = sub.absolutePath + "/"
                val fs = all.filter { it.absolutePath.startsWith(p) && it.name != ".nomedia" }
                if (fs.isNotEmpty()) r.whatsapp.add(sub.name.removePrefix("WhatsApp ") to fs.sortedByDescending { it.length() })
            }
        }
        r.whatsapp.sortByDescending { p -> p.second.sumOf { it.length() } }
        return r
    }

    private fun quickHash(f: File): String = try {
        val md = MessageDigest.getInstance("MD5")
        RandomAccessFile(f, "r").use { raf ->
            val buf = ByteArray(65536)
            val n = raf.read(buf)
            if (n > 0) md.update(buf, 0, n)
            if (raf.length() > buf.size * 2) {
                raf.seek(raf.length() - buf.size)
                val m = raf.read(buf)
                if (m > 0) md.update(buf, 0, m)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { f.absolutePath }

    private fun fullHash(f: File): String = try {
        val md = MessageDigest.getInstance("MD5")
        f.inputStream().buffered(1 shl 16).use { s ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = s.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { f.absolutePath }
}
