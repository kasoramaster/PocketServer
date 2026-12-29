package com.noizelabs.pocketserver

import android.content.Intent
import android.net.Uri
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.documentfile.provider.DocumentFile
import java.io.File
import kotlin.concurrent.thread

val Green = Color(0xFF39E87C)
val Ink = Color(0xFF03140B)
val Back = Brush.verticalGradient(listOf(Color(0xFF0B3D24), Color(0xFF020805), Color.Black))
val Go = Brush.horizontalGradient(listOf(Color(0xFF7CFF9B), Color(0xFF00A862)))
val Panel = Brush.linearGradient(listOf(Color(0xFF103A26), Color(0xFF07140D)))

const val SAMPLE = """const http = require('http');
const port = process.env.PORT || 8080;
http.createServer((req, res) => {
  console.log(req.method, req.url);
  res.end('Hello from PocketServer');
}).listen(port, () => console.log('Listening on ' + port));
"""

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        val project = File(filesDir, "project")
        if (!project.exists()) { project.mkdirs(); File(project, "index.js").writeText(SAMPLE) }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Green, onPrimary = Ink, surface = Ink)) { Home() }
        }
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
            require(src.findFile("index.js") != null) { "That folder has no index.js" }
            val temp = File(filesDir, "incoming").apply { deleteRecursively() }
            copy(src, temp)
            val project = File(filesDir, "project")
            project.deleteRecursively(); temp.renameTo(project)
            Server.log("Imported ${src.name}")
        } catch (e: Exception) { Server.log("Import failed: ${e.message}") }
    }

    @Composable
    fun Home() {
        var port by remember { mutableStateOf("8080") }
        val number = port.toIntOrNull()?.takeIf { it in 1024..65535 }
        val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(::import) }
        val notify = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        val list = rememberLazyListState()
        LaunchedEffect(Server.logs.lastOrNull(), Server.logs.size) { if (Server.logs.size > 0) list.scrollToItem(Server.logs.size - 1) }

        Column(Modifier.fillMaxSize().background(Back).safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_logo), null, Modifier.size(64.dp))
                Column {
                    Text("PocketServer", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text(if (Server.running) "Running at http://localhost:$port" else "Stopped",
                        color = if (Server.running) Green else Color.Gray)
                }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(),
                    label = { Text("Port (1024–65535)") }, singleLine = true, enabled = !Server.running,
                    isError = number == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedButton({ folder.launch(null) }, Modifier.fillMaxWidth(), enabled = !Server.running) { Text("Import project folder") }
                Button({
                    val intent = Intent(this@MainActivity, ServerService::class.java)
                    if (Server.running) stopService(intent) else startForegroundService(intent.putExtra("port", number!!))
                }, Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp)).background(Go),
                    enabled = Server.running || number != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Ink)) {
                    Text(if (Server.running) "Stop server" else "Start server", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black).padding(12.dp), list) {
                if (Server.logs.isEmpty()) item { Text("Start the server to see its logs here.", color = Color.Gray) }
                items(Server.logs) { Text(it, color = Green, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }
}
