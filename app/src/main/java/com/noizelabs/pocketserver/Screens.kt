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
var busy by mutableStateOf(false)

fun backupDir() = File(Environment.getExternalStorageDirectory(), "PocketServer")

private fun db(c: Context, lib: String, vararg args: String) =
    dbProcess(c, lib, listOf("--no-defaults", "--socket=${c.filesDir}/mysql.sock", "-uroot") + args)

private fun job(action: () -> Unit) {
    busy = true
    thread {
        try { action() } catch (e: Exception) { Server.log("mariadb: ${e.message}") }
        Server.main.post { busy = false }
    }
}

fun backup(c: Context) = job {
    check(backupDir().isDirectory || backupDir().mkdirs()) { "Can't create the PocketServer folder" }
    val errors = File(c.cacheDir, "db-error.log")
    val list = db(c, "cli", "-N", "-B", "-e", "SHOW DATABASES").redirectError(errors).start()
    val names = list.inputStream.bufferedReader().readLines()
        .filter { it !in listOf("mysql", "information_schema", "performance_schema", "sys") }
    check(list.waitFor() == 0) { errors.readText() }
    check(names.isNotEmpty()) { "No user databases to back up" }
    val time = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(java.util.Date())
    val part = File(backupDir(), "$time.part")
    java.util.zip.ZipOutputStream(part.outputStream()).use { zip ->
        names.forEach { name ->
            val sql = File(c.cacheDir, "dump.sql")
            val code = db(c, "dump", "--add-drop-database", "--routines", "--databases", name)
                .redirectOutput(sql).redirectError(errors).start().waitFor()
            check(code == 0) { errors.readText() }
            zip.putNextEntry(java.util.zip.ZipEntry("$name.sql")); sql.inputStream().use { it.copyTo(zip) }; sql.delete()
        }
    }
    part.renameTo(File(backupDir(), "$time.zip"))
    Server.log("mariadb: backup $time.zip saved")
}

fun restore(c: Context, file: File) = job {
    fun apply(sql: File) {
        val p = db(c, "cli").redirectInput(sql).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().forEachLine { Server.log("mariadb: $it") }
        check(p.waitFor() == 0) { "restore failed" }
    }
    if (file.extension == "sql") apply(file)
    else java.util.zip.ZipInputStream(file.inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.forEach { _ ->
            val sql = File(c.cacheDir, "restore.sql")
            sql.outputStream().use { zip.copyTo(it) }; apply(sql); sql.delete()
        }
    }
    Server.log("mariadb: restored ${file.name}")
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
    val config = java.io.File(filesDir, "run/$name/server.conf")
    if (config.exists()) {
        Text("Current configuration", color = Color.White)
        Text(config.readText(), color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
    }
    Text("Logs, newest first", color = Color.White)
    Server.logs.filter { it.startsWith("$name:") }.takeLast(50).asReversed()
        .forEach { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
}
