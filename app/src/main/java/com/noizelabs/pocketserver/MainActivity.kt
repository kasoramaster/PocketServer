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

val Green = Color(0xFF39E87C)
val Ink = Color(0xFF03140B)
val Back = Brush.verticalGradient(listOf(Color(0xFF0B3D24), Color(0xFF020805), Color.Black))
val Go = Brush.horizontalGradient(listOf(Color(0xFF7CFF9B), Color(0xFF00A862)))
val Panel = Brush.linearGradient(listOf(Color(0xFF103A26), Color(0xFF07140D)))

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContent { MaterialTheme(darkColorScheme(primary = Green, onPrimary = Ink, surface = Ink)) { Home() } }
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

    @Composable
    fun Card(name: String, title: String, default: Int) {
        val on = name in Server.running
        val prefs = getSharedPreferences("ports", MODE_PRIVATE)
        var text by remember { mutableStateOf(prefs.getInt(name, default).toString()) }
        val port = text.toIntOrNull()?.takeIf { it in 1024..65535 && it != 9000 }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold)
                Text(if (on) "Running" else "Stopped", color = if (on) Green else Color.Gray, fontSize = 13.sp)
            }
            OutlinedTextField(text, { text = it.filter(Char::isDigit).take(5) }, Modifier.width(100.dp),
                label = { Text("Port") }, singleLine = true, enabled = !on, isError = port == null)
            Button({
                if (!on && !canUseFiles()) { Server.log("Allow file access first"); allowFiles(); return@Button }
                if (!on) prefs.edit().putInt(name, port!!).apply()
                startForegroundService(Intent(this@MainActivity, ServerService::class.java)
                    .putExtra("name", name).putExtra("port", if (on) 0 else port!!))
            }, Modifier.clip(RoundedCornerShape(24.dp)).background(Go), enabled = on || port != null,
                colors = ButtonDefaults.buttonColors(Color.Transparent, Ink)) { Text(if (on) "Stop" else "Start") }
        }
    }

    @Composable
    fun Home() {
        val notify = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        LazyColumn(Modifier.fillMaxSize().background(Back).safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_logo), null, Modifier.size(56.dp))
                    Text("PocketServer", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
            }
            item { OutlinedButton({ allowFiles() }, Modifier.fillMaxWidth()) { Text("Allow file access (pockethtdocs)") } }
            item { OutlinedButton({ allowBackground() }, Modifier.fillMaxWidth()) { Text("Allow background running") } }
            item { Card("mariadb", "MariaDB", 3306) }
            item {
                val board = androidx.compose.ui.platform.LocalClipboardManager.current
                TextButton({ board.setText(androidx.compose.ui.text.AnnotatedString(dbPassword(applicationContext))) }) { Text("Copy database password (user: admin)") }
            }
            item { Card("nginx", "Nginx + PHP", 8080) }
            item { Card("apache", "Apache + PHP", 8081) }
            item { Card("lighttpd", "lighttpd + PHP", 8082) }
            item { Card("node", "Node.js", 3000) }
            item {
                var folder by remember { mutableStateOf("") }
                var command by remember { mutableStateOf("composer install") }
                Column {
                    OutlinedTextField(folder, { folder = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Project folder (blank = pockethtdocs)") }, singleLine = true)
                    OutlinedTextField(command, { command = it }, Modifier.fillMaxWidth(), label = { Text("npm or composer command") }, singleLine = true)
                    OutlinedButton({ tool(applicationContext, command, folder) }, Modifier.fillMaxWidth()) { Text("Run command") }
                }
            }
            item {
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Logs, newest first", Modifier.weight(1f), color = Color.White)
                    TextButton({ clipboard.setText(androidx.compose.ui.text.AnnotatedString(Server.logs.joinToString("\n"))) }) { Text("Copy") }
                    TextButton({ Server.logs.clear() }) { Text("Clear") }
                }
            }
            items(Server.logs.asReversed()) { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
    }
}
