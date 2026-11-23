package com.yogi.files

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var content: FrameLayout
    private lateinit var bar: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var tab = 0

    /** files waiting to be pasted, and whether they are cut (move) or copied */
    private var clip: List<File> = emptyList()
    private var clipCut = false
    /** the folder shown in Files */
    private var cwd: File = Fs.root
    /** a list opened from Home (category, trash) — null = Home itself */
    private var homeList: Pair<String, () -> List<File>>? = null
    private var vaultOpen = false
    private var lastClean: CleanResult? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.CARD
        val root = vbox()
        root.setBackgroundColor(C.BG)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        bar = hbox()
        bar.setBackgroundColor(C.CARD)
        bar.setPadding(0, dp(4), 0, dp(6))
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        show(0)
    }

    override fun onResume() {
        super.onResume()
        // back from the "All files access" screen
        if (Fs.hasAccess(this) && Store.bool("needs_refresh", false)) {
            Store.setBool("needs_refresh", false)
            show(tab)
        }
    }

    override fun onDestroy() {
        WifiShare.stop()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            selection.isNotEmpty() -> { selection.clear(); show(tab) }
            tab == 0 && homeList != null -> { homeList = null; show(0) }
            tab == 1 && cwd.absolutePath != Fs.root.absolutePath -> { cwd = cwd.parentFile ?: Fs.root; show(1) }
            tab != 0 -> show(0)
            else -> super.onBackPressed()
        }
    }

    private fun drawBar() {
        bar.removeAllViews()
        val items = listOf("🏠" to "Home", "📁" to "Files", "🧹" to "Clean", "🔒" to "Vault", "💻" to "PC")
        for ((i, it) in items.withIndex()) {
            val col = vbox()
            col.gravity = Gravity.CENTER
            col.addView(label(it.first, 20f).apply { gravity = Gravity.CENTER })
            col.addView(label(it.second, 11f, if (i == tab) C.BLUE else C.SUB, i == tab).apply { gravity = Gravity.CENTER })
            col.setPadding(0, dp(4), 0, dp(2))
            col.setOnClickListener {
                if (i == tab && i == 0) homeList = null
                if (i != 3) vaultOpen = false
                selection.clear()
                show(i)
            }
            bar.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
    }

    private fun show(i: Int) {
        if (tab == 4 && i != 4) { WifiShare.stop(); WifiShare.log = null }
        tab = i
        drawBar()
        content.removeAllViews()
        if (!Fs.hasAccess(this) && i != 3) { noAccess(); return }
        when (i) {
            0 -> if (homeList != null) categoryList() else home()
            1 -> browse()
            2 -> clean()
            3 -> vault()
            else -> pc()
        }
    }

    private fun scroll(): LinearLayout {
        val sv = ScrollView(this)
        val col = vbox()
        col.setPadding(0, dp(28), 0, dp(24))
        sv.addView(col)
        content.addView(sv)
        return col
    }

    private fun header(big: String, small: String = ""): View = vbox().apply {
        setPadding(dp(20), dp(6), dp(20), dp(8))
        addView(label(big, 28f, C.TEXT, true))
        if (small.isNotEmpty()) addView(label(small, 13f, C.SUB))
    }

    private fun section(s: String): View = label(s, 12f, C.SUB, true).apply { setPadding(dp(22), dp(14), dp(22), dp(2)) }

    private fun bg(work: () -> Unit) { Thread { try { work() } catch (_: Throwable) {} }.start() }

    // ===================================================================== access

    private fun noAccess() {
        val col = scroll()
        col.addView(header("Yogi Files", "Files, cleaner, vault and PC transfer"))
        val c = card()
        c.addView(label("📂 Allow access to your files", 18f, C.TEXT, true))
        c.addView(label("Yogi Files needs “All files access” to show, clean and move your files. Nothing ever leaves your phone " +
            "unless you send it yourself.", 14f, C.SUB).lin(t = dp(6), b = dp(12)))
        c.addView(button("Allow access") {
            Store.setBool("needs_refresh", true)
            Fs.askAccess(this)
        })
        col.addView(c)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(req, perms, res)
        show(tab)
    }

    // ===================================================================== home

    private fun home() {
        val col = scroll()
        col.addView(header("Yogi Files"))
        val (total, free) = Fs.storage()
        val used = total - free
        val st = card()
        st.addView(label("Phone storage", 13f, C.SUB, true))
        st.addView(label(size(used) + " used", 24f, C.TEXT, true).lin(t = dp(2)))
        val barBg = FrameLayout(this)
        barBg.background = rounded(C.CARD2, dpf(6f))
        val fill = View(this)
        fill.background = rounded(if (total > 0 && free * 10 < total) C.RED else C.BLUE, dpf(6f))
        barBg.addView(fill, FrameLayout.LayoutParams(0, MATCH))
        st.addView(barBg.lin(MATCH, dp(12), t = dp(10), b = dp(6)))
        barBg.post { fill.layoutParams = FrameLayout.LayoutParams(if (total > 0) (barBg.width * used / total).toInt() else 0, MATCH) }
        st.addView(label(size(free) + " free of " + size(total), 13f, C.SUB))
        col.addView(st)

        col.addView(section("CATEGORIES"))
        val cats: List<Triple<String, String, () -> List<File>>> = listOf(
            Triple("🖼", "Images") { Media.query(this, Media.IMAGES) }, Triple("🎬", "Videos") { Media.query(this, Media.VIDEOS) },
            Triple("🎵", "Audio") { Media.query(this, Media.AUDIO) }, Triple("📄", "Documents") { Media.query(this, Media.DOCS) },
            Triple("📦", "APKs") { Media.query(this, Media.APKS) },
            Triple("⬇️", "Downloads") { Fs.list(File(Fs.root, "Download"), sort = 2) },
            Triple("💬", "WhatsApp") {
                val a = File(Fs.root, "Android/media/com.whatsapp/WhatsApp/Media")
                val b = File(Fs.root, "WhatsApp/Media")
                Fs.list(if (a.isDirectory) a else b)
            },
            Triple("🗑", "Trash") { Fs.trashed() })
        var row: LinearLayout? = null
        for ((i, c) in cats.withIndex()) {
            if (i % 4 == 0) {
                row = hbox()
                col.addView(row.lin(l = dp(10), r = dp(10)))
            }
            val cell = vbox()
            cell.gravity = Gravity.CENTER
            cell.background = ripple(C.CARD, 18f)
            cell.setPadding(0, dp(14), 0, dp(12))
            cell.addView(label(c.first, 26f).apply { gravity = Gravity.CENTER })
            cell.addView(label(c.second, 12f, C.TEXT).apply { gravity = Gravity.CENTER }.lin(t = dp(4)))
            cell.setOnClickListener {
                if (c.second == "WhatsApp" || c.second == "Downloads") {
                    cwd = if (c.second == "Downloads") File(Fs.root, "Download")
                    else File(Fs.root, "Android/media/com.whatsapp/WhatsApp/Media").let { if (it.isDirectory) it else File(Fs.root, "WhatsApp/Media") }
                    show(1)
                } else {
                    homeList = c.second to c.third
                    show(0)
                }
            }
            row?.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }

        val cl = card(0xFF16263A.toInt())
        cl.addView(label("🧹  Free up space", 17f, C.TEXT, true))
        cl.addView(label("Find big files, duplicates, old downloads, APKs and WhatsApp media.", 13f, C.SUB).lin(t = dp(2)))
        cl.setOnClickListener { show(2) }
        col.addView(cl)

        col.addView(section("RECENT"))
        val rc = card()
        col.addView(rc)
        rc.addView(label("…", 14f, C.SUB))
        bg {
            val recent = Media.query(this, Media.RECENT, 12)
            h.post {
                if (tab != 0 || homeList != null) return@post
                rc.removeAllViews()
                if (recent.isEmpty()) rc.addView(label("Nothing yet", 14f, C.SUB))
                for (f in recent) rc.addView(fileRow(f, compact = true).apply { setOnClickListener { Fs.open(this@MainActivity, f) } })
            }
        }
    }

    private fun categoryList() {
        val (title, load) = homeList ?: return
        val trash = title == "Trash"
        val col = vbox()
        col.setPadding(0, dp(28), 0, 0)
        content.addView(col)
        val head = hbox()
        head.setPadding(dp(8), 0, dp(16), 0)
        head.addView(label("‹", 30f, C.BLUE, true).apply { setPadding(dp(12), 0, dp(12), 0); setOnClickListener { homeList = null; show(0) } })
        val tt = label(title, 24f, C.TEXT, true)
        head.addView(tt.lin(0, WRAP, 1f))
        if (trash) head.addView(label("Empty", 14f, C.RED, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Empty the trash?")
                    .setMessage("Files in the trash are deleted for good.")
                    .setPositiveButton("Empty") { _, _ -> bg { Fs.emptyTrash(); h.post { show(0) } } }
                    .setNegativeButton("Cancel", null).show()
            }
        })
        col.addView(head)
        val list = fileList(emptyList(), trash = trash)
        col.addView(list.view, LinearLayout.LayoutParams(MATCH, 0, 1f))
        tt.text = "$title  …"
        bg {
            val files = load()
            val total = files.sumOf { if (it.isFile) it.length() else 0L }
            h.post {
                if (homeList?.first != title) return@post
                tt.text = title
                list.set(files, "${files.size} items · ${size(total)}")
            }
        }
    }

    // ===================================================================== files

    private val selection = LinkedHashSet<File>()

    /** A scrolling list of files with selection, actions and (for folders) navigation. */
    private inner class FileList(var items: List<File>, val browse: Boolean, val trash: Boolean) {
        val view = vbox()
        val info = label("", 12f, C.SUB).apply { setPadding(dp(20), 0, dp(20), dp(4)) }
        val actions = hbox()
        val rv = RecyclerView(this@MainActivity)
        val adapter = Adapter()

        init {
            view.addView(info)
            actions.setPadding(dp(10), 0, dp(10), dp(4))
            view.addView(HorizontalScrollView(this@MainActivity).apply { isHorizontalScrollBarEnabled = false; addView(actions) })
            rv.layoutManager = LinearLayoutManager(this@MainActivity)
            rv.adapter = adapter
            rv.itemAnimator = null
            rv.setHasFixedSize(true)
            view.addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))
            drawActions()
        }

        fun set(list: List<File>, text: String) {
            items = list
            info.text = text
            adapter.notifyDataSetChanged()
        }

        fun drawActions() {
            actions.removeAllViews()
            if (selection.isEmpty()) {
                if (browse && clip.isNotEmpty()) {
                    actions.addView(chip((if (clipCut) "📥 Move here (" else "📋 Paste here (") + clip.size + ")", true) { paste() })
                    actions.addView(chip("✕", false) { clip = emptyList(); drawActions() })
                }
                if (browse) {
                    actions.addView(chip("＋ Folder", false) { newFolder() })
                    actions.addView(chip("⇅ " + listOf("Name", "Size", "Date")[Prefs.sort], false) {
                        Store.setInt("sort", (Prefs.sort + 1) % 3); show(1)
                    })
                    actions.addView(chip(if (Prefs.hidden) "👁 Hidden: on" else "👁 Hidden: off", false) {
                        Store.setBool("hidden", !Prefs.hidden); show(1)
                    })
                    actions.addView(chip("🔍 Search", false) { search() })
                }
                return
            }
            actions.addView(chip("${selection.size} selected", true) {})
            if (trash) {
                actions.addView(chip("↩ Restore", false) { act { f -> Fs.restore(f) } })
                actions.addView(chip("🗑 Delete for good", false) { confirmDelete(permanent = true) })
            } else {
                actions.addView(chip("📋 Copy", false) { clip = selection.toList(); clipCut = false; done("Open a folder and tap Paste") })
                actions.addView(chip("✂️ Move", false) { clip = selection.toList(); clipCut = true; done("Open a folder and tap Move here") })
                actions.addView(chip("📤 Share", false) { Fs.share(this@MainActivity, selection.toList()) })
                if (selection.size == 1) actions.addView(chip("✎ Rename", false) { rename(selection.first()) })
                actions.addView(chip("🔒 Vault", false) { toVault() })
                actions.addView(chip("🗑 Delete", false) { confirmDelete(permanent = false) })
                actions.addView(chip("ⓘ", false) { details() })
            }
            actions.addView(chip("All", false) { selection.addAll(items); refresh() })
            actions.addView(chip("✕", false) { selection.clear(); refresh() })
        }

        fun refresh() {
            drawActions()
            adapter.notifyDataSetChanged()
        }

        private fun done(msg: String) {
            selection.clear()
            toast(msg)
            if (tab != 1) show(1) else refresh()
        }

        private fun act(op: (File) -> Boolean) {
            val list = selection.toList()
            selection.clear()
            bg {
                val ok = list.count { op(it) }
                h.post { toast("$ok of ${list.size} done"); show(tab) }
            }
        }

        private fun confirmDelete(permanent: Boolean) {
            val n = selection.size
            AlertDialog.Builder(this@MainActivity)
                .setTitle(if (permanent) "Delete $n for good?" else "Move $n to the trash?")
                .setMessage(if (permanent) "This can't be undone." else "You can restore them from Home → Trash.")
                .setPositiveButton("Delete") { _, _ ->
                    val list = selection.toList()
                    act { f -> if (permanent) f.deleteRecursively() else Fs.toTrash(f) }
                    Fs.rescan(this@MainActivity, list)
                }
                .setNegativeButton("Cancel", null).show()
        }

        private fun toVault() {
            if (!Vault.hasPin()) { toast("Set a vault PIN first (Vault tab)"); return }
            val list = selection.filter { it.isFile }
            selection.clear()
            bg {
                val ok = list.count { Vault.hide(this@MainActivity, it) }
                h.post { toast("$ok moved to the vault"); show(tab) }
            }
        }

        private fun details() {
            val list = selection.toList()
            bg {
                val total = list.sumOf { Fs.sizeOf(it) }
                val text = if (list.size == 1) {
                    val f = list[0]
                    "📍 ${Fs.nice(f)}\n📏 ${size(total)}\n🕒 ${date(f.lastModified())}" + if (f.isDirectory) "\n📁 ${Fs.count(f)} items" else ""
                } else "${list.size} items\n📏 ${size(total)}"
                h.post { AlertDialog.Builder(this@MainActivity).setTitle(list.first().name).setMessage(text).setPositiveButton("OK", null).show() }
            }
        }

        private fun paste() {
            val list = clip
            val cut = clipCut
            val dir = cwd
            clip = emptyList()
            toast(if (cut) "Moving…" else "Copying…")
            bg {
                val ok = list.count { if (cut) Fs.move(it, dir) else Fs.copy(it, dir) }
                Fs.rescan(this@MainActivity, list + dir.listFiles().orEmpty().toList())
                h.post { toast("$ok of ${list.size} " + if (cut) "moved" else "copied"); show(1) }
            }
        }

        private fun newFolder() {
            ask("New folder", "Folder name", "") { name ->
                val f = File(cwd, name.trim())
                if (name.isBlank() || f.exists() || !f.mkdirs()) toast("Couldn't make that folder") else show(1)
            }
        }

        private fun rename(f: File) {
            ask("Rename", "New name", f.name) { name ->
                if (Fs.rename(f, name) == null) toast("Couldn't rename") else { selection.clear(); Fs.rescan(this@MainActivity, listOf(f)); show(tab) }
            }
        }

        inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                val v = fileRow(null, compact = false)
                v.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                return object : RecyclerView.ViewHolder(v) {}
            }
            override fun onBindViewHolder(vh: RecyclerView.ViewHolder, pos: Int) {
                val f = items[pos]
                bindRow(vh.itemView as LinearLayout, f, selection.contains(f), selection.isNotEmpty(), trash)
                vh.itemView.setOnClickListener {
                    when {
                        selection.isNotEmpty() -> { if (!selection.remove(f)) selection.add(f); refresh() }
                        trash -> { selection.add(f); refresh() }
                        f.isDirectory && browse -> { cwd = f; show(1) }
                        f.isDirectory -> { cwd = f; show(1) }
                        else -> Fs.open(this@MainActivity, f)
                    }
                }
                vh.itemView.setOnLongClickListener {
                    if (!selection.remove(f)) selection.add(f)
                    refresh()
                    true
                }
            }
        }
    }

    private fun fileList(items: List<File>, browse: Boolean = false, trash: Boolean = false) = FileList(items, browse, trash)

    /** row: [thumbnail or emoji] name / details [✓] */
    private fun fileRow(f: File?, compact: Boolean): LinearLayout {
        val r = hbox()
        r.background = ripple(0x00000000, 14f)
        r.setPadding(dp(if (compact) 0 else 16), dp(8), dp(16), dp(8))
        val box = FrameLayout(this)
        box.background = rounded(C.CARD2, dpf(12f))
        box.clipToOutline = true
        val emoji = label("", 22f).apply { gravity = Gravity.CENTER }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(emoji, FrameLayout.LayoutParams(MATCH, MATCH))
        box.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        r.addView(box, LinearLayout.LayoutParams(dp(46), dp(46)))
        val mid = vbox()
        val name = label("", 15f, C.TEXT, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        val sub = label("", 12f, C.SUB).apply { maxLines = 1 }
        mid.addView(name)
        mid.addView(sub)
        r.addView(mid.lin(0, WRAP, 1f, l = dp(12)))
        val check = label("", 16f, Color.BLACK, true).apply { gravity = Gravity.CENTER }
        r.addView(check, LinearLayout.LayoutParams(dp(26), dp(26)))
        if (f != null) bindRow(r, f, false, false, false)
        return r
    }

    private fun bindRow(r: LinearLayout, f: File, checked: Boolean, selecting: Boolean, trash: Boolean) {
        val box = r.getChildAt(0) as FrameLayout
        val emoji = box.getChildAt(0) as TextView
        val iv = box.getChildAt(1) as ImageView
        val mid = r.getChildAt(1) as LinearLayout
        val name = mid.getChildAt(0) as TextView
        val sub = mid.getChildAt(1) as TextView
        val check = r.getChildAt(2) as TextView
        val k = Fs.kind(f)
        emoji.text = k.emoji
        if (k == Kind.IMAGE || k == Kind.VIDEO) Thumbs.load(f, iv, dp(46)) { emoji.visibility = if (it) View.INVISIBLE else View.VISIBLE }
        else { iv.tag = null; iv.setImageDrawable(null); emoji.visibility = View.VISIBLE }
        name.text = if (trash) f.name.substringAfter('_') else f.name
        sub.text = if (trash) "from " + Fs.originalOf(f).removePrefix(Fs.root.absolutePath).substringBeforeLast('/').ifEmpty { "/" }
        else if (f.isDirectory) "${Fs.count(f)} items · ${date(f.lastModified())}" else "${size(f.length())} · ${date(f.lastModified())}"
        check.visibility = if (selecting) View.VISIBLE else View.GONE
        check.text = if (checked) "✓" else ""
        check.background = if (checked) rounded(C.BLUE, dpf(13f)) else rounded(0x00000000, dpf(13f), dp(2), C.SUB)
        r.setBackgroundColor(if (checked) 0x224FA3FF else 0x00000000)
    }

    private fun ask(title: String, hint: String, value: String, onOk: (String) -> Unit) {
        val e = EditText(this).apply {
            this.hint = hint
            setText(value)
            inputType = InputType.TYPE_CLASS_TEXT
            setSelection(value.substringBeforeLast('.', value).length.coerceAtMost(value.length))
        }
        AlertDialog.Builder(this).setTitle(title)
            .setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) })
            .setPositiveButton("OK") { _, _ -> onOk(e.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun browse() {
        val col = vbox()
        col.setPadding(0, dp(28), 0, 0)
        content.addView(col)
        val head = hbox()
        head.setPadding(dp(8), 0, dp(16), dp(2))
        val atRoot = cwd.absolutePath == Fs.root.absolutePath
        if (!atRoot) head.addView(label("‹", 30f, C.BLUE, true).apply {
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { cwd = cwd.parentFile ?: Fs.root; selection.clear(); show(1) }
        })
        head.addView(label(if (atRoot) "Phone storage" else cwd.name, 24f, C.TEXT, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (atRoot) setPadding(dp(12), 0, 0, 0)
        }.lin(0, WRAP, 1f))
        col.addView(head)
        // breadcrumbs
        val crumbs = hbox()
        crumbs.setPadding(dp(14), 0, dp(14), dp(4))
        val parts = ArrayList<File>()
        var p: File? = cwd
        while (p != null && p.absolutePath.startsWith(Fs.root.absolutePath)) { parts.add(0, p); if (p.absolutePath == Fs.root.absolutePath) break; p = p.parentFile }
        for ((i, f) in parts.withIndex()) {
            crumbs.addView(label((if (i == 0) "📱 Storage" else f.name) + if (i < parts.size - 1) "  ›  " else "", 12f,
                if (i == parts.size - 1) C.BLUE else C.SUB).apply { setOnClickListener { cwd = f; selection.clear(); show(1) } })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(crumbs)
            post { fullScroll(View.FOCUS_RIGHT) }
        })
        val list = fileList(emptyList(), browse = true)
        col.addView(list.view, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val dir = cwd
        bg {
            val files = Fs.list(dir)
            h.post { if (tab == 1 && cwd == dir) list.set(files, "${files.size} items") }
        }
    }

    private fun search() {
        ask("Search all files", "Name contains…", "") { q ->
            val ql = q.trim().lowercase()
            if (ql.length < 2) return@ask
            homeList = "🔍 $q" to {
                val out = ArrayList<File>()
                val stack = ArrayDeque<File>()
                stack.add(Fs.root)
                while (stack.isNotEmpty() && out.size < 500) {
                    val d = stack.removeLast()
                    for (c in d.listFiles() ?: continue) {
                        if (c.name.startsWith(".") && !Prefs.hidden) continue
                        if (c.name.lowercase().contains(ql)) out.add(c)
                        if (c.isDirectory && c.absolutePath != File(Fs.root, "Android/data").absolutePath) stack.add(c)
                    }
                }
                out.sortedByDescending { it.lastModified() }
            }
            show(0)
        }
    }

    // ===================================================================== cleaner

    private fun clean() {
        val col = scroll()
        col.addView(header("Clean up", "Find what takes space. Nothing is deleted until you choose."))
        val r = lastClean
        if (r == null) {
            val c = card()
            val status = label("Scans your storage for big files, duplicates, old downloads, APKs, empty folders and WhatsApp media.", 14f, C.SUB)
            c.addView(status)
            c.addView(button("Scan now") {
                status.text = "Scanning… 0 files"
                bg {
                    val res = Cleaner.scan { n -> h.post { status.text = "Scanning… $n files" } }
                    h.post { lastClean = res; if (tab == 2) show(2) }
                }
            }.lin(t = dp(12)))
            col.addView(c)
            return
        }
        col.addView(label("${r.files} files checked", 13f, C.SUB).apply { setPadding(dp(22), 0, dp(22), dp(4)) })
        fun group(icon: String, title: String, why: String, files: List<File>, keepFirst: Boolean = false) {
            if (files.isEmpty()) return
            val total = files.sumOf { it.length() }
            val c = card()
            val row = hbox()
            row.addView(label(icon, 26f).lin(WRAP, WRAP, r = dp(12)))
            val mid = vbox()
            mid.addView(label(title, 16f, C.TEXT, true))
            mid.addView(label(why, 12f, C.SUB))
            row.addView(mid.lin(0, WRAP, 1f))
            row.addView(label(size(total), 15f, C.GOLD, true))
            c.addView(row)
            c.setOnClickListener {
                homeList = "$icon $title" to { files }
                // pre-select everything that is safe to remove
                selection.clear()
                selection.addAll(if (keepFirst) emptyList() else files)
                tab = 0
                show(0)
            }
            col.addView(c)
        }
        group("🐘", "Big files", "50 MB or more", r.big)
        if (r.dupes.isNotEmpty()) {
            val extra = r.dupes.flatMap { it.drop(1) }
            val total = extra.sumOf { it.length() }
            val c = card()
            val row = hbox()
            row.addView(label("👯", 26f).lin(WRAP, WRAP, r = dp(12)))
            val mid = vbox()
            mid.addView(label("Duplicates", 16f, C.TEXT, true))
            mid.addView(label("${r.dupes.size} files have copies · the newest of each is kept", 12f, C.SUB))
            row.addView(mid.lin(0, WRAP, 1f))
            row.addView(label(size(total), 15f, C.GOLD, true))
            c.addView(row)
            c.setOnClickListener {
                homeList = "👯 Duplicates (extra copies)" to { extra }
                selection.clear()
                selection.addAll(extra)
                tab = 0
                show(0)
            }
            col.addView(c)
        }
        group("⬇️", "Old downloads", "Not touched for 3 months", r.oldDownloads)
        group("📦", "APK files", "Installers you probably don't need", r.apks)
        for ((name, files) in r.whatsapp) group("💬", "WhatsApp $name", "${files.size} files", files, keepFirst = true)
        if (r.emptyFolders.isNotEmpty()) {
            val c = card()
            c.addView(label("📂  ${r.emptyFolders.size} empty folders", 16f, C.TEXT, true))
            c.addView(button("Remove empty folders", C.CARD2, C.TEXT) {
                bg {
                    val n = r.emptyFolders.count { (it.list()?.isEmpty() == true) && it.delete() }
                    h.post { toast("$n removed"); r.emptyFolders.clear(); show(2) }
                }
            }.lin(t = dp(8)))
            col.addView(c)
        }
        col.addView(button("Scan again", C.CARD2, C.TEXT) { lastClean = null; show(2) }.lin(l = dp(14), r = dp(14), t = dp(10)))
    }

    // ===================================================================== vault

    private fun vault() {
        val col = scroll()
        col.addView(header("Vault", "Hidden from galleries and other apps, behind a PIN"))
        if (!Vault.hasPin()) {
            val c = card()
            c.addView(label("Choose a PIN (4–8 digits)", 15f, C.TEXT, true))
            val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "PIN" }
            c.addView(e)
            c.addView(label("⚠️ Uninstalling Yogi Files deletes the vault. Restore your files before you uninstall. A forgotten PIN can't be recovered.",
                12f, C.SUB).lin(t = dp(6)))
            c.addView(button("Set PIN") {
                val pin = e.text.toString()
                if (pin.length !in 4..8) toast("Use 4 to 8 digits") else { Vault.setPin(pin); vaultOpen = true; show(3) }
            }.lin(t = dp(10)))
            col.addView(c)
            return
        }
        if (!vaultOpen) {
            val c = card()
            c.addView(label("🔒 Enter your PIN", 16f, C.TEXT, true))
            val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "PIN" }
            c.addView(e)
            e.doAfterTextChanged { if (Vault.check(it?.toString() ?: "")) { vaultOpen = true; show(3) } }
            col.addView(c)
            return
        }
        val files = Vault.list(this)
        col.addView(label("${files.size} files · add more from Files: select → 🔒 Vault", 13f, C.SUB).apply { setPadding(dp(22), 0, dp(22), dp(6)) })
        val c = card()
        if (files.isEmpty()) c.addView(label("The vault is empty.", 14f, C.SUB))
        for (f in files) {
            val r = fileRow(f, compact = true)
            r.setOnClickListener {
                // open a temporary copy, so the original never leaves the vault
                bg {
                    val tmp = File(cacheDir, "open").also { it.mkdirs() }.let { File(it, f.name) }
                    try { f.copyTo(tmp, overwrite = true) } catch (_: Exception) {}
                    h.post { Fs.open(this, tmp) }
                }
            }
            r.setOnLongClickListener {
                AlertDialog.Builder(this).setTitle(f.name)
                    .setItems(arrayOf("↩ Restore to " + Vault.origin(f).substringBeforeLast('/').removePrefix(Fs.root.absolutePath).ifEmpty { "Download" },
                        "🗑 Delete for good")) { _, w ->
                        if (w == 0) bg { val ok = Vault.restore(this, f) != null; h.post { toast(if (ok) "Restored" else "Couldn't restore"); show(3) } }
                        else AlertDialog.Builder(this).setTitle("Delete for good?").setPositiveButton("Delete") { _, _ -> f.deleteRecursively(); show(3) }
                            .setNegativeButton("Cancel", null).show()
                    }.show()
                true
            }
            c.addView(r)
        }
        col.addView(c)
        col.addView(label("Tap to open · hold to restore or delete", 12f, C.SUB).apply { gravity = Gravity.CENTER }.lin(t = dp(4)))
        col.addView(button("🔒 Lock vault", C.CARD2, C.TEXT) { vaultOpen = false; show(3) }.lin(l = dp(14), r = dp(14), t = dp(12)))
    }

    // ===================================================================== PC transfer

    private fun pc() {
        val col = scroll()
        col.addView(header("Send to PC", "Phone ↔ computer over Wi-Fi, no cable, no app on the PC"))
        val c = card()
        val ip = WifiShare.ip()
        if (ip == null) {
            c.addView(label("📶 Connect the phone to Wi-Fi (or turn on its hotspot and connect the PC to it).", 15f, C.TEXT))
            c.addView(button("Try again") { show(4) }.lin(t = dp(10)))
            col.addView(c)
            return
        }
        val ok = WifiShare.start()
        if (!ok) {
            c.addView(label("Couldn't start sharing. Close other apps that share files and try again.", 15f, C.TEXT))
            col.addView(c)
            return
        }
        c.addView(label("On your computer, open a browser and type:", 14f, C.SUB))
        c.addView(label(WifiShare.address(), 22f, C.BLUE, true).apply { setTextIsSelectable(true) }.lin(t = dp(8), b = dp(8)))
        c.addView(label("The computer must be on the same Wi-Fi. Sharing stops when you leave this screen.", 12f, C.SUB))
        col.addView(c)
        val logCard = card()
        logCard.addView(label("Activity", 13f, C.SUB, true))
        col.addView(logCard)
        WifiShare.log = { msg -> h.post { if (tab == 4) logCard.addView(label("• $msg", 13f, C.TEXT), 1) } }
        col.addView(button("Stop sharing", C.CARD2, C.TEXT) { WifiShare.stop(); show(0) }.lin(l = dp(14), r = dp(14), t = dp(10)))
    }
}
