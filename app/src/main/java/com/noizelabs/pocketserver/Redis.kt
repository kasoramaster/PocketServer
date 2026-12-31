package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.concurrent.thread

fun redisPassword(c: Context) = c.getSharedPreferences("redis", 0).getString("pw", "")!!
fun redisConfig(c: Context) = File(c.filesDir, "redis.conf").apply {
    if (!exists()) writeText("appendonly yes\nmaxmemory 64mb\nmaxmemory-policy allkeys-lru\n")
}

private fun cli(c: Context, port: Int, command: String, out: (String) -> Unit) = thread {
    try {
        val words = Regex("\"([^\"]*)\"|(\\S+)").findAll(command).map { it.groupValues[1] + it.groupValues[2] }.toList()
        val auth = redisPassword(c).let { if (it.isEmpty()) emptyList() else listOf("-a", it, "--no-auth-warning") }
        val builder = ProcessBuilder(listOf("${c.applicationInfo.nativeLibraryDir}/libredis_cli.so", "-p", "$port") + auth + words)
            .redirectErrorStream(true)
        builder.environment()["LD_LIBRARY_PATH"] = linkLibs(c).path
        val p = builder.start()
        p.outputStream.close()
        p.inputStream.bufferedReader().forEachLine { line -> Server.main.post { out(line) } }
    } catch (e: Exception) { Server.main.post { out("Error: ${e.message}") } }
}

@Composable
fun RedisScreen(c: Context) {
    val on = "redis" in Server.running
    val ports = c.getSharedPreferences("ports", 0)
    var port by remember { mutableStateOf(ports.getInt("redis", 6379).toString()) }
    var password by remember { mutableStateOf(redisPassword(c)) }
    var page by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("PING") }
    val out = remember { mutableStateListOf<String>() }
    val number = port.toIntOrNull()?.takeIf { it in 1024..65535 }
    val log = File(c.filesDir, "run/redis/server.log")
    val board = androidx.compose.ui.platform.LocalClipboardManager.current
    TextButton({ if (page == "") detail = "" else page = "" }) { Text("Back") }
    when (page) {
        "config" -> {
            Field(text, "redis.conf") { text = it }
            Button({ redisConfig(c).writeText(text); Server.log("redis.conf saved. Restart Redis"); page = "" }) { Text("Save") }
        }
        "log" -> {
            Row {
                TextButton({ board.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("Copy") }
                TextButton({ if (log.exists()) log.writeText(""); text = "" }) { Text("Clear") }
            }
            Text(text.ifEmpty { "Log is empty" }, color = Green, fontSize = 11.sp)
        }
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Server", Modifier.weight(1f), color = Color.White)
                Switch(on, {
                    c.startForegroundService(Intent(c, ServerService::class.java).putExtra("name", "redis").putExtra("port", if (it) number ?: 6379 else 0))
                })
            }
            Field(port, "Port") {
                port = it.filter(Char::isDigit).take(5)
                port.toIntOrNull()?.takeIf { n -> n in 1024..65535 }?.let { n -> ports.edit().putInt("redis", n).apply() }
            }
            Field(password, "Password (blank = none)") {
                password = it.trim(); c.getSharedPreferences("redis", 0).edit().putString("pw", password).apply()
            }
            Text("Restart Redis after changing port or password.", color = Muted)
            Row {
                TextButton({ text = redisConfig(c).readText(); page = "config" }) { Text("Edit configuration") }
                TextButton({ text = if (log.exists()) log.readLines().takeLast(200).joinToString("\n") else ""; page = "log" }) { Text("Open log") }
            }
            Field(command, "Command, e.g. SET name Noize") { command = it }
            Row {
                Button({ out.add("> $command"); cli(c, number ?: 6379, command) { out.add(it) } }, enabled = on) { Text("Run") }
                TextButton({ out.clear() }) { Text("Clear output") }
            }
            out.takeLast(100).asReversed().forEach { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
    }
}
