package com.noizelabs.pocketserver

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

private fun job(action: () -> String) = thread {
    val message = runCatching(action).getOrElse { "Failed: ${it.message}" }
    Server.log(message)
}

@Composable
fun ControlPanel(c: Context) {
    var db by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val backups = File(backupDir(), "projects")
    Text("Control panel", color = Color.White)
    Text("Results appear in Logs.", color = Muted)
    SectionLabel("New database and user")
    Field(db, "Database name") { db = it.trim() }
    Field(user, "User name") { user = it.trim() }
    Field(pass, "Password (8+ characters)") { pass = it }
    val word = Regex("[A-Za-z0-9_]{1,32}")
    Button({ job {
        val sql = "CREATE DATABASE IF NOT EXISTS `$db`; CREATE USER '$user'@'localhost' IDENTIFIED BY '$pass'; " +
            "GRANT ALL ON `$db`.* TO '$user'@'localhost';"
        val p = dbProcess(c, "cli", listOf("--no-defaults", "--socket=${c.filesDir}/mysql.sock", "-uroot", "-e", sql))
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (p.waitFor() == 0) "Created database $db and user $user" else "Failed: $out"
    } }, enabled = "mariadb" in Server.running && db.matches(word) && user.matches(word) && pass.length >= 8 && pass.none { it == '\'' || it == '\\' }) {
        Text("Create")
    }
    SectionLabel("Projects and disk usage")
    htdocs().listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
        var size by remember(dir.path) { mutableStateOf("…") }
        LaunchedEffect(dir.path) {
            thread { val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }; Server.main.post { size = "${bytes / 1024} KB" } }
        }
        Row {
            Text("${dir.name} · $size", Modifier.weight(1f), color = Color.White)
            TextButton({ job {
                backups.mkdirs()
                val file = File(backups, "${dir.name}-${System.currentTimeMillis()}.zip")
                ZipOutputStream(file.outputStream()).use { zip ->
                    dir.walkTopDown().filter { it.isFile }.forEach { f ->
                        zip.putNextEntry(ZipEntry(f.relativeTo(dir.parentFile!!).invariantSeparatorsPath))
                        f.inputStream().use { it.copyTo(zip) }
                    }
                }
                "Saved ${file.name}"
            } }) { Text("Back up") }
        }
    }
    SectionLabel("Restore a project")
    var chosen by remember { mutableStateOf<File?>(null) }
    backups.listFiles { f -> f.extension == "zip" }.orEmpty().sortedByDescending { it.lastModified() }.forEach { f ->
        TextButton({ chosen = f }) { Text(f.name) }
    }
    chosen?.let { f ->
        AlertDialog(onDismissRequest = { chosen = null }, title = { Text("Restore ${f.name}?") },
            text = { Text("Files with the same name will be replaced.") },
            confirmButton = { TextButton({ chosen = null; job { unzip(f.inputStream(), htdocs()); "Restored ${f.name}" } }) { Text("Restore") } },
            dismissButton = { TextButton({ chosen = null }) { Text("Cancel") } })
    }
}
