package com.noizelabs.pocketserver

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.webkit.*
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class EditorActivity : Activity() {
    private lateinit var web: WebView

    // Only files inside pockethtdocs can be listed, read or written
    private fun safe(path: String): File {
        val root = htdocs().canonicalFile
        val f = File(root, path).canonicalFile
        require(f == root || f.path.startsWith(root.path + "/")) { "Outside pockethtdocs" }
        return f
    }

    inner class Files {
        private fun reply(action: () -> Any) = try { JSONObject().put("ok", action()) }
            catch (e: Exception) { JSONObject().put("error", e.message ?: "Failed") }.toString()

        @JavascriptInterface fun list(path: String): String = reply {
            JSONArray(safe(path).listFiles().orEmpty().sortedWith(compareBy({ it.isFile }, { it.name.lowercase() }))
                .map { JSONObject().put("name", it.name).put("dir", it.isDirectory) })
        }.toString()

        @JavascriptInterface fun read(path: String): String = reply {
            val f = safe(path)
            require(f.length() < 500_000) { "File is too large" }
            val text = f.readText()
            require('\u0000' !in text) { "Not a text file" }
            text
        }.toString()

        @JavascriptInterface fun write(path: String, text: String): String = reply { safe(path).writeText(text); true }.toString()

        @JavascriptInterface fun create(path: String): String = reply {
            val f = safe(path)
            require(!f.exists()) { "Already exists" }
            if (path.endsWith("/")) f.mkdirs() else { f.parentFile!!.mkdirs(); f.createNewFile() }
        }.toString()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        web.addJavascriptInterface(Files(), "Files")
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF03140B.toInt())
        root.addView(web)
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom); insets
        } else root.fitsSystemWindows = true
        setContentView(root)
        web.loadUrl("file:///android_asset/editor/index.html")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("dirty()") { unsaved ->
            if (unsaved != "true") finish()
            else AlertDialog.Builder(this).setMessage("Discard unsaved changes?")
                .setPositiveButton("Discard") { _, _ -> finish() }.setNegativeButton("Keep editing", null).show()
        }
    }
}
