package com.noizelabs.pocketserver

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.concurrent.thread

@Composable
fun SqlRunner(c: Context) {
    var database by remember { mutableStateOf("") }
    var sql by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf(false) }
    if (browse) {
        Browser("sql") { f ->
            if (f != null) {
                if (f.length() < 500_000) sql = f.readText() else result = "File is too large to load here"
            }
            browse = false
        }
        return
    }
    Field(database, "Database name") { database = it.trim() }
    TextButton({ browse = true }) { Text("Load .sql file") }
    Field(sql, "SQL") { sql = it }
    Button({
        running = true; result = "Running…"
        thread {
            val text = try {
                val args = listOf("--no-defaults", "--socket=${c.filesDir}/mysql.sock", "-uroot",
                    "--default-character-set=utf8mb4", "--table") + if (database.isEmpty()) emptyList() else listOf(database)
                val input = File(c.cacheDir, "query.sql").apply { writeText(sql) }
                val p = dbProcess(c, "cli", args).redirectInput(input).redirectErrorStream(true).start()
                val output = p.inputStream.bufferedReader().readText()
                if (p.waitFor() == 0) "Done\n$output" else "Failed\n$output"
            } catch (e: Exception) { "Failed: ${e.message}" }
            Server.main.post { result = text.take(20_000); running = false }
        }
    }, enabled = !running && sql.isNotBlank() && "mariadb" in Server.running) { Text("Run SQL") }
    Text(result, color = Green, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
}
