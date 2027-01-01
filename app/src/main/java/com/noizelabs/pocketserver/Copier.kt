package com.noizelabs.pocketserver

import android.content.Context
import android.os.Environment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

fun copierDir() = File(Environment.getExternalStorageDirectory(), "pocketcopier")

object Copier {
    var active by mutableStateOf("")
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var current by mutableStateOf("")
    @Volatile private var stop = false
    fun pause() { stop = true }

    private val assetTypes = setOf("css", "js", "mjs", "json", "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico", "woff", "woff2", "ttf", "otf", "eot", "mp4", "webm", "mp3", "pdf", "xml", "txt", "map")
    private val tag = Regex("<([a-zA-Z]+)\\b[^>]*>")
    private val attribute = Regex("(\\s(?:href|src|poster|data-src)\\s*=\\s*)([\"'])(.*?)\\2", RegexOption.IGNORE_CASE)
    private val sets = Regex("(\\ssrcset\\s*=\\s*)([\"'])(.*?)\\2", RegexOption.IGNORE_CASE)
    private val cssUrl = Regex("(url\\(\\s*[\"']?|@import\\s+[\"'])([^\"')]+)")

    private fun site(u: URL) = u.host.removePrefix("www.")
    private fun localPath(u: URL, root: URL, page: Boolean, tagName: String): String {
        var p = u.path.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/") { it.replace(Regex("[^\\w.~-]"), "_").take(80) }
        val ext = p.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (p.isEmpty() || u.path.endsWith("/")) p = "$p/index.html".trimStart('/')
        else if (page && ext !in assetTypes) p = if (ext == "html" || ext == "htm") p else if (ext == "") "$p/index.html" else "$p.html"
        else if (ext == "") p += if (tagName == "script") ".js" else if (tagName == "link") ".css" else ""
        u.query?.let { q ->
            val dot = p.lastIndexOf('.').takeIf { it > p.lastIndexOf('/') } ?: p.length
            p = p.substring(0, dot) + "_" + Integer.toHexString(q.hashCode()) + p.substring(dot)
        }
        return if (site(u) == site(root)) p else "_external/${u.host}/$p"
    }

    fun start(address: String) {
        if (active != "") return
        val first = URL(if ("://" in address) address.trim() else "https://" + address.trim())
        val name = site(first).replace(Regex("[^\\w.-]"), "_")
        require(name.isNotBlank()) { "Enter a website address" }
        active = name; stop = false
        thread {
            try { crawl(first, File(copierDir(), name)) }
            catch (e: Exception) { Server.log("Copier: ${e.message}") }
            Server.main.post { active = "" }
        }
    }

    private fun crawl(first: URL, dir: File) {
        check(dir.isDirectory || dir.mkdirs()) { "Allow file access first" }
        val stateFile = File(dir, ".state.json")
        val state = if (stateFile.exists()) JSONObject(stateFile.readText()) else JSONObject().put("url", first.toString()).put("next", 0)
            .put("queue", JSONArray().put(JSONArray().put(first.toString()).put("index.html")))
        val queue = state.getJSONArray("queue")
        val root = URL(state.getString("url"))
        val known = HashMap<String, String>()
        for (i in 0 until queue.length()) queue.getJSONArray(i).let { known[it.getString(0)] = it.getString(1) }
        var index = state.getInt("next")
        fun save() {
            val temp = File(dir, ".state.tmp")
            temp.writeText(state.put("next", index).toString()); temp.renameTo(stateFile)
        }
        while (index < queue.length() && !stop) {
            val item = queue.getJSONArray(index)
            val address = item.getString(0); val local = item.getString(1)
            Server.main.post { done = index; total = queue.length(); current = address }
            try {
                val con = URL(address).openConnection() as java.net.HttpURLConnection
                con.connectTimeout = 15000; con.readTimeout = 30000
                con.setRequestProperty("User-Agent", "PocketCopier")
                check(con.responseCode < 300) { "HTTP ${con.responseCode}" }
                check(con.contentLengthLong < 50_000_000) { "File too large" }
                val type = con.contentType.orEmpty()
                val out = File(dir, local).apply { parentFile!!.mkdirs() }

                // Queue a link and return the relative path that replaces it
                fun link(raw: String, page: Boolean, tagName: String): String {
                    val text = String(raw.toByteArray(Charsets.ISO_8859_1)).trim().replace("&amp;", "&")
                    if (text.isEmpty() || text.startsWith("#") || text.startsWith("data:")) return raw
                    val target = runCatching { URL(con.url, text) }.getOrNull() ?: return raw
                    if (target.protocol !in listOf("http", "https") || (page && site(target) != site(root))) return if (page) target.toString() else raw
                    val key = target.toString().substringBefore('#').replace(" ", "%20")
                    val path = known[key] ?: localPath(target, root, page, tagName).also {
                        if (queue.length() < 3000) { known[key] = it; queue.put(JSONArray().put(key).put(it)) }
                    }
                    if (key !in known) return target.toString()
                    val relative = File("/r/$path").toRelativeString(File("/r/$local").parentFile!!)
                    return relative + (target.ref?.let { "#$it" } ?: "")
                }
                fun css(s: String) = cssUrl.replace(s) { it.groupValues[1] + link(it.groupValues[2], false, "") }

                if ("text/html" in type) {
                    val html = con.inputStream.readBytes().toString(Charsets.ISO_8859_1)
                    val changed = tag.replace(html) { m ->
                        val tagName = m.groupValues[1].lowercase()
                        if (tagName == "base") return@replace ""
                        val isPage = tagName == "a" || tagName == "iframe" || tagName == "area"
                        var t = attribute.replace(m.value) { a -> a.groupValues[1] + a.groupValues[2] + link(a.groupValues[3], isPage, tagName) + a.groupValues[2] }
                        t = sets.replace(t) { a ->
                            a.groupValues[1] + a.groupValues[2] + a.groupValues[3].split(",").joinToString(", ") { part ->
                                val bits = part.trim().split(" ", limit = 2)
                                link(bits[0], false, tagName) + (bits.getOrNull(1)?.let { " $it" } ?: "")
                            } + a.groupValues[2]
                        }
                        t
                    }
                    out.writeText(css(changed), Charsets.ISO_8859_1)
                } else if ("text/css" in type) out.writeText(css(con.inputStream.readBytes().toString(Charsets.ISO_8859_1)), Charsets.ISO_8859_1)
                else con.inputStream.use { i -> out.outputStream().use { i.copyTo(it) } }
            } catch (e: Exception) { Server.log("Copier: skipped $address (${e.message})") }
            index++
            if (index % 10 == 0) save()
            Thread.sleep(100)
        }
        save()
        Server.main.post { done = index; total = queue.length() }
        Server.log(if (index >= queue.length()) "Copier: finished ${dir.name}" else "Copier: paused ${dir.name}")
    }
}

@Composable
fun CopierScreen(c: Context) {
    var address by remember { mutableStateOf("") }
    fun go(url: String) = runCatching { Copier.start(url) }.onFailure { Server.log("Copier: ${it.message}") }
    Text("Website copier", color = Color.White)
    Text("Copies public pages and files into pocketcopier. Only copy sites you may use.", color = Muted)
    Field(address, "Website URL") { address = it }
    Button({ go(address) }, enabled = address.isNotBlank() && Copier.active == "") { Text("Copy website") }
    if (Copier.total > 0) {
        LinearProgressIndicator({ Copier.done.toFloat() / Copier.total }, Modifier.fillMaxWidth(), color = Green)
        Text("${Copier.done} of ${Copier.total} files found so far", color = Color.White)
        if (Copier.active != "") {
            Text(Copier.current.take(90), color = Muted)
            Button({ Copier.pause() }) { Text("Pause") }
        }
    }
    SectionLabel("Projects")
    copierDir().listFiles().orEmpty().filter { File(it, ".state.json").exists() }.forEach { dir ->
        val state = runCatching { JSONObject(File(dir, ".state.json").readText()) }.getOrNull() ?: return@forEach
        val finished = state.getInt("next") >= state.getJSONArray("queue").length()
        Row {
            Text(dir.name, Modifier.weight(1f), color = Color.White)
            if (!finished) TextButton({ go(state.getString("url")) }, enabled = Copier.active == "") { Text("Resume") }
            TextButton({ thread {
                runCatching { dir.copyRecursively(File(htdocs(), "copies/${dir.name}"), true) }
                    .onSuccess { Server.log("Open copies/${dir.name}/ on a web server") }.onFailure { Server.log("Copier: ${it.message}") }
            } }, enabled = Copier.active != dir.name) { Text("To htdocs") }
        }
    }
}
