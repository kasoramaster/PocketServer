package com.noizelabs.pocketserver

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.io.File
import kotlin.concurrent.thread

fun wifiIp(): String = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.name.startsWith("wlan") || it.name.startsWith("ap") }
        .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }?.hostAddress
}.getOrNull() ?: "Not connected"

@Composable
private fun Ring(label: String, value: Float, m: Modifier) = Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
    Box(contentAlignment = Alignment.Center) {
        CircularProgressIndicator({ value }, Modifier.size(76.dp), color = Green, strokeWidth = 7.dp)
        Text("${(value * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold)
    }
    Text(label, color = Muted, fontSize = 11.sp)
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp), content = content)

@Composable
fun MainActivity.Dashboard() {
    var publicIp by remember { mutableStateOf("Tap to detect") }
    var ip by remember { mutableStateOf(wifiIp()) }
    val memory = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    val disk = StatFs(filesDir.path)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_front), null, Modifier.size(80.dp))
        Title("PocketServer", "Your web server, anywhere.")
    }
    Card {
        Text(if (Server.running.isEmpty()) "Servers stopped" else "✓ Server running", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("${Server.running.size} services active", color = Muted, fontSize = 12.sp)
        Button({
            if (Server.running.isEmpty()) services.forEach { toggle(it.first, true) }
            else Server.running.toList().forEach { startForegroundService(Intent(this@Dashboard, ServerService::class.java).putExtra("name", it).putExtra("port", 0)) }
        }, Modifier.fillMaxWidth()) { Text(if (Server.running.isEmpty()) "Start All" else "Stop All") }
    }
    Row {
        Ring("RAM", 1f - memory.availMem.toFloat() / memory.totalMem, Modifier.weight(1f))
        Ring("Storage", 1f - disk.availableBytes.toFloat() / disk.totalBytes, Modifier.weight(1f))
    }
    Card {
        TextButton({ ip = wifiIp() }) { Text("Wi-Fi IP: $ip") }
        TextButton({
            publicIp = "Checking…"
            thread {
                val r = runCatching { java.net.URL("https://api.ipify.org").readText() }.getOrDefault("Unavailable")
                Server.main.post { publicIp = r }
            }
        }) { Text("Public IP: $publicIp") }
    }
    NavCard("DX", "DeepX assistant", "Voice and screen control") { startActivity(Intent(this@Dashboard, ai.skydive.agent.MainActivity::class.java)) }
    SectionLabel("Quick access")
    listOf(listOf("PHP" to "php", "Database" to "mariadb", "Apps" to "apps"), listOf("Projects" to "projects", "Scheduler" to "tool:Scheduler", "Files" to "tool:File manager"),
        listOf("Add-ons" to "addons", "Components" to "components", "Assistant" to "ai")).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (title, route) -> FilledTonalButton({ detail = route }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text(title, fontSize = 12.sp) } }
        }
    }
    SectionLabel("Status")
    services.forEach { (name, _) ->
        val on = name in Server.running
        NavCard(if (on) "✓" else "–", label[name]!!, if (on) "ON · localhost:${port(name)}" else "OFF · port ${port(name)}", active = on) { detail = name }
    }
}

private val PACKAGES = listOf("flask", "requests", "django", "fastapi", "uvicorn", "python-dotenv", "pymysql", "redis")

@Composable
fun MainActivity.Components() {
    Title("Components", "Python packages. Installing needs internet.")
    val site = File(filesDir, "python/lib").listFiles()?.firstOrNull()?.let { File(it, "site-packages") }
    PACKAGES.forEach { name ->
        val folder = mapOf("python-dotenv" to "dotenv")[name] ?: name
        val installed = site != null && File(site, folder).exists()
        NavCard(if (installed) "✓" else "↓", name, if (installed) "Installed" else "Tap to install", active = installed) {
            shell(applicationContext, "pip install $name", ""); detail = "logs"
        }
    }
}

private fun MainActivity.starter(folder: String, file: String, text: String) {
    val f = File(htdocs(), "$folder/$file")
    if (f.exists()) Server.log("$folder already exists")
    else runCatching { f.parentFile!!.mkdirs(); f.writeText(text); Server.log("Created pockethtdocs/$folder") }.onFailure { Server.log("Allow file access first") }
}

@Composable
fun MainActivity.AddOns() {
    Title("Add-ons", "Apps and starter projects.")
    NavCard("W", "WordPress", "Download the latest release") { wordpress(); detail = "logs" }
    listOf("CodeIgniter" to "codeigniter4/appstarter ci4", "Slim" to "slim/slim-skeleton slim", "Laravel" to "laravel/laravel laravel").forEach { (name, args) ->
        NavCard("C", name, "Install with Composer") { shell(applicationContext, "composer create-project $args", ""); detail = "logs" }
    }
    NavCard("Py", "Flask starter", "pockethtdocs/python/app.py") {
        starter("python", "app.py", "import os\nfrom flask import Flask\napp = Flask(__name__)\n\n@app.get('/')\ndef home():\n    return 'Hello from Flask'\n\napp.run(host='127.0.0.1', port=int(os.environ.get('PORT', 8000)))\n")
    }
    NavCard("JS", "Node starter", "pockethtdocs/hello/index.js") { starter("hello", "index.js", "module.exports = (req, res) => res.end('Hello from Node')\n") }
    NavCard("P", "PHP info", "pockethtdocs/info/index.php") { starter("info", "index.php", "<?php phpinfo();\n") }
}

@Composable
private fun Doc(vararg sections: Pair<String, String>) = sections.forEach { (title, body) ->
    Card { Text(title, color = Green, fontWeight = FontWeight.Bold); Text(body, color = Color.White, fontSize = 13.sp) }
}

@Composable
fun MainActivity.About() {
    Title("About PocketServer", "Version ${appVersion(applicationContext)} · Noize Labs")
    Doc("How it works" to "Servers run inside the app as separate processes, without root. A foreground service keeps them running. Put websites in pockethtdocs, one folder per project.",
        "Web" to "Nginx, Apache and lighttpd share PHP-FPM and your files. Apache reads .htaccess fully.",
        "Apps and data" to "Node.js, Python, MariaDB and Redis each use their own port.",
        "Tools" to "FTP, scheduler, terminals, code editor, Composer, npm, pip, Git and an optional AI assistant.",
        "Licences" to "Bundled software belongs to its own authors under their own licences.")
    TextButton({ startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kasoramaster/PocketServer"))) }) { Text("Project page") }
}

@Composable
fun MainActivity.Privacy() {
    Title("Privacy policy", "Effective 1 January 2027")
    Doc("Your data" to "Projects, databases, logs and settings are stored on your phone. The app has no accounts, ads or analytics.",
        "Internet connections" to "GitHub for update checks when the app opens. Package sites when you install components, including Flask, which is installed automatically if missing. api.ipify.org when you detect your public IP. No-IP, mail servers and your AI provider when you use those features. Your own scripts can connect anywhere.",
        "AI assistant" to "Only the text in the message box is sent, to the provider you choose, when you tap Send. That provider's own policy applies. Your API key is stored encrypted.",
        "DeepX assistant" to "Optional. With the permissions you grant, it can use the microphone, see and control the screen, read notifications and contacts, place calls, send SMS and access files. Data it needs for a request may be sent to the AI provider you configure.",
        "Screen reading" to "Optional. It reads the screen only when you hold the bubble, skips password fields and cannot tap or type.",
        "Storage and sharing" to "All-files access is used for pockethtdocs and backups. Other apps with storage access can read those folders.",
        "Your control" to "Turn off permissions in Android settings, and delete data by removing those folders or uninstalling the app.",
        "Contact" to "Open an issue on the project's GitHub page.")
}
