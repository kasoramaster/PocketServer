package com.noizelabs.pocketserver

import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import java.io.File
import kotlin.concurrent.thread

data class Release(val version: String, val code: Int, val notes: String, val url: String)

var progress by mutableStateOf("")

fun appVersion(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
@Suppress("DEPRECATION")
private fun appCode(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionCode

fun releases(done: (List<Release>) -> Unit) = thread {
    try {
        val a = JSONArray(java.net.URL("https://api.github.com/repos/kasoramaster/PocketServer/releases?per_page=15").readText())
        val list = (0 until a.length()).mapNotNull { i ->
            val r = a.getJSONObject(i)
            val n = r.getString("tag_name").removePrefix("build-").toIntOrNull() ?: return@mapNotNull null
            val files = r.getJSONArray("assets")
            if (files.length() == 0) null else Release(r.optString("name"), 100 + n, r.optString("body"), files.getJSONObject(0).getString("browser_download_url"))
        }.sortedByDescending { it.code }
        Server.main.post { done(list) }
    } catch (e: Exception) { Server.log("Update check failed: ${e.message}") }
}

fun install(c: Context, r: Release) {
    if (!c.packageManager.canRequestPackageInstalls()) {
        progress = "Allow installs, then tap Update again"
        c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return
    }
    progress = "Downloading…"
    thread {
        try {
            val apk = File(c.cacheDir, "update.apk")
            val con = java.net.URL(r.url).openConnection()
            val total = con.contentLengthLong
            var done = 0L
            con.getInputStream().use { input -> apk.outputStream().use { out ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n); done += n
                    if (total > 0) { val text = "Downloading ${done * 100 / total}%"; if (text != progress) progress = text }
                }
            } }
            check(total <= 0 || done == total) { "Download incomplete" }
            val installer = c.packageManager.packageInstaller
            val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            installer.openSession(id).use { session ->
                session.openWrite("apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                val intent = Intent(c, InstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(c, id, intent, flags).intentSender)
            }
            progress = "Confirm the installation"
        } catch (e: Exception) { progress = "Update failed: ${e.message}" }
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(c: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION)
            intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        else if (status != PackageInstaller.STATUS_SUCCESS)
            progress = "Install failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
    }
}

@Composable
fun UpdateDialog(c: Context) {
    var update by remember { mutableStateOf<Release?>(null) }
    LaunchedEffect(Unit) { releases { list -> update = list.firstOrNull { it.code > appCode(c) } } }
    update?.let { r ->
        AlertDialog(onDismissRequest = { update = null }, title = { Text("Version ${r.version} is available") },
            text = { Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) { Text(r.notes); Text(progress, color = Green) } },
            confirmButton = { TextButton({ install(c, r) }) { Text("Update") } },
            dismissButton = { TextButton({ update = null }) { Text("Later") } })
    }
}

@Composable
fun UpdatesScreen(c: Context, back: () -> Unit) {
    var list by remember { mutableStateOf<List<Release>?>(null) }
    LaunchedEffect(Unit) { releases { list = it } }
    TextButton(back) { Text("Back") }
    Text("Installed version ${appVersion(c)}", color = Color.White)
    val newest = list?.firstOrNull()
    Text(when { list == null -> "Checking… see logs if this stays"; newest != null && newest.code > appCode(c) -> "Update available: ${newest.version}"; else -> "You're up to date" }, color = Green)
    if (newest != null && newest.code > appCode(c)) Button({ install(c, newest) }) { Text("Update to ${newest.version}") }
    Text(progress, color = Green)
    Text("Release notes", color = Color.White)
    list?.forEach { r ->
        Text("Version ${r.version}", color = Green)
        Text(r.notes.ifBlank { "No notes" }, color = Color.White)
    }
}
