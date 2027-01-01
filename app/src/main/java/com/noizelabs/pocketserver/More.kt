package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.*
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

private val lock = Any()

fun unzip(input: java.io.InputStream, target: File) = java.util.zip.ZipInputStream(input).use { zip ->
    generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach {
        val out = File(target, it.name)
        require(out.canonicalPath.startsWith(target.canonicalPath + "/")) { "Unsafe zip" }
        out.parentFile!!.mkdirs(); out.outputStream().use { o -> zip.copyTo(o) }
    }
}

fun pythonHome(c: Context): File = synchronized(lock) {
    val home = File(c.filesDir, "python")
    if (!File(home, "ready2").exists()) {
        unzip(c.assets.open("python.zip"), File(home, "lib").apply { mkdirs() })
        File(home, "ready2").writeText("1")
    }
    home
}

fun wordpress() = thread {
    try {
        require(!File(htdocs(), "wordpress").exists()) { "Folder wordpress already exists" }
        Server.log("Downloading WordPress")
        unzip(java.net.URL("https://wordpress.org/latest.zip").openStream(), htdocs())
        Server.log("WordPress is in pockethtdocs/wordpress")
    } catch (e: Exception) { Server.log("Add-on failed: ${e.message}") }
}

private var bubble: View? = null

fun showBubble(c: Context) {
    if (bubble != null || !Settings.canDrawOverlays(c) || !c.getSharedPreferences("perf", 0).getBoolean("bubble", false)) return
    val size = (38 * c.resources.displayMetrics.density).toInt()
    val colors = THEMES.firstOrNull { it.name == c.getSharedPreferences("ui", 0).getString("theme", "") } ?: THEMES[0]
    val view = TextView(c).apply {
        text = ">_"; textSize = 13f; gravity = Gravity.CENTER; setTextColor(colors.ink.toArgb())
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(colors.accent.toArgb(), colors.deep.toArgb()))
            .apply { shape = GradientDrawable.OVAL }
    }
    val params = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; y = size * 3 }
    val manager = c.getSystemService(WindowManager::class.java)
    var x0 = 0f; var y0 = 0f; var px = 0; var py = 0; var moved = false
    view.setOnTouchListener { _, e ->
        if (e.action == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY; px = params.x; py = params.y; moved = false }
        if (e.action == MotionEvent.ACTION_MOVE && (moved || abs(e.rawX - x0) + abs(e.rawY - y0) > 20)) {
            moved = true; params.x = px + (e.rawX - x0).toInt(); params.y = py + (e.rawY - y0).toInt()
            manager.updateViewLayout(view, params)
        }
        if (e.action == MotionEvent.ACTION_UP && !moved && e.eventTime - e.downTime > 500) {
            val text = ScreenReader.instance?.read()
            if (!text.isNullOrBlank()) aiDraft = "About this screen:\n$text"
            detail = "ai"
        }
        if (e.action == MotionEvent.ACTION_UP && !moved)
            c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }
    runCatching { manager.addView(view, params); bubble = view }
}

fun hideBubble(c: Context) {
    bubble?.let { runCatching { c.getSystemService(WindowManager::class.java).removeView(it) } }
    bubble = null
}
