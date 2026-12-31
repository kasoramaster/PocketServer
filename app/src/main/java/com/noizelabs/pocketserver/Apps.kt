package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import java.io.File

private fun prefs(c: Context) = c.getSharedPreferences("apps", 0)
fun appConfig(c: Context, name: String) = JSONObject(prefs(c).getString(name, "{}")!!)

@Composable
fun AppsScreen(c: Context) {
    var folder by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("node server.js") }
    var port by remember { mutableStateOf("4000") }
    var restart by remember { mutableStateOf(true) }
    var version by remember { mutableIntStateOf(0) }
    fun send(name: String, p: Int) = c.startForegroundService(Intent(c, ServerService::class.java).putExtra("name", name).putExtra("port", p))
    TextButton({ detail = "" }) { Text("‹ Back") }
    Text("Apps", color = Color.White)
    Text("Keep long-running projects alive. Your app should listen on the PORT variable.", color = Muted)
    key(version) {
        prefs(c).all.keys.sorted().forEach { name ->
            val app = appConfig(c, name)
            val on = name in Server.running
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name.removePrefix("app:"), color = Color.White)
                    Text("${app.getString("command")} · port ${app.getInt("port")}", color = if (on) Green else Muted)
                }
                Switch(on, { send(name, if (it) app.getInt("port") else 0) })
                TextButton({ if (!on) { prefs(c).edit().remove(name).apply(); version++ } }, enabled = !on) { Text("✕") }
            }
        }
    }
    SectionLabel("Add app")
    Field(folder, "Folder in pockethtdocs") { folder = it.trim() }
    Field(command, "Start command (node, python, php or binary)") { command = it }
    Field(port, "Port") { port = it.filter(Char::isDigit).take(5) }
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(restart, { restart = it }); Text("Restart if it crashes", color = Color.White) }
    val number = port.toIntOrNull()?.takeIf { it in 1024..65535 }
    val shellOnly = command.substringBefore(' ') in listOf("npm", "composer", "pip", "cd")
    if (shellOnly) Text("Start the script directly, for example: node server.js", color = Green)
    Button({
        prefs(c).edit().putString("app:$folder", JSONObject().put("command", command.trim()).put("port", number).put("restart", restart).toString()).apply()
        folder = ""; version++
    }, enabled = number != null && !shellOnly && command.isNotBlank() && folder.matches(Regex("[\\w-]+")) && File(htdocs(), folder).isDirectory) { Text("Save app") }
}
