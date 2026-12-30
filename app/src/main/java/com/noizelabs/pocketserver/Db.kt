package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.system.Os
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import java.io.File
import kotlin.concurrent.thread

private val NAMES = mapOf("104" to "10.4", "106" to "10.6", "1011" to "10.11", "114" to "11.4")

fun dbId(c: Context) = c.getSharedPreferences("dbv", 0).getString("v", "")!!
    .takeIf { it in c.assets.list("").orEmpty().map { f -> f.removePrefix("my").removeSuffix(".zip") } && it in NAMES } ?: ""

// kind: d (server), cli, dump
fun dbProcess(c: Context, kind: String, args: List<String>): ProcessBuilder {
    val native = c.applicationInfo.nativeLibraryDir
    val id = dbId(c)
    if (id == "") {
        val bin = mapOf("d" to "libmariadbd.so", "cli" to "libmariadbcli.so", "dump" to "libmariadbdump.so")[kind]
        return ProcessBuilder(listOf("$native/$bin") + args).apply { environment()["LD_LIBRARY_PATH"] = linkLibs(c).path }
    }
    val libs = File(c.filesDir, "my$id").apply { mkdirs() }
    c.assets.open("my$id.txt").bufferedReader().forEachLine {
        val (soname, packed) = it.split(" ")
        File(libs, soname).delete(); Os.symlink("$native/$packed", "$libs/$soname")
    }
    return ProcessBuilder(listOf("$native/libmy${id}_ld.so", "--library-path", libs.path, "$native/libmy${id}_$kind.so") + args)
}

@Composable
fun DbPicker(c: Context) {
    var current by remember { mutableStateOf(dbId(c)) }
    val found = c.assets.list("").orEmpty().toList()
    Text("MariaDB version. Each has its own data", color = Muted)
    (listOf("") + NAMES.keys.filter { "my$it.zip" in found }).forEach { id ->
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            RadioButton(id == current, {
                current = id; c.getSharedPreferences("dbv", 0).edit().putString("v", id).apply()
            }, enabled = "mariadb" !in Server.running)
            Text(NAMES[id] ?: "Default (latest)", color = androidx.compose.ui.graphics.Color.White)
        }
    }
}

fun checkUpdate(c: Context, found: (String, String) -> Unit) = thread {
    try {
        val json = org.json.JSONObject(java.net.URL("https://api.github.com/repos/kasoramaster/PocketServer/releases/latest").readText())
        val tag = json.getString("tag_name")
        val code = 100 + tag.removePrefix("build-").toInt()
        @Suppress("DEPRECATION") val mine = c.packageManager.getPackageInfo(c.packageName, 0).versionCode
        val url = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
        if (code > mine) Server.main.post { found(tag, url) } else Server.log("PocketServer is up to date")
    } catch (e: Exception) { Server.log("Update check failed: ${e.message}") }
}

@Composable
fun UpdateDialog(c: Context) {
    var update by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) { checkUpdate(c) { tag, url -> update = tag to url } }
    update?.let { (tag, url) ->
        AlertDialog(onDismissRequest = { update = null }, title = { Text("New version: $tag") },
            text = { Text("Download it, then open the APK to install.") },
            confirmButton = { TextButton({ update = null; c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Download") } },
            dismissButton = { TextButton({ update = null }) { Text("Later") } })
    }
}
