package com.noizelabs.pocketserver

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.apache.ftpserver.*
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private fun prefs(c: Context) = c.getSharedPreferences("ftp", 0)
private fun users(c: Context): List<JSONObject> {
    val a = JSONArray(prefs(c).getString("users", "[]"))
    return List(a.length()) { a.getJSONObject(it) }
}

fun startFtp(c: Context, port: Int): FtpServer {
    val p = prefs(c)
    val anonymous = p.getBoolean("anon", false)
    require(anonymous || users(c).isNotEmpty()) { "Add a user first" }
    val factory = FtpServerFactory()
    val listener = ListenerFactory()
    listener.port = port
    if (!p.getBoolean("lan", false)) listener.serverAddress = "127.0.0.1"
    listener.dataConnectionConfiguration = DataConnectionConfigurationFactory()
        .apply { passivePorts = "50000-50020" }.createDataConnectionConfiguration()
    factory.addListener("default", listener.createListener())
    val store = File(c.filesDir, "ftp.properties").apply { writeText("") }
    val manager = PropertiesUserManagerFactory().apply { file = store }.createUserManager()
    fun add(name: String, pass: String?, home: String, write: Boolean) = manager.save(BaseUser().apply {
        this.name = name; password = pass; homeDirectory = home
        authorities = if (write) listOf(WritePermission()) else emptyList()
    })
    users(c).forEach { add(it.getString("name"), it.getString("pass"), it.getString("home"), it.getBoolean("write")) }
    if (anonymous) add("anonymous", null, htdocs().path, false)
    factory.userManager = manager
    factory.connectionConfig = ConnectionConfigFactory().apply { isAnonymousLoginEnabled = anonymous }.createConnectionConfig()
    return factory.createServer().also { it.start() }
}

@Composable
private fun Flag(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White); Switch(on, change)
    }

@Composable
fun FtpScreen(c: Context) {
    val p = prefs(c)
    val on = "ftp" in Server.running
    var list by remember { mutableStateOf(users(c)) }
    var port by remember { mutableStateOf(p.getInt("port", 2121).toString()) }
    var anon by remember { mutableStateOf(p.getBoolean("anon", false)) }
    var lan by remember { mutableStateOf(p.getBoolean("lan", false)) }
    var adding by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var home by remember { mutableStateOf(htdocs().path) }
    var write by remember { mutableStateOf(false) }
    fun update(new: List<JSONObject>) { list = new; p.edit().putString("users", JSONArray(new).toString()).apply() }
    val number = port.toIntOrNull()?.takeIf { it in 1024..65535 }

    if (browse) {
        Browser("") { f -> if (f != null) home = f.path; browse = false }
    } else if (adding) {
        TextButton({ adding = false }) { Text("Back") }
        Text("New User", color = Color.White)
        Field(name, "Username") { name = it.trim() }
        Field(pass, "Password") { pass = it }
        Field(home, "Folder") { home = it }
        Button({ browse = true }) { Text("Browse folder") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(write, { write = it }); Text("Allow Files Modify", color = Color.White)
        }
        Button({
            update(list.filter { it.getString("name") != name } +
                JSONObject().put("name", name).put("pass", pass).put("home", home).put("write", write))
            name = ""; pass = ""; adding = false
        }, enabled = name.isNotEmpty() && name != "anonymous" && pass.isNotEmpty() && File(home).isDirectory) { Text("Save") }
    } else {
        TextButton({ detail = "" }) { Text("Back") }
        Flag("Enable Server", on) {
            c.startForegroundService(Intent(c, ServerService::class.java).putExtra("name", "ftp").putExtra("port", if (it) number ?: 2121 else 0))
        }
        Field(port, "Port") {
            port = it.filter(Char::isDigit).take(5)
            port.toIntOrNull()?.takeIf { n -> n in 1024..65535 }?.let { n -> p.edit().putInt("port", n).apply() }
        }
        Flag("Anonymous (read only)", anon) { anon = it; p.edit().putBoolean("anon", it).apply() }
        Flag("Allow other devices on Wi-Fi", lan) { lan = it; p.edit().putBoolean("lan", it).apply() }
        Text("Stop and start FTP after changes. FTP is not encrypted.", color = Muted)
        Text("Users", color = Color.White)
        list.forEach { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${u.getString("name")}\n${u.getString("home")}", Modifier.weight(1f), color = Color.White)
                TextButton({ update(list - u) }) { Text("✕") }
            }
        }
        Button({ adding = true }) { Text("+ New user") }
    }
}
