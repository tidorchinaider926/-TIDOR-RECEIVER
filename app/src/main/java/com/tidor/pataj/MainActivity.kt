package com.tidor.pataj

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.WindowManager
import android.widget.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.integration.android.IntentIntegrator
import com.journeyapps.barcodescanner.BarcodeEncoder
import java.io.*
import java.net.*
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

const val PORT = 50505

class MainActivity : Activity() {
    private val home: File = Environment.getExternalStorageDirectory()
    private var dir = home
    private var items = listOf<File>()
    val chosen = linkedSetOf<File>()
    private var server: ServerSocket? = null
    private var sending = false
    var found: List<File>? = null
    val names = hashMapOf<File, String>()
    private lateinit var status: TextView
    private lateinit var list: ListView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        status = TextView(this).apply { setPadding(32, 24, 32, 24) }
        list = ListView(this)
        root.addView(status)
        val bar = LinearLayout(this)
        fun tab(t: String, vararg ext: String) = bar.addView(button(t) { search(ext.toSet()) })
        tab("Foto", "jpg", "jpeg", "png", "gif", "webp", "heic")
        tab("Videyo", "mp4", "mkv", "avi", "3gp", "mov", "webm")
        tab("Mizik", "mp3", "m4a", "wav", "ogg", "flac", "aac", "opus")
        tab("Dokiman", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "zip")
        bar.addView(button("App") { apps() })
        root.addView(HorizontalScrollView(this).apply { addView(bar) })
        root.addView(button("⬅ Retounen") { up() })
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(button("📤 Voye") { offer() })
        root.addView(button("📥 Resevwa") { IntentIntegrator(this).setBeepEnabled(false).setOrientationLocked(false).initiateScan() })
        root.addView(button("⭐ Plis") { menu() })
        setContentView(root)
        list.setOnItemClickListener { _, _, i, _ ->
            val f = items[i]
            if (f.isDirectory) { dir = f; show() }
            else { if (!chosen.remove(f)) chosen.add(f); mark() }
        }
        list.setOnItemLongClickListener { _, _, i, _ ->
            if (items[i].isFile) preview(items[i])
            true
        }
        askAccess()
    }

    override fun onResume() { super.onResume(); show() }
    override fun onDestroy() { server?.close(); web?.close(); hotspotHold?.close(); super.onDestroy() }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (dir != home || found != null) up() else super.onBackPressed() }

    private fun button(t: String, action: () -> Unit) = Button(this).apply { text = t; setOnClickListener { action() } }
    private fun up() {
        if (found != null) found = null else if (dir != home) dir = dir.parentFile ?: home
        show()
    }

    private fun search(ext: Set<String>) {
        say("Ap chèche…")
        thread {
            val r = home.walkTopDown().onEnter { it.name != "Android" }
                .filter { it.isFile && it.extension.lowercase() in ext }
                .sortedByDescending { it.lastModified() }.toList()
            runOnUiThread { found = r; show() }
        }
    }

    private fun apps() {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        found = packageManager.queryIntentActivities(main, 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.splitSourceDirs == null }
            .map { a -> File(a.sourceDir).also { names[it] = "${a.loadLabel(packageManager)}.apk".replace('/', '_') } }
            .distinct().sortedBy { names[it]?.lowercase() }
        show()
    }
    fun say(t: String) = runOnUiThread { status.text = t }

    private fun askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) startActivity(Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) show()
    }

    fun show() {
        items = found ?: dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList()
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice,
            items.map { if (it.isDirectory) "📁 ${it.name}" else "📄 ${names[it] ?: it.name}" })
        mark()
    }

    private fun mark() {
        items.forEachIndexed { i, f -> list.setItemChecked(i, f in chosen) }
        if (!sending) status.text = "${chosen.size} fichye chwazi\n${dir.path}"
    }

    private fun offer() {
        if (chosen.isEmpty()) return say("Chwazi omwen yon fichye")
        if (sending) return
        val ss = try { ServerSocket(PORT + 1) } catch (e: IOException) { return say("❌ ${e.message}") }
        val peers = linkedSetOf<String>()
        val image = ImageView(this).apply {
            setImageBitmap(BarcodeEncoder().encodeBitmap(addresses(), BarcodeFormat.QR_CODE, 600, 600))
            adjustViewBounds = true
        }
        val dialog = AlertDialog.Builder(this).setTitle("Fè yo eskane QR sa a").setView(image)
            .setPositiveButton("Voye") { _, _ -> if (peers.isNotEmpty()) send(peers.joinToString(" "), chosen.toList()) else say("Pèsonn poko konekte") }
            .setNeutralButton("Antre adrès") { _, _ -> askIp() }
            .setOnDismissListener { ss.close() }.show()
        thread {
            while (!ss.isClosed) runCatching {
                ss.accept().use { s ->
                    val ip = s.inetAddress.hostAddress ?: return@use
                    runOnUiThread { peers.add(ip); dialog.setTitle("${peers.size} moun konekte. Peze Voye") }
                }
            }
        }
    }

    private fun askIp() {
        val input = EditText(this).apply { hint = "192.168.43.1 (gwoup: separe ak espas)" }
        AlertDialog.Builder(this).setTitle("Adrès lòt telefòn nan").setView(input)
            .setPositiveButton("Voye") { _, _ -> send(input.text.toString().trim(), chosen.toList()) }
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val scan = IntentIntegrator.parseActivityResult(req, res, data)
            ?: return super.onActivityResult(req, res, data)
        receive()
        val ip = scan.contents ?: return
        thread {
            Thread.sleep(500)
            val ok = ip.split(",").any {
                runCatching { Socket().use { s -> s.connect(InetSocketAddress(it, PORT + 1), 5000) } }.isSuccess
            }
            say(if (ok) "✅ Konekte. Ap tann fichye yo…" else "❌ Pa ka konekte. Verifye Wi-Fi a")
        }
    }

    private fun send(ip: String, files: List<File>) {
        sending = true
        thread {
            for (target in ip.trim().split(Regex("\\s+"))) try {
                val socket = target.split(",").firstNotNullOfOrNull {
                    runCatching { Socket().apply { connect(InetSocketAddress(it, PORT), 5000) } }.getOrNull()
                } ?: throw IOException("Pa ka konekte")
                socket.use { s ->
                    val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                    val reply = DataInputStream(s.getInputStream())
                    out.writeInt(files.size)
                    out.writeLong(files.sumOf { it.length() })
                    out.flush()
                    say("Ap tann lòt telefòn nan aksepte…")
                    if (!reply.readBoolean()) throw IOException("Li refize")
                    files.forEachIndexed { i, f ->
                        out.writeUTF(names[f] ?: f.name)
                        out.writeLong(f.length())
                        f.inputStream().use { copy(it, out, f.length(), "Ap voye ${i + 1}/${files.size}: ${f.name}") }
                    }
                    out.flush()
                    if (!reply.readBoolean()) throw IOException("Transfè pa fini")
                }
                log("Voye ${files.size} fichye bay $target"); say("✅ Tout fichye yo ale")
            } catch (e: Exception) { say("❌ Erè: ${e.message}") }
            sending = false
        }
    }

    fun receive() {
        val ips = addresses()
        say("Ap tann… Adrès ou: $ips")
        if (server != null) return
        thread {
            try {
                val ss = ServerSocket(PORT)
                server = ss
                while (true) ss.accept().use { s ->
                    try { take(s) } catch (e: Exception) { say("❌ Erè: ${e.message}") }
                }
            } catch (e: Exception) { if (!isDestroyed) say("❌ ${e.message}") }
        }
    }

    private fun take(s: Socket) {
        s.soTimeout = 30000
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        val reply = DataOutputStream(s.getOutputStream())
        val count = input.readInt()
        val total = input.readLong()
        val answer = ArrayBlockingQueue<Boolean>(1)
        runOnUiThread {
            AlertDialog.Builder(this).setCancelable(false)
                .setMessage("Resevwa $count fichye (${total / 1_000_000} MB)?")
                .setPositiveButton("Wi") { _, _ -> answer.put(true) }
                .setNegativeButton("Non") { _, _ -> answer.put(false) }.show()
        }
        val ok = answer.take()
        reply.writeBoolean(ok)
        if (!ok) return
        val folder = File(home, "TIDOR RECEIVER").apply { mkdirs() }
        repeat(count) { i ->
            val name = File(input.readUTF()).name
            val size = input.readLong()
            var target = File(folder, name)
            var n = 1
            while (target.exists()) target = File(folder, "${n++}_$name")
            val part = File(folder, "${target.name}.part")
            try {
                part.outputStream().use { copy(input, it, size, "Ap resevwa ${i + 1}/$count: $name") }
                if (!part.renameTo(target)) throw IOException("Pa ka sove $name")
            } finally { part.delete() }
        }
        reply.writeBoolean(true)
        log("Resevwa $count fichye"); say("✅ Fichye yo nan dosye TIDOR RECEIVER")
    }

    fun copy(from: InputStream, to: OutputStream, size: Long, label: String) {
        val buf = ByteArray(65536)
        var left = size
        var last = -1L
        while (left > 0) {
            val n = from.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) throw EOFException("Koneksyon koupe")
            to.write(buf, 0, n)
            left -= n
            val pct = (size - left) * 100 / size
            if (pct != last) { last = pct; say("$label ($pct%)") }
        }
    }
}

fun addresses() = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
    .filter { it is Inet4Address && it.isSiteLocalAddress }.joinToString(",") { it.hostAddress ?: "" }
