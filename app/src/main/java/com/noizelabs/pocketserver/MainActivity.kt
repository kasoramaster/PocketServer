package com.noizelabs.pocketserver

import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.documentfile.provider.DocumentFile
import java.io.File
import kotlin.concurrent.thread

val Surf = Color(0xFF07140D)
val Muted = Color(0xFF8FA899)
val Green = Color(0xFF39E87C)
val Ink = Color(0xFF03140B)
val Back = Brush.verticalGradient(listOf(Color(0xFF0B3D24), Color(0xFF020805), Color.Black))
val Go = Brush.horizontalGradient(listOf(Color(0xFF7CFF9B), Color(0xFF00A862)))
val Panel = Brush.linearGradient(listOf(Color(0xFF103A26), Color(0xFF07140D)))

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContent { MaterialTheme(darkColorScheme(primary = Green, onPrimary = Ink, background = Color.Black, surface = Surf)) { App() } }
    }

    override fun onResume() {
        super.onResume()
        if (!canUseFiles()) return
        seed("index.php", "<?php echo 'Hello from PHP ' . PHP_VERSION;\n")
        seed("welcome/index.js", "module.exports = (req, res) => res.end('Welcome from Node.js')\n")
    }

    private fun seed(path: String, text: String) = File(htdocs(), path).let {
        if (!it.exists()) runCatching { it.parentFile!!.mkdirs(); it.writeText(text) }
    }

    private fun canUseFiles() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == 0

    private fun allowFiles() {
        if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        else requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    private fun allowBackground() {
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }


    val services = listOf("nginx" to 8080, "apache" to 8081, "lighttpd" to 8082, "node" to 3000, "mariadb" to 3306, "python" to 8000, "redis" to 6379)
    val label = mapOf("nginx" to "Nginx", "apache" to "Apache", "lighttpd" to "Lighttpd", "node" to "Node.js", "mariadb" to "MariaDB", "python" to "Python", "redis" to "Redis")
    fun port(n: String) = getSharedPreferences("ports", MODE_PRIVATE).getInt(n, services.first { it.first == n }.second)

    fun toggle(n: String, on: Boolean) {
        if (on && !canUseFiles()) { allowFiles(); return }
        startForegroundService(Intent(this, ServerService::class.java).putExtra("name", n).putExtra("port", if (on) port(n) else 0))
    }

    fun open(path: String) {
        val web = WEB.firstOrNull { it in Server.running } ?: run { Server.log("Start a web server first"); return }
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:${port(web)}/$path")))
    }

    private fun installPma() = thread {
        try {
            val dir = File(htdocs(), "phpmyadmin")
            if (!File(dir, "config.inc.php").exists()) {
                Server.log("Installing phpMyAdmin, please wait")
                java.util.zip.ZipInputStream(assets.open("pma.zip")).use { zip ->
                    generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach {
                        val out = File(dir, it.name.substringAfter('/'))
                        out.parentFile!!.mkdirs(); out.outputStream().use { o -> zip.copyTo(o) }
                    }
                }
                val secret = java.util.UUID.randomUUID().toString().replace("-", "")
                File(dir, "config.inc.php").writeText("<?php\n\$cfg['blowfish_secret']='$secret';\n\$cfg['AllowArbitraryServer']=true;\n" +
                    "\$cfg['Servers'][1]=['auth_type'=>'cookie','host'=>'127.0.0.1','port'=>'${port("mariadb")}'];\n\$cfg['TempDir']='$cacheDir';\n")
            }
            open("phpmyadmin/index.php")
        } catch (e: Exception) { Server.log("phpMyAdmin: ${e.message}") }
    }

    private var openServers: () -> Unit = {}

    @Composable
    fun App() {
        var tab by remember { mutableIntStateOf(0) }
        var updates by remember { mutableStateOf(false) }
        openServers = { tab = 1 }
        UpdateDialog(this)
        val notify = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        Scaffold(containerColor = Color.Black, contentWindowInsets = WindowInsets.safeDrawing, bottomBar = {
            NavigationBar(containerColor = Ink) {
                listOf("Home" to "⌂", "Servers" to "▣", "Projects" to "▤", "Tools" to "⌘", "Settings" to "⚙").forEachIndexed { i, t ->
                    NavigationBarItem(tab == i, { tab = i }, { Text(t.second, fontSize = 21.sp) }, label = { Text(t.first, fontSize = 10.sp) })
                }
            }
        }) { pad ->
            Column(Modifier.fillMaxSize().background(Back).padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tab) {
                    0 -> Dashboard { tab = 1 }
                    1 -> Servers()
                    2 -> Projects()
                    3 -> Tools()
                    else -> if (updates) UpdatesScreen(applicationContext) { updates = false } else {
                        Title("Settings", "Configure your PocketServer environment.")
                        Item("Storage", "Allow access to pockethtdocs") { allowFiles() }
                        val perf = getSharedPreferences("perf", MODE_PRIVATE)
                        var mode by remember { mutableIntStateOf(perf.getInt("mode", 1)) }
                        Item("Performance mode", listOf("Battery saver", "Balanced", "Performance")[mode] + ". Tap to change, then stop all") {
                            mode = (mode + 1) % 3; perf.edit().putInt("mode", mode).apply()
                        }
                        Item("Floating bubble", "Tap to turn on or off") {
                            if (!Settings.canDrawOverlays(this@MainActivity))
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            else {
                                val on = !perf.getBoolean("bubble", false)
                                perf.edit().putBoolean("bubble", on).apply()
                                if (on) showBubble(applicationContext) else hideBubble(applicationContext)
                                Server.log(if (on) "Bubble on" else "Bubble off")
                            }
                        }
                        Item("Background running", "Exempt from battery limits") { allowBackground() }
                        Item("Network & ports", "Edit ports on the Servers tab") { tab = 1 }
                        Item("Appearance", "Green and black") {}
                        Item("Updates and release notes", "Version ${appVersion(applicationContext)}") { updates = true }
                        Item("About PocketServer", "Version ${appVersion(applicationContext)} · Noize Labs") {}
                    }
                }
            }
        }
    }

    @Composable
    fun Title(title: String, sub: String) = Column {
        Text(title, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = Muted, fontSize = 12.sp)
    }

    @Composable
    fun Item(title: String, sub: String, click: () -> Unit) =
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel).clickable(onClick = click).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, color = Color.White, fontWeight = FontWeight.SemiBold); Text(sub, color = Muted, fontSize = 11.sp) }
            Text("›", color = Green, fontSize = 25.sp)
        }

    @Composable
    fun Metric(title: String, value: String, sub: String, modifier: Modifier) =
        Column(modifier.clip(RoundedCornerShape(17.dp)).background(Panel).padding(15.dp)) {
            Text(title, color = Muted, fontSize = 11.sp)
            Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = Muted, fontSize = 10.sp)
        }

    @Composable
    fun Service(n: String, editable: Boolean) {
        val on = n in Server.running
        var text by remember { mutableStateOf(port(n).toString()) }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).clickable { detail = n; openServers() }) {
                Text(label[n]!!, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(if (on) "● Running · ${port(n)}" else "● Stopped · ${port(n)}", color = if (on) Green else Muted, fontSize = 11.sp)
            }
            if (editable) OutlinedTextField(text, {
                text = it.filter(Char::isDigit).take(5)
                text.toIntOrNull()?.takeIf { p -> p in 1024..65535 && p != 9000 }?.let { p -> getSharedPreferences("ports", MODE_PRIVATE).edit().putInt(n, p).apply() }
            }, Modifier.width(90.dp), enabled = !on, singleLine = true, label = { Text("Port") })
            Switch(on, { toggle(n, it) })
        }
    }

    @Composable
    fun Dashboard(manage: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Noize Labs", color = Green, fontSize = 11.sp); Title("PocketServer", "Your web server, anywhere.") }
            Image(painterResource(R.drawable.ic_logo), null, Modifier.size(56.dp))
        }
        val count = Server.running.size
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).padding(20.dp)) {
            Text(if (count > 0) "Environment running" else "Ready to develop?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("$count of ${services.size} services running", color = Muted, fontSize = 12.sp)
            Row {
                TextButton({ services.forEach { if (it.first !in Server.running) toggle(it.first, true) } }) { Text("Start all") }
                TextButton({ Server.running.toList().forEach { toggle(it, false) } }) { Text("Stop all") }
                TextButton(manage) { Text("Manage") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric("Projects", "${htdocs().listFiles()?.count { it.isDirectory } ?: 0}", "pockethtdocs", Modifier.weight(1f))
            Metric("Database", if ("mariadb" in Server.running) "Online" else "Offline", "MariaDB · ${port("mariadb")}", Modifier.weight(1f))
        }
        services.forEach { Service(it.first, false) }
    }

    @Composable
    fun Servers() {
        if (detail == "mariadb") { MysqlScreen(this); return }
        if (detail == "redis") { RedisScreen(this); return }
        if (detail == "ftp") { FtpScreen(this); return }
        if (detail == "php") { PhpScreen(this); return }
        if (detail != "") { ServerScreen(detail); return }
        Item("MySQL", "Version, backups, configuration") { detail = "mariadb" }
        Item("Redis", "Password, configuration and console") { detail = "redis" }
        Item("FTP", "Users, port and access") { detail = "ftp" }
        Item("PHP", "Version, console, configuration and logs") { detail = "php" }
        Title("Servers", "Manage your local services independently.")
        services.forEach { Service(it.first, true) }
        Text("PHP-FPM starts and stops with the web servers.", color = Muted, fontSize = 12.sp)
    }

    @Composable
    fun Projects() {
        Title("Websites & projects", "Folders inside pockethtdocs.")
        val folders = htdocs().listFiles()?.filter { it.isDirectory }.orEmpty()
        if (folders.isEmpty()) Text("Create a folder in pockethtdocs to get started.", color = Muted)
        folders.forEach { f ->
            val node = File(f, "index.js").exists()
            Item(f.name, if (node) "Node.js project" else "Website") {
                if (!node) open("${f.name}/")
                else if ("node" in Server.running) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://localhost:${port("node")}/${f.name}")))
                else Server.log("Start Node.js first")
            }
        }
    }

    @Composable
    fun Tools() {
        Title("Developer tools", "Everything you need in one place.")
        var tool by remember { mutableStateOf("") }
        val board = androidx.compose.ui.platform.LocalClipboardManager.current
        fun copy(t: String) = board.setText(androidx.compose.ui.text.AnnotatedString(t))
        if (tool != "") {
            TextButton({ tool = "" }) { Text("All tools") }
            when (tool) {
                "File manager" -> FileManager()
                "Terminal" -> Terminal(applicationContext, false)
                "Git" -> Terminal(applicationContext, true)
                "Scheduler" -> Scheduler(applicationContext)
                "Mail" -> Mail(applicationContext)
                else -> NoIp(applicationContext)
            }
        } else {
            Item("phpMyAdmin", "Choose the database server at login") { installPma() }
            Item("Adminer", "Start MariaDB and a web server first") { open("adminer/index.php") }
            Item("Database password", "User admin. Tap to copy") { copy(dbPassword(applicationContext)) }
            Item("Add-on: WordPress", "Download into pockethtdocs") { wordpress() }
            Item("Code editor", "Tabs and highlighting for pockethtdocs") {
                if (canUseFiles()) startActivity(Intent(this@MainActivity, EditorActivity::class.java)) else allowFiles()
            }
            listOf("File manager", "Terminal", "Git", "Scheduler", "No-IP", "Mail").forEach { n -> Item(n, "Open") { tool = n } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Logs, newest first", Modifier.weight(1f), color = Color.White)
            TextButton({ copy(Server.logs.joinToString("\n")) }) { Text("Copy") }
            TextButton({ Server.logs.clear() }) { Text("Clear") }
        }
        Server.logs.takeLast(100).asReversed().forEach { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
    }
}
