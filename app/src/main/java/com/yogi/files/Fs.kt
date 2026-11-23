package com.yogi.files

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class Kind(val emoji: String, val color: Int) {
    FOLDER("📁", 0xFFFFC94D.toInt()), IMAGE("🖼", 0xFF4CD48A.toInt()), VIDEO("🎬", 0xFFFF7A59.toInt()),
    AUDIO("🎵", 0xFFB57CFF.toInt()), DOC("📄", 0xFF4FA3FF.toInt()), PDF("📕", 0xFFFF5A5F.toInt()),
    APK("📦", 0xFF7BD88F.toInt()), ARCHIVE("🗜", 0xFFFFB04D.toInt()), OTHER("📎", 0xFF8C9AB3.toInt())
}

/** Files on the phone's storage: list, open, share, copy, move, rename and (recoverable) delete. */
object Fs {
    val root: File get() = Environment.getExternalStorageDirectory()
    val trash: File get() = File(root, ".YogiTrash")

    private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng")
    private val VIDEO = setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v")
    private val AUDIO = setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "mid")
    private val DOC = setOf("txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "csv", "rtf", "md", "json", "xml", "html")
    private val ARCH = setOf("zip", "rar", "7z", "tar", "gz", "xz")

    fun ext(f: File): String = f.name.substringAfterLast('.', "").lowercase(Locale.US)

    fun kind(f: File): Kind {
        if (f.isDirectory) return Kind.FOLDER
        val e = ext(f)
        return when {
            e in IMAGE -> Kind.IMAGE
            e in VIDEO -> Kind.VIDEO
            e in AUDIO -> Kind.AUDIO
            e == "pdf" -> Kind.PDF
            e == "apk" || e == "apks" || e == "xapk" -> Kind.APK
            e in ARCH -> Kind.ARCHIVE
            e in DOC -> Kind.DOC
            else -> Kind.OTHER
        }
    }

    fun mime(f: File): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(f)) ?: when (kind(f)) {
        Kind.APK -> "application/vnd.android.package-archive"
        else -> "*/*"
    }

    // ------------------------------------------------------------------ access

    fun hasAccess(ctx: Context): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun askAccess(a: Activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                a.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.packageName)))
            } catch (_: Exception) {
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) {}
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 7)
        }
    }

    // ------------------------------------------------------------------ list

    /** sort: 0 name · 1 size (big first) · 2 date (new first) — folders always first */
    fun list(dir: File, hidden: Boolean = Prefs.hidden, sort: Int = Prefs.sort): List<File> {
        val all = (dir.listFiles() ?: emptyArray()).filter { hidden || !it.name.startsWith(".") }
        val cmp: Comparator<File> = when (sort) {
            1 -> compareByDescending<File> { if (it.isDirectory) 0L else it.length() }.thenBy { it.name.lowercase() }
            2 -> compareByDescending { it.lastModified() }
            else -> compareBy { it.name.lowercase() }
        }
        return all.filter { it.isDirectory }.sortedWith(cmp) + all.filter { !it.isDirectory }.sortedWith(cmp)
    }

    fun count(dir: File): Int = (dir.list() ?: emptyArray()).count { Prefs.hidden || !it.startsWith(".") }

    /** Size of a folder and everything in it. */
    fun sizeOf(f: File): Long {
        if (!f.isDirectory) return f.length()
        var s = 0L
        val stack = ArrayDeque<File>()
        stack.add(f)
        while (stack.isNotEmpty()) {
            val d = stack.removeLast()
            for (c in d.listFiles() ?: continue) if (c.isDirectory) stack.add(c) else s += c.length()
        }
        return s
    }

    /** (total, free) bytes of the phone storage */
    fun storage(): Pair<Long, Long> = try {
        val s = StatFs(root.path)
        s.totalBytes to s.availableBytes
    } catch (_: Exception) { 0L to 0L }

    fun nice(f: File): String = f.absolutePath.removePrefix(root.absolutePath).ifEmpty { "/" }

    // ------------------------------------------------------------------ open / share

    fun uri(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)

    fun open(ctx: Context, f: File) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri(ctx, f), mime(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(Intent.createChooser(i, f.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            ctx.toast("No app can open this file")
        } catch (_: Exception) {
            ctx.toast("Can't open this file")
        }
    }

    fun share(ctx: Context, files: List<File>) {
        val fs = files.filter { it.isFile }
        if (fs.isEmpty()) { ctx.toast("Choose files, not folders"); return }
        val i = if (fs.size == 1) Intent(Intent.ACTION_SEND).setType(mime(fs[0])).putExtra(Intent.EXTRA_STREAM, uri(ctx, fs[0]))
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(fs.map { uri(ctx, it) }))
        val first = uri(ctx, fs[0])
        i.clipData = ClipData.newRawUri("", first).also { c -> fs.drop(1).forEach { c.addItem(ClipData.Item(uri(ctx, it))) } }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ change

    fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.') && !name.startsWith(".")) "." + name.substringAfterLast('.') else ""
        var n = 2
        while (f.exists()) f = File(dir, "$base ($n)$ext").also { n++ }
        return f
    }

    /** Copies a file or folder into [dir]. */
    fun copy(src: File, dir: File): Boolean = try {
        val dst = unique(dir, src.name)
        src.copyRecursively(dst, overwrite = false)
    } catch (_: Exception) { false }

    fun move(src: File, dir: File): Boolean {
        if (src.parentFile == dir) return true
        if (dir.absolutePath.startsWith(src.absolutePath + "/")) return false
        val dst = unique(dir, src.name)
        if (src.renameTo(dst)) return true
        return try {
            src.copyRecursively(dst, overwrite = false) && src.deleteRecursively()
        } catch (_: Exception) { false }
    }

    fun rename(f: File, name: String): File? {
        val n = name.trim()
        if (n.isEmpty() || n.contains('/')) return null
        val dst = File(f.parentFile, n)
        if (dst.exists()) return null
        return if (f.renameTo(dst)) dst else null
    }

    /** Moves to Yogi's trash (restorable from Home → Trash). */
    fun toTrash(f: File): Boolean {
        trash.mkdirs()
        File(trash, ".nomedia").let { if (!it.exists()) try { it.createNewFile() } catch (_: Exception) {} }
        val dst = unique(trash, System.currentTimeMillis().toString() + "_" + f.name)
        val ok = f.renameTo(dst) || (try { f.copyRecursively(dst) && f.deleteRecursively() } catch (_: Exception) { false })
        if (ok) {
            val o = Store.obj("trash")
            o.put(dst.name, f.absolutePath)
            Store.setObj("trash", o)
        }
        return ok
    }

    fun trashed(): List<File> = (trash.listFiles() ?: emptyArray()).filter { it.name != ".nomedia" }.sortedByDescending { it.lastModified() }

    fun originalOf(t: File): String = Store.obj("trash").optString(t.name, "")

    fun restore(t: File): Boolean {
        val orig = File(originalOf(t).ifEmpty { File(root, "Download/" + t.name.substringAfter('_')).absolutePath })
        orig.parentFile?.mkdirs()
        val dst = if (orig.exists()) unique(orig.parentFile ?: root, orig.name) else orig
        val ok = t.renameTo(dst)
        if (ok) Store.setObj("trash", Store.obj("trash").also { it.remove(t.name) })
        return ok
    }

    fun emptyTrash() {
        for (t in trashed()) t.deleteRecursively()
        Store.setObj("trash", JSONObject())
    }

    /** Asks Android to re-index media after changes, so galleries update. */
    fun rescan(ctx: Context, files: List<File>) {
        try {
            android.media.MediaScannerConnection.scanFile(ctx, files.map { it.absolutePath }.toTypedArray(), null, null)
        } catch (_: Exception) {
        }
    }
}

object Prefs {
    val hidden: Boolean get() = try { Store.bool("hidden", false) } catch (_: Throwable) { false }
    val sort: Int get() = try { Store.int("sort", 0) } catch (_: Throwable) { 0 }
    val grid: Boolean get() = try { Store.bool("grid", false) } catch (_: Throwable) { false }
}
