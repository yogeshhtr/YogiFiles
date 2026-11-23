package com.yogi.files

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Private vault: files are moved into Yogi Files' own private storage, where galleries and other apps can't
 * see them, behind a PIN. Note: uninstalling the app deletes the vault, so restore files first.
 */
object Vault {
    fun dir(ctx: Context): File = File(ctx.filesDir, "vault").also { it.mkdirs() }

    fun hasPin(): Boolean = Store.str("vault_pin").isNotEmpty()

    private fun hash(pin: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(("yogi-files-" + pin).toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun setPin(pin: String) = Store.setStr("vault_pin", hash(pin))
    fun check(pin: String): Boolean = hasPin() && hash(pin) == Store.str("vault_pin")

    fun list(ctx: Context): List<File> = (dir(ctx).listFiles() ?: emptyArray()).sortedByDescending { it.lastModified() }

    /** Where the file came from (to put it back). */
    fun origin(f: File): String = Store.obj("vault_index").optString(f.name, "")

    fun hide(ctx: Context, f: File): Boolean {
        val dst = Fs.unique(dir(ctx), f.name)
        val ok = f.renameTo(dst) || (try { f.copyRecursively(dst) && f.deleteRecursively() } catch (_: Exception) { false })
        if (ok) {
            val o = Store.obj("vault_index")
            o.put(dst.name, f.absolutePath)
            Store.setObj("vault_index", o)
            Fs.rescan(ctx, listOf(f))
        }
        return ok
    }

    fun restore(ctx: Context, f: File): File? {
        val orig = File(origin(f).ifEmpty { File(Fs.root, "Download/" + f.name).absolutePath })
        val parent = orig.parentFile ?: Fs.root
        parent.mkdirs()
        val dst = if (orig.exists()) Fs.unique(parent, orig.name) else orig
        val ok = try { f.copyRecursively(dst) && f.deleteRecursively() } catch (_: Exception) { false }
        if (!ok) return null
        val o: JSONObject = Store.obj("vault_index")
        o.remove(f.name)
        Store.setObj("vault_index", o)
        Fs.rescan(ctx, listOf(dst))
        return dst
    }
}
