package com.noizelabs.pocketserver

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import java.io.DataOutputStream
import java.io.File
import kotlin.concurrent.thread

private fun installAlpine(c: Context): File = synchronized(Terminals) {
    val root = File(c.filesDir, "alpine")
    if (!File(root, ".ready").exists()) {
        root.mkdirs()
        val tar = File(c.cacheDir, "rootfs.tar.gz")
        c.assets.open("rootfs.bin").use { i -> tar.outputStream().use { i.copyTo(it) } }
        val x = ProcessBuilder("/system/bin/tar", "-xzf", tar.path, "-C", root.path).redirectErrorStream(true).start()
        val log = x.inputStream.bufferedReader().readText()
        check(x.waitFor() == 0 || File(root, "bin/busybox").exists()) { "Could not unpack Linux: $log" }
        tar.delete()
        File(root, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(root, "usr/bin/sudo").apply { writeText("#!/bin/sh\nexec \"$@\"\n"); setExecutable(true, false) }
        File(root, ".ready").writeText("1")
    }
    root
}

private object Terminals

class TerminalActivity : Activity() {
    private lateinit var web: WebView
    private val sessions = java.util.concurrent.ConcurrentHashMap<Int, java.lang.Process>()
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun emit(id: Int, data: ByteArray, n: Int) {
        val b64 = Base64.encodeToString(data, 0, n, Base64.NO_WRAP)
        runOnUiThread { web.evaluateJavascript("out($id,'$b64')", null) }
    }

    private fun send(id: Int, kind: Int, body: ByteArray) = writer.execute {
        runCatching {
            val out = DataOutputStream(sessions[id]!!.outputStream)
            out.writeByte(kind); out.writeInt(body.size); out.write(body); out.flush()
        }
    }

    inner class Bridge {
        @JavascriptInterface fun start(id: Int, cols: Int, rows: Int) { thread {
            try {
                val root = installAlpine(applicationContext)
                htdocs().mkdirs()
                val native = applicationInfo.nativeLibraryDir
                val script = File(filesDir.also { File(it, "pty.py").delete() }, "ptybridge.py")
                assets.open("ptybridge.py").use { i -> script.outputStream().use { i.copyTo(it) } }
                val builder = ProcessBuilder("$native/libpythonbin.so", script.path, "$cols", "$rows",
                    "$native/libproot.so", "-0", "--link2symlink", "--kill-on-exit", "-r", root.path,
                    "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${htdocs()}:/htdocs", "-w", "/root",
                    "/usr/bin/env", "-i", "HOME=/root", "TERM=xterm-256color", "LANG=C.UTF-8", "PROMPT_COMMAND=history -a",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "/bin/sh", "-c",
                    "command -v bash >/dev/null || apk add bash; command -v bash >/dev/null && exec bash -l; exec sh -l")
                    .redirectErrorStream(true)
                builder.environment().putAll(mapOf("LD_LIBRARY_PATH" to linkLibs(applicationContext).path,
                    "PYTHONHOME" to pythonHome(applicationContext).path,
                    "PROOT_LOADER" to "$native/libprootloader.so", "PROOT_TMP_DIR" to cacheDir.path))
                val p = builder.start()
                sessions[id] = p
                val buffer = ByteArray(4096)
                while (true) {
                    val n = p.inputStream.read(buffer)
                    if (n < 0) break
                    emit(id, buffer, n)
                }
                val end = "\r\n[session ended]\r\n".toByteArray()
                emit(id, end, end.size)
            } catch (e: Exception) {
                val msg = "Error: ${e.message}\r\n".toByteArray()
                emit(id, msg, msg.size)
            }
        } }
        @JavascriptInterface fun write(id: Int, text: String) { send(id, 0, text.toByteArray()) }
        @JavascriptInterface fun resize(id: Int, cols: Int, rows: Int) {
            send(id, 1, byteArrayOf((cols shr 8).toByte(), cols.toByte(), (rows shr 8).toByte(), rows.toByte()))
        }
        @JavascriptInterface fun kill(id: Int) { sessions.remove(id)?.destroy() }
        @JavascriptInterface fun exit() = runOnUiThread { finish() }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Ask the keyboard for plain keystrokes, so it doesn't hold back the word being typed
        web = object : WebView(this) {
            override fun onCreateInputConnection(attrs: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection? {
                val connection = super.onCreateInputConnection(attrs)
                attrs.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                return connection
            }
        }
        web.settings.javaScriptEnabled = true
        web.addJavascriptInterface(Bridge(), "Term")
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        root.addView(web)
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom); insets
        } else root.fitsSystemWindows = true
        setContentView(root)
        web.loadUrl("file:///android_asset/term/index.html")
        web.requestFocus()
    }

    override fun onDestroy() {
        sessions.values.forEach { it.destroy() }
        writer.shutdown()
        super.onDestroy()
    }
}
