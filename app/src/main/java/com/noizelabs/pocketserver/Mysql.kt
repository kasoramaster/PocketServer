package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import android.system.Os
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

private val NAMES = mapOf("" to "Default", "104" to "10.4", "106" to "10.6", "1011" to "10.11", "114" to "11.4")
private fun prefs(c: Context) = c.getSharedPreferences("dbv", 0)
private fun installed(c: Context): List<String> {
    val assets = c.assets.list("").orEmpty()
    return NAMES.keys.filter { it == "" || "my$it.zip" in assets }
}
fun dbId(c: Context) = prefs(c).getString("v", "")!!.takeIf { it in installed(c) } ?: ""
fun dbData(c: Context): File {
    val base = if (prefs(c).getBoolean("external", false)) File(prefs(c).getString("dir", File(backupDir(), "data").path)!!) else c.filesDir
    return File(base, "mysql-data${dbId(c)}")
}
fun dbConfig(c: Context) = File(c.filesDir, "my.cnf").apply { if (!exists()) writeText("[mysqld]\nmax_connections = 30\n") }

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
private fun Action(label: String, button: String, click: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White)
        Button(click, Modifier.width(160.dp)) { Text(button) }
    }

@Composable
fun MysqlScreen(c: Context) {
    val on = "mariadb" in Server.running
    val p = prefs(c)
    var page by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var version by remember { mutableStateOf(dbId(c)) }
    var external by remember { mutableStateOf(p.getBoolean("external", false)) }
    var pick by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<File?>(null) }
    val log = File(c.filesDir, "run/mariadb/server.log")
    TextButton({ if (page == "") detail = "" else page = "" }) { Text("Back") }
    when (page) {
        "sql" -> SqlRunner(c)
        "config" -> {
            Field(text, "my.cnf") { text = it }
            Button({ dbConfig(c).writeText(text); Server.log("my.cnf saved. Restart MariaDB"); page = "" }) { Text("Save") }
        }
        "dir" -> Browser("") { f -> if (f != null) p.edit().putString("dir", f.path).apply(); page = "" }
        "log" -> {
            val board = androidx.compose.ui.platform.LocalClipboardManager.current
            var body by remember { mutableStateOf(if (log.exists()) log.readLines().takeLast(200).joinToString("\n") else "") }
            Row {
                TextButton({ board.setText(androidx.compose.ui.text.AnnotatedString(body)) }) { Text("Copy") }
                TextButton({ if (log.exists()) log.writeText(""); body = "" }) { Text("Clear") }
            }
            Text(body.ifEmpty { "Log is empty" }, color = Green, fontSize = 11.sp)
        }
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Server", Modifier.weight(1f), color = Color.White)
                Switch(on, {
                    val port = c.getSharedPreferences("ports", 0).getInt("mariadb", 3306)
                    c.startForegroundService(Intent(c, ServerService::class.java).putExtra("name", "mariadb").putExtra("port", if (it) port else 0))
                })
            }
            Action("MySQL (MariaDB) version", NAMES[version]!!) { if (on) Server.log("Stop MariaDB first") else pick = true }
            Action("SQL commands", "Open") { page = "sql" }
            Action("Configuration", "Edit") { text = dbConfig(c).readText(); page = "config" }
            Action("External DB directory", "Edit") { if (on) Server.log("Stop MariaDB first") else page = "dir" }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Use External DB Directory", Modifier.weight(1f), color = Color.White)
                Switch(external, { external = it; p.edit().putBoolean("external", it).apply() }, enabled = !on)
            }
            Text(dbData(c).path, color = Muted, fontSize = 11.sp)
            Action("Log file", "Open") { page = "log" }
            Text("Backup", color = Color.White)
            val files = remember(busy) { backupDir().listFiles { f -> f.extension == "zip" || f.extension == "sql" }.orEmpty().sortedByDescending { it.lastModified() } }
            files.forEachIndexed { i, f ->
                TextButton({ if (on && !busy) chosen = f else Server.log("Start MariaDB first") }) { Text("${i + 1}. ${f.name}") }
            }
            Button({ backup(c) }, enabled = on && !busy) { Text(if (busy) "Working…" else "+ Back up") }
        }
    }
    if (pick) AlertDialog(onDismissRequest = { pick = false }, title = { Text("Select version") },
        confirmButton = { TextButton({ pick = false }) { Text("OK") } },
        text = {
            Column {
                Text("Each version keeps its own databases.")
                installed(c).forEach { id ->
                    val select = { version = id; p.edit().putString("v", id).apply() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(id == version, select); TextButton(select) { Text(NAMES[id]!!) }
                    }
                }
            }
        })
    chosen?.let { f ->
        AlertDialog(onDismissRequest = { chosen = null }, title = { Text("Restore ${f.name}?") },
            text = { Text("This replaces databases of the same name.") },
            confirmButton = { TextButton({ chosen = null; restore(c, f) }) { Text("Restore") } },
            dismissButton = { TextButton({ chosen = null }) { Text("Cancel") } })
    }
}
