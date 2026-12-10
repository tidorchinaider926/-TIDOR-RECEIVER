package com.tidor.pataj

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.*
import android.widget.*
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import java.io.*
import java.net.*
import java.security.SecureRandom
import kotlin.concurrent.thread

val root: File get() = Environment.getExternalStorageDirectory()
fun inbox() = File(root, "TIDOR RECEIVER").apply { mkdirs() }
fun free(name: String): File {
    var f = File(inbox(), name); var n = 1
    while (f.exists()) f = File(inbox(), "${n++}_$name")
    return f
}
fun Context.log(t: String) = openFileOutput("history.txt", Context.MODE_APPEND).use {
    it.write("${java.util.Date()} - $t\n".toByteArray())
}

fun MainActivity.menu() {
    val labels = arrayOf("Hotspot otomatik", "Koneksyon PC", "Kopi telefòn", "Estati WhatsApp", "Istorik")
    AlertDialog.Builder(this).setItems(labels) { _, i ->
        when (i) { 0 -> hotspot(); 1 -> pc(); 2 -> cloneAll(); 3 -> statuses(); else -> history() }
    }.show()
}

private fun MainActivity.history() {
    val f = File(filesDir, "history.txt")
    AlertDialog.Builder(this).setTitle("Istorik")
        .setMessage(if (f.exists()) f.readLines().takeLast(50).reversed().joinToString("\n") else "Anyen ankò")
        .setPositiveButton("OK", null).show()
}

private fun MainActivity.statuses() {
    found = listOf("Android/media/com.whatsapp/WhatsApp/Media/.Statuses", "WhatsApp/Media/.Statuses")
        .flatMap { File(root, it).listFiles()?.toList() ?: emptyList() }
        .filter { it.isFile && it.name != ".nomedia" }
    show()
    say("Peze lontan sou yon estati pou wè l oswa sove l")
}

private fun MainActivity.cloneAll() {
    say("Ap prepare kopi a…")
    thread {
        val all = listOf("DCIM", "Pictures", "Movies", "Music", "Download", "Documents")
            .flatMap { File(root, it).walkTopDown().filter { f -> f.isFile }.toList() }
        runOnUiThread { chosen.addAll(all); show(); say("${chosen.size} fichye chwazi. Peze Voye sou ansyen telefòn nan") }
    }
}

fun MainActivity.preview(f: File) {
    AlertDialog.Builder(this).setTitle(f.name).setItems(arrayOf("Louvri", "Sove")) { _, i ->
        if (i == 1) thread {
            runCatching { f.copyTo(free(f.name)) }
                .onSuccess { say("✅ Sove") }.onFailure { say("❌ ${it.message}") }
        } else if (f.extension.lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp")) {
            val image = ImageView(this).apply {
                setImageBitmap(BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 }))
                adjustViewBounds = true
            }
            AlertDialog.Builder(this).setView(image).show()
        } else startActivity(Intent(this, PlayerActivity::class.java).putExtra("path", f.path))
    }.show()
}

class PlayerActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val video = VideoView(this)
        setContentView(video)
        video.setMediaController(MediaController(this).apply { setAnchorView(video) })
        video.setVideoPath(intent.getStringExtra("path"))
        video.setOnPreparedListener { video.start() }
    }
}

var hotspotHold: WifiManager.LocalOnlyHotspotReservation? = null

@Suppress("DEPRECATION", "MissingPermission")
private fun MainActivity.hotspot() {
    if (Build.VERSION.SDK_INT < 26) return say("Louvri hotspot la alamen")
    val need = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES,
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (need.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
        requestPermissions(need, 2)
        return say("Bay pèmisyon an, epi eseye ankò")
    }
    hotspotHold?.close()
    try {
        (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                    hotspotHold = r
                    val c = r.wifiConfiguration
                    val name = if (Build.VERSION.SDK_INT >= 30) r.softApConfiguration.ssid else c?.SSID
                    val pass = if (Build.VERSION.SDK_INT >= 30) r.softApConfiguration.passphrase else c?.preSharedKey
                    val image = ImageView(this@hotspot).apply {
                        setImageBitmap(BarcodeEncoder().encodeBitmap("WIFI:T:WPA;S:$name;P:$pass;;", BarcodeFormat.QR_CODE, 600, 600))
                        adjustViewBounds = true
                    }
                    AlertDialog.Builder(this@hotspot).setTitle("$name / $pass").setView(image)
                        .setPositiveButton("OK", null).show()
                }
                override fun onFailed(reason: Int) = say("Hotspot pa louvri. Fè l alamen")
            }, Handler(Looper.getMainLooper()))
    } catch (e: Exception) { say("Aktive Lokalizasyon, fèmen lòt hotspot. ${e.message}") }
}

var web: ServerSocket? = null

private fun MainActivity.pc() {
    web?.close()
    val files = chosen.toList()
    val pin = (100000 + SecureRandom().nextInt(900000)).toString()
    val ss = try { ServerSocket(8080) } catch (e: IOException) { return say("❌ ${e.message}") }
    web = ss
    var wrong = 0
    AlertDialog.Builder(this).setTitle("Sou navigatè PC a")
        .setMessage(addresses().split(",").joinToString("\n") { "http://$it:8080/$pin" })
        .setPositiveButton("OK", null).show()
    thread {
        while (!ss.isClosed) {
            val s = try { ss.accept() } catch (e: IOException) { break }
            thread {
                runCatching { s.use {
                    s.soTimeout = 30000
                    val input = BufferedInputStream(s.getInputStream())
                    fun line() = buildString {
                        while (length < 8000) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
                    }
                    val first = line().split(" ")
                    var size = 0L
                    while (true) {
                        val h = line(); if (h.isEmpty()) break
                        if (h.startsWith("Content-Length:", true)) size = h.substringAfter(":").trim().toLong()
                    }
                    val path = first[1].split("/")
                    val out = s.getOutputStream()
                    fun head(type: String, n: Long, extra: String = "") = out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: $n\r\n${extra}Connection: close\r\n\r\n".toByteArray())
                    if (path[1] != pin) { wrong++; if (wrong > 10) ss.close(); Unit }
                    else if (first[0] == "PUT") {
                        val target = free(File(URLDecoder.decode(path[3], "UTF-8")).name)
                        val part = File(target.path + ".part")
                        try {
                            part.outputStream().use { copy(input, it, size, "PC: ${target.name}") }
                            part.renameTo(target)
                            log("Resevwa sou PC: ${target.name}")
                        } finally { part.delete() }
                        head("text/plain", 0)
                    } else if (path.size > 3) {
                        val f = files[path[3].toInt()]
                        val name = Uri.encode(names[f] ?: f.name)
                        head("application/octet-stream", f.length(), "Content-Disposition: attachment; filename*=UTF-8''$name\r\n")
                        f.inputStream().use { it.copyTo(out) }
                    } else {
                        val links = files.mapIndexed { i, f ->
                            "<p><a href='/$pin/f/$i'>${android.text.TextUtils.htmlEncode(names[f] ?: f.name)}</a></p>"
                        }.joinToString("")
                        val page = ("<meta charset='utf-8'><h2>TIDOR RECEIVER</h2>$links<input type='file' multiple onchange=\"" +
                            "(async()=>{for(const f of this.files)await fetch('/$pin/up/'+encodeURIComponent(f.name),{method:'PUT',body:f});alert('OK')})()\">").toByteArray()
                        head("text/html; charset=utf-8", page.size.toLong())
                        out.write(page)
                    }
                } }
            }
        }
    }
}
