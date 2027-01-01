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


class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        palette = THEMES.firstOrNull { it.name == getSharedPreferences("ui", MODE_PRIVATE).getString("theme", "") } ?: THEMES[0]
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

    private val glyph = mapOf("nginx" to "N", "apache" to "A", "lighttpd" to "L", "node" to "JS", "mariadb" to "DB", "python" to "Py", "redis" to "R")
    private val tools = mapOf("Terminal" to ">_", "Git" to "⑂", "File manager" to "▤", "Scheduler" to "◷", "No-IP" to "IP", "Mail" to "✉")

    @Composable
    fun App() {
        var tab by remember { mutableIntStateOf(0) }
        val notify = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        UpdateDialog(this)
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(4000)
            kotlin.concurrent.thread {
                runCatching {
                    val lib = File(pythonHome(applicationContext), "lib").listFiles()!!.first()
                    if (!File(lib, "site-packages/flask").exists()) shell(applicationContext, "pip install flask", "")
                }.onFailure { Server.log("Flask setup: ${it.message}") }
            }
        }
        BackHandler(detail != "" || tab != 0) { if (detail != "") detail = "" else tab = 0 }
        Scaffold(containerColor = Color.Black, contentWindowInsets = WindowInsets.safeDrawing, bottomBar = {
            NavigationBar(containerColor = Ink) {
                listOf("Home" to "⌂", "Servers" to "▣", "Tools" to "⌘", "Logs" to "≡", "Settings" to "⚙").forEachIndexed { i, t ->
                    NavigationBarItem(tab == i, { tab = i; detail = "" }, { Text(t.second, fontSize = 20.sp) }, label = { Text(t.first) })
                }
            }
        }) { pad ->
            key(tab, detail) {
                Column(Modifier.fillMaxSize().background(Back).padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (detail != "") Route(detail) else when (tab) {
                        0 -> Dashboard()
                        1 -> Servers()
                        2 -> Tools()
                        3 -> Logs()
                        else -> SettingsPage()
                    }
                }
            }
        }
    }

    @Composable
    fun Route(route: String) {
        val tool = route.removePrefix("tool:")
        when (route) {
            "ai" -> AiScreen(this)
            "cpanel" -> { TextButton({ detail = "" }) { Text("‹ Back") }; ControlPanel(this) }
            "copier" -> { TextButton({ detail = "" }) { Text("‹ Back") }; CopierScreen(this) }
            "components", "addons", "about", "privacy" -> { TextButton({ detail = "" }) { Text("‹ Back") }; when (route) { "components" -> Components(); "addons" -> AddOns(); "about" -> About(); else -> Privacy() } }
            "apps" -> AppsScreen(this)
            "php" -> PhpScreen(this)
            "mariadb" -> MysqlScreen(this)
            "ftp" -> FtpScreen(this)
            "redis" -> RedisScreen(this)
            in label.keys -> ServerScreen(route)
            "updates" -> UpdatesScreen(applicationContext) { detail = "" }
            else -> {
                TextButton({ detail = "" }) { Text("‹ Back") }
                when (route) {
                    "themes" -> { Title("Themes", "Pick your colour."); ThemePicker { getSharedPreferences("ui", MODE_PRIVATE).edit().putString("theme", it).apply(); hideBubble(applicationContext); if (Server.running.isNotEmpty()) showBubble(applicationContext) } }
                    "projects" -> Projects()
                    "logs" -> Logs()
                    else -> {
                        Title(tool, "")
                        when (tool) {
                            "Terminal" -> Terminal(applicationContext, false)
                            "Git" -> Terminal(applicationContext, true)
                            "File manager" -> FileManager()
                            "Scheduler" -> Scheduler(applicationContext)
                            "No-IP" -> NoIp(applicationContext)
                            "Mail" -> Mail(applicationContext)
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun Home() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Title("PocketServer", "Noize Labs · ${appVersion(applicationContext)}") }
            Image(painterResource(R.drawable.ic_logo), null, Modifier.size(56.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).padding(18.dp)) {
            Text("${Server.running.size} services running", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(Server.running.joinToString { label[it] ?: it.uppercase() }.ifEmpty { "Everything is stopped" }, color = Muted, fontSize = 12.sp)
            Row {
                TextButton({ services.forEach { if (it.first !in Server.running) toggle(it.first, true) } }) { Text("Start all") }
                TextButton({ Server.running.toList().forEach { startForegroundService(Intent(this@MainActivity, ServerService::class.java).putExtra("name", it).putExtra("port", 0)) } }) { Text("Stop all") }
            }
        }
        SectionLabel("Shortcuts")
        NavCard("▶", "Apps", "Run VPS-style projects") { detail = "apps" }
        NavCard("AI", "Assistant", "Ask with your own API key") { detail = "ai" }
        NavCard("▤", "Projects", "Websites in pockethtdocs") { detail = "projects" }
        NavCard("{}", "Code editor", "Edit your files") { editor() }
        NavCard("≡", "Logs", "Copy or clear") { detail = "logs" }
    }

    private fun editor() { if (canUseFiles()) startActivity(Intent(this, EditorActivity::class.java)) else allowFiles() }

    @Composable
    fun Servers() {
        Title("Servers", "Tap a name for its settings.")
        listOf("Web" to listOf("nginx", "apache", "lighttpd"), "Apps" to listOf("node", "python"), "Data" to listOf("mariadb", "redis")).forEach { (group, names) ->
            SectionLabel(group)
            names.forEach { Service(it, false) }
        }
        SectionLabel("Runtime and transfer")
        NavCard("P", "PHP", "Version, console, configuration", active = "php" in Server.running) { detail = "php" }
        NavCard("⇅", "FTP", "Users and access", active = "ftp" in Server.running) { detail = "ftp" }
    }

    @Composable
    fun Service(n: String, editable: Boolean) {
        val on = n in Server.running
        var text by remember { mutableStateOf(port(n).toString()) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavCard(glyph[n]!!, label[n]!!, if (on) "Running · ${port(n)}" else "Stopped · ${port(n)}", Modifier.weight(1f), on) { detail = n }
            Switch(on, { toggle(n, it) })
        }
        if (editable) Field(text, "Port") {
            text = it.filter(Char::isDigit).take(5)
            text.toIntOrNull()?.takeIf { p -> p in 1024..65535 && p != 9000 }?.let { p -> getSharedPreferences("ports", MODE_PRIVATE).edit().putInt(n, p).apply() }
        }
    }

    @Composable
    fun Tools() {
        Title("Tools", "Grouped by task.")
        val board = androidx.compose.ui.platform.LocalClipboardManager.current
        SectionLabel("Extend")
        NavCard("⧉", "Website copier", "Save a site for offline use") { if (canUseFiles()) detail = "copier" else allowFiles() }
        NavCard("↓", "Components", "Install missing packages") { detail = "components" }
        NavCard("+", "Add-ons", "Apps and starters") { detail = "addons" }
        SectionLabel("Develop")
        NavCard("#", "Linux terminal", "Alpine Linux with apk and sudo") { if (canUseFiles()) startActivity(Intent(this, TerminalActivity::class.java)) else allowFiles() }
        NavCard("{}", "Code editor", "Tabs and highlighting") { editor() }
        listOf("Terminal", "Git", "File manager").forEach { NavCard(tools[it]!!, it, "Open") { detail = "tool:$it" } }
        NavCard("cP", "Control panel", "Databases, disk usage, project backups") { detail = "cpanel" }
        SectionLabel("Database")
        NavCard("PM", "phpMyAdmin", "Start MariaDB and a web server") { installPma() }
        NavCard("Ad", "Adminer", "Start MariaDB and a web server") { open("adminer/index.php") }
        NavCard("🔑", "Database password", "User admin. Tap to copy") { board.setText(androidx.compose.ui.text.AnnotatedString(dbPassword(applicationContext))) }
        SectionLabel("Automate and send")
        listOf("Scheduler", "Mail", "No-IP").forEach { NavCard(tools[it]!!, it, "Open") { detail = "tool:$it" } }
        SectionLabel("Add-ons")
        NavCard("W", "WordPress", "Download into pockethtdocs") { wordpress() }
    }

    @Composable
    fun SettingsPage() {
        val perf = getSharedPreferences("perf", MODE_PRIVATE)
        var mode by remember { mutableIntStateOf(perf.getInt("mode", 1)) }
        Title("Settings", "")
        SectionLabel("Appearance")
        NavCard("◐", "Theme", palette.name) { detail = "themes" }
        NavCard("●", "Floating bubble", "Tap to turn on or off") {
            if (!Settings.canDrawOverlays(this@MainActivity))
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            else {
                val on = !perf.getBoolean("bubble", false)
                perf.edit().putBoolean("bubble", on).apply()
                if (on) showBubble(applicationContext) else hideBubble(applicationContext)
                Server.log(if (on) "Bubble on" else "Bubble off")
            }
        }
        SectionLabel("System")
        NavCard("▤", "File access", "Allow pockethtdocs") { allowFiles() }
        NavCard("∞", "Background running", "Exempt from battery limits") { allowBackground() }
        NavCard("⚡", "Performance", listOf("Battery saver", "Balanced", "Performance")[mode] + " · tap to change") {
            mode = (mode + 1) % 3; perf.edit().putInt("mode", mode).apply()
        }
        SectionLabel("About")
        NavCard("i", "About", "How PocketServer works") { detail = "about" }
        NavCard("§", "Privacy policy", "What the app accesses") { detail = "privacy" }
        NavCard("↑", "Updates and release notes", "Version ${appVersion(applicationContext)}") { detail = "updates" }
    }

    @Composable
    fun Title(title: String, sub: String) = Column {
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 12.sp)
    }

    @Composable
    fun Item(title: String, sub: String, click: () -> Unit) = NavCard("›", title, sub, click = click)

    @Composable
    fun Projects() {
        Title("Projects", "Folders inside pockethtdocs.")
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
    fun Logs() {
        Title("Logs", "Newest first.")
        val board = androidx.compose.ui.platform.LocalClipboardManager.current
        Row {
            TextButton({ board.setText(androidx.compose.ui.text.AnnotatedString(Server.logs.joinToString("\n"))) }) { Text("Copy") }
            TextButton({ Server.logs.clear() }) { Text("Clear") }
        }
        Server.logs.takeLast(150).asReversed().forEach { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
    }
}
