package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

private fun id(v: String) = v.substringBeforeLast('.').replace('.', '_')
fun phpVersions(c: Context) = listOf("8.6.1", "8.5.14", "8.4.29", "8.3.38", "8.2.37", "8.1.34", "8.0.30", "7.4.33", "7.3.33", "5.6.40")
    .filter { File(c.applicationInfo.nativeLibraryDir, "libfpm_${id(it)}.so").exists() }
private fun chosen(c: Context) = c.getSharedPreferences("php", 0).getString("v", "")!!.takeIf { it in phpVersions(c) }
fun phpCli(c: Context) = chosen(c)?.let { "libphp_${id(it)}.so" } ?: "libphp.so"
fun phpFpm(c: Context) = chosen(c)?.let { "libfpm_${id(it)}.so" } ?: "libphpfpm.so"

fun phpIni(c: Context) = File(c.filesDir, "php.ini").apply {
    if (!exists()) writeText("memory_limit = 128M\nupload_max_filesize = 32M\npost_max_size = 32M\nmax_execution_time = 60\ndisplay_errors = On\n")
}

@Composable
private fun Action(label: String, button: String, click: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White)
        Button(click, Modifier.width(160.dp)) { Text(button) }
    }

@Composable
fun PhpScreen(c: Context) {
    var page by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(chosen(c) ?: "") }
    var text by remember { mutableStateOf("") }
    val on = "php" in Server.running
    fun service(port: Int) = c.startForegroundService(Intent(c, ServerService::class.java).putExtra("name", "php").putExtra("port", port))
    TextButton({ if (page == "") detail = "" else page = "" }) { Text("Back") }
    when (page) {
        "console" -> Console(c)
        "config" -> {
            Field(text, "php.ini") { text = it }
            Button({ phpIni(c).writeText(text); Server.log("php.ini saved. Restart PHP"); page = "" }) { Text("Save") }
        }
        "mail" -> Mail(c)
        "log", "maillog" -> {
            val f = if (page == "log") File(c.filesDir, "run/php/server.log") else File(htdocs(), "outbox/mail.log")
            var body by remember(page) { mutableStateOf(if (f.exists()) f.readLines().takeLast(200).joinToString("\n") else "") }
            val board = androidx.compose.ui.platform.LocalClipboardManager.current
            Row {
                TextButton({ board.setText(androidx.compose.ui.text.AnnotatedString(body)) }) { Text("Copy") }
                TextButton({ if (f.exists()) f.writeText(""); body = "" }) { Text("Clear") }
            }
            Text(body.ifEmpty { "Log is empty" }, color = Green, fontSize = 11.sp)
        }
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Server", Modifier.weight(1f), color = Color.White)
                Switch(on, { service(if (it) 9000 else 0) })
            }
            Action("PHP version", version.ifEmpty { "Default" }) { pick = true }
            Action("Composer & PHP", "Console") { page = "console" }
            Action("Configuration", "Edit") { text = phpIni(c).readText(); page = "config" }
            Action("Log file", "Open") { page = "log" }
            Action("Mail config", "Edit") { page = "mail" }
            Action("Mail log file", "Open") { page = "maillog" }
        }
    }
    if (pick) AlertDialog(onDismissRequest = { pick = false }, title = { Text("Select PHP version") },
        confirmButton = { TextButton({ pick = false }) { Text("OK") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (phpVersions(c) + "").forEach { v ->
                    val select = {
                        version = v; c.getSharedPreferences("php", 0).edit().putString("v", v).apply()
                        if (on) { service(0); Server.log("PHP stopped. Switch it on again to use the new version") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(v == version, select)
                        TextButton(select) { Text(v.ifEmpty { "Default (all extensions)" }) }
                    }
                }
            }
        })
}

@Composable
fun Console(c: Context) {
    val out = remember { mutableStateListOf<String>() }
    var folder by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    fun run(program: String) {
        out.add("> $program $command")
        shell(c, "$program $command", folder) { line -> Server.main.post { out.add(line) } }
    }
    Text("Manager", color = Color.White, fontSize = 20.sp)
    Field(folder, "Project folder in pockethtdocs") { folder = it }
    Column(Modifier.fillMaxWidth().height(300.dp).background(Color.Black).verticalScroll(rememberScrollState()).padding(8.dp)) {
        Text("Working directory: ${File(htdocs(), folder).path}", color = Green, fontSize = 11.sp)
        out.asReversed().forEach { Text(it, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(command, { command = it }, Modifier.weight(1f), label = { Text("Command") })
        Button({ command = "--help" }) { Text("<-?") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ run("composer") }, Modifier.weight(1f)) { Text("To Composer") }
        Button({ run("php") }, Modifier.weight(1f)) { Text("To PHP") }
    }
}
