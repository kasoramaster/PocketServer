package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlin.concurrent.thread

// kind: d (server), cli, dump
fun dbProcess(c: Context, kind: String, args: List<String>): ProcessBuilder {
    val bin = mapOf("d" to "libmariadbd.so", "cli" to "libmariadbcli.so", "dump" to "libmariadbdump.so")[kind]
    return ProcessBuilder(listOf("${c.applicationInfo.nativeLibraryDir}/$bin") + args)
        .apply { environment()["LD_LIBRARY_PATH"] = linkLibs(c).path }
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
