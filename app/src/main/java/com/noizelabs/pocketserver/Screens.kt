package com.noizelabs.pocketserver

import android.content.Context
import android.os.Environment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.concurrent.thread

var detail by mutableStateOf("")
private var busy by mutableStateOf(false)

fun backupDir() = File(Environment.getExternalStorageDirectory(), "PocketServer")

private fun db(c: Context, lib: String, vararg args: String) = ProcessBuilder(
    "${c.applicationInfo.nativeLibraryDir}/$lib", "--no-defaults", "--socket=${c.filesDir}/mysql.sock", "-uroot", *args
).apply { environment()["LD_LIBRARY_PATH"] = linkLibs(c).path }

private fun job(action: () -> Unit) {
    busy = true
    thread {
        try { action() } catch (e: Exception) { Server.log("mariadb: ${e.message}") }
        Server.main.post { busy = false }
    }
}

private fun backup(c: Context) = job {
    check(backupDir().isDirectory || backupDir().mkdirs()) { "Can't create the PocketServer folder" }
    val errors = File(c.cacheDir, "db-error.log")
    val list = db(c, "libmariadbcli.so", "-N", "-B", "-e", "SHOW DATABASES").redirectError(errors).start()
    val names = list.inputStream.bufferedReader().readLines()
        .filter { it !in listOf("mysql", "information_schema", "performance_schema", "sys") }
    check(list.waitFor() == 0) { errors.readText() }
    if (names.isEmpty()) Server.log("mariadb: no user databases to back up")
    val time = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
    names.forEach { name ->
        val part = File(backupDir(), "${name}_$time.part")
        val code = db(c, "libmariadbdump.so", "--add-drop-database", "--routines", "--databases", name)
            .redirectOutput(part).redirectError(errors).start().waitFor()
        if (code == 0) { part.renameTo(File(backupDir(), "${name}_$time.sql")); Server.log("mariadb: backed up $name") }
        else { part.delete(); Server.log("mariadb: $name failed: ${errors.readText()}") }
    }
}

private fun restore(c: Context, file: File) = job {
    val p = db(c, "libmariadbcli.so").redirectInput(file).redirectErrorStream(true).start()
    p.inputStream.bufferedReader().forEachLine { Server.log("mariadb: $it") }
    Server.log("mariadb: restore of ${file.name} " + if (p.waitFor() == 0) "finished" else "failed")
}

@Composable
fun MainActivity.ServerScreen(name: String) {
    val on = name in Server.running
    TextButton({ detail = "" }) { Text("All servers") }
    Title(label[name]!!, if (on) "Running on port ${port(name)}" else "Stopped")
    Service(name, true)
    if (name != "mariadb" && name != "redis") {
        val path = "http://localhost:${port(name)}/"
        Item("Open in browser", path) {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(path)))
        }
    }
    if (name in WEB) PhpPicker(applicationContext)
    if (name == "mariadb") {
        var chosen by remember { mutableStateOf<File?>(null) }
        Button({ backup(applicationContext) }, enabled = on && !busy) { Text(if (busy) "Working…" else "Back up databases") }
        Text("Backups in PocketServer. Tap one to restore.", color = Muted, fontSize = 12.sp)
        val files = remember(busy) { backupDir().listFiles { f -> f.name.endsWith(".sql") }.orEmpty().sortedByDescending { it.lastModified() } }
        if (files.isEmpty()) Text("No backups yet.", color = Muted)
        files.forEach { f ->
            Item(f.name, "${f.length() / 1024} KB") {
                if (on && !busy) chosen = f else Server.log("Start MariaDB first, or wait for the current job")
            }
        }
        chosen?.let { f ->
            AlertDialog(onDismissRequest = { chosen = null },
                title = { Text("Restore ${f.name}?") },
                text = { Text("This replaces the current database of the same name.") },
                confirmButton = { TextButton({ chosen = null; restore(applicationContext, f) }) { Text("Restore") } },
                dismissButton = { TextButton({ chosen = null }) { Text("Cancel") } })
        }
    }
    val config = java.io.File(filesDir, "run/$name/server.conf")
    if (config.exists()) {
        Text("Current configuration", color = Color.White)
        Text(config.readText(), color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
    }
    Text("Logs, newest first", color = Color.White)
    Server.logs.filter { it.startsWith("$name:") }.takeLast(50).asReversed()
        .forEach { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
}
