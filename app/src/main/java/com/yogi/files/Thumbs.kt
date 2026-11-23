package com.yogi.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Small previews for photos and videos, made in the background and kept in memory. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(f: File, iv: ImageView, px: Int, onDone: (Boolean) -> Unit) {
        val key = f.absolutePath + "|" + f.lastModified() + "|" + px
        iv.tag = key
        cache.get(key)?.let { iv.setImageBitmap(it); onDone(true); return }
        iv.setImageDrawable(null)
        onDone(false)
        pool.execute {
            val b = try { make(f, px) } catch (_: Throwable) { null }
            if (b != null) cache.put(key, b)
            main.post {
                if (iv.tag == key && b != null) {
                    iv.setImageBitmap(b)
                    onDone(true)
                }
            }
        }
    }

    private fun make(f: File, px: Int): Bitmap? {
        val k = Fs.kind(f)
        if (Build.VERSION.SDK_INT >= 29) {
            return when (k) {
                Kind.IMAGE -> ThumbnailUtils.createImageThumbnail(f, Size(px, px), null)
                Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(f, Size(px, px), null)
                else -> null
            }
        }
        @Suppress("DEPRECATION")
        return when (k) {
            Kind.IMAGE -> {
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                BitmapFactory.decodeFile(f.path, o)
                var s = 1
                while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
            }
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(f.path, android.provider.MediaStore.Images.Thumbnails.MINI_KIND)
            else -> null
        }
    }
}
