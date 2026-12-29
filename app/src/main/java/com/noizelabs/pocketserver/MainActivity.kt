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
        seed("project/index.js", "require('http').createServer((q,r)=>{console.log(q.url);r.end('Hello from PocketServer')}).listen(process.env.PORT)\n")
        seed("www/index.php", "<?php echo 'Hello from PHP ' . PHP_VERSION;\n")
        setContent { MaterialTheme(darkColorScheme(primary = Green, onPrimary = Ink, surface = Ink)) { Home() } }
    }

    private fun seed(path: String, text: String) = File(filesDir, path).let {
        if (!it.parentFile!!.exists()) { it.parentFile!!.mkdirs(); it.writeText(text) }
    }

    private fun copy(from: DocumentFile, to: File) {
        to.mkdirs()
        from.listFiles().forEach { f ->
            val out = File(to, f.name ?: return@forEach)
            if (f.isDirectory) copy(f, out)
            else contentResolver.openInputStream(f.uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
        }
    }

    private fun import(uri: Uri) = thread {
        try {
            val src = DocumentFile.fromTreeUri(this, uri)!!
            val target = when {
                src.findFile("index.js") != null -> "project"
                src.findFile("index.php") != null || src.findFile("index.html") != null -> "www"
                else -> error("No index.js, index.php or index.html")
            }
            val temp = File(filesDir, "incoming").apply { deleteRecursively() }
            copy(src, temp)
            File(filesDir, target).deleteRecursively(); temp.renameTo(File(filesDir, target))
            Server.log("Imported ${src.name} into $target")
        } catch (e: Exception) { Server.log("Import failed: ${e.message}") }
    }

    private fun allowBackground() {
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    @Composable
    fun Card(name: String, title: String, port: Int) {
        val on = name in Server.running
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold)
                Text(if (on) "Running at localhost:$port" else "Stopped", color = if (on) Green else Color.Gray, fontSize = 13.sp)
            }
            Button({
                startForegroundService(Intent(this@MainActivity, ServerService::class.java)
                    .putExtra("name", name).putExtra("port", if (on) 0 else port))
            }, Modifier.clip(RoundedCornerShape(24.dp)).background(Go),
                colors = ButtonDefaults.buttonColors(Color.Transparent, Ink)) { Text(if (on) "Stop" else "Start") }
        }
    }

    @Composable
    fun Home() {
        val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(::import) }
        val notify = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        val list = rememberLazyListState()
        LaunchedEffect(Server.logs.lastOrNull(), Server.logs.size) { if (Server.logs.size > 0) list.scrollToItem(Server.logs.size - 1) }
        Column(Modifier.fillMaxSize().background(Back).safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_logo), null, Modifier.size(64.dp))
                Text("PocketServer", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Card("web", "Nginx and PHP", 8080)
            Card("node", "Node.js", 3000)
            OutlinedButton({ folder.launch(null) }, Modifier.fillMaxWidth()) { Text("Import project folder") }
            OutlinedButton({ allowBackground() }, Modifier.fillMaxWidth()) { Text("Allow background running") }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black).padding(12.dp), list) {
                if (Server.logs.isEmpty()) item { Text("Start a server to see its logs here.", color = Color.Gray) }
                items(Server.logs) { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }
}
