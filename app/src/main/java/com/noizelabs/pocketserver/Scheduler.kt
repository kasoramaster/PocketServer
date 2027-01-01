@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.noizelabs.pocketserver

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

fun jobs(c: Context): List<JSONObject> {
    val a = JSONArray(c.getSharedPreferences("jobs", 0).getString("json", "[]"))
    return List(a.length()) { a.getJSONObject(it) }
}
private fun save(c: Context, list: List<JSONObject>) =
    c.getSharedPreferences("jobs", 0).edit().putString("json", JSONArray(list).toString()).apply()

fun jobLog(c: Context, line: String) {
    val f = File(c.filesDir, "scheduler.log")
    if (f.length() > 200_000) f.delete()
    f.appendText("${java.util.Date()} $line\n")
}

private fun field(text: String, value: Int, min: Int, max: Int, names: List<String> = emptyList()): Boolean {
    fun number(s: String) = names.indexOf(s.uppercase()).let { if (it >= 0) it + min else s.toInt() }
        .also { require(it in min..max) }
    var hit = false
    text.split(",").forEach { part ->
        val bits = part.split("/")
        val step = bits.getOrNull(1)?.toInt() ?: 1
        require(step > 0 && bits.size <= 2)
        val range = bits[0].split("-")
        val from = if (bits[0] == "*" || bits[0] == "?") min else number(range[0])
        val to = if (range.size == 2) number(range[1]) else if (from == min && bits[0] in listOf("*", "?") || bits.size == 2) max else from
        if (value in from..to && (value - from) % step == 0) hit = true
    }
    return hit
}

// Quartz style: second minute hour day month weekday [year]. Seconds are ignored.
fun due(cron: String, t: Calendar): Boolean {
    val f = cron.trim().split(Regex("\\s+"))
    require(f.size in 6..7)
    field(f[0], 0, 0, 59)
    return listOf(
        field(f[1], t.get(Calendar.MINUTE), 0, 59),
        field(f[2], t.get(Calendar.HOUR_OF_DAY), 0, 23),
        field(f[3], t.get(Calendar.DAY_OF_MONTH), 1, 31),
        field(f[4], t.get(Calendar.MONTH) + 1, 1, 12, "JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC".split(" ")),
        field(f[5], t.get(Calendar.DAY_OF_WEEK), 1, 7, "SUN MON TUE WED THU FRI SAT".split(" ")),
        field(f.getOrElse(6) { "*" }, t.get(Calendar.YEAR), 1970, 2099)
    ).all { it }
}

@Composable
private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White); Switch(on, change)
    }

@Composable
fun Browser(ext: String, pick: (File?) -> Unit) {
    val top = Environment.getExternalStorageDirectory()
    var dir by remember { mutableStateOf(top) }
    Text(dir.path, color = Muted)
    Row {
        TextButton({ pick(null) }) { Text("Cancel") }
        if (ext == "") TextButton({ pick(dir) }) { Text("Use this folder") }
        if (dir != top) TextButton({ dir = dir.parentFile!! }) { Text("Up") }
    }
    dir.listFiles().orEmpty().filter { it.isDirectory || (ext != "" && it.extension == ext) }.sortedWith(compareBy({ it.isFile }, { it.name }))
        .forEach { f -> TextButton({ if (f.isDirectory) dir = f else pick(f) }) { Text(if (f.isDirectory) "${f.name}/" else f.name) } }
}

@Composable
fun Scheduler(c: Context) {
    val prefs = c.getSharedPreferences("jobs", 0)
    var list by remember { mutableStateOf(jobs(c)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("on", true)) }
    var logging by remember { mutableStateOf(prefs.getBoolean("log", true)) }
    var adding by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf(false) }
    var cron by remember { mutableStateOf("0 */1 * * * ? *") }
    var action by remember { mutableStateOf("command") }
    var command by remember { mutableStateOf("") }
    var output by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun valid() = runCatching { due(cron, Calendar.getInstance()) }.isSuccess
    fun update(new: List<JSONObject>) { list = new; save(c, new) }
    var editing by remember { mutableIntStateOf(-1) }
    var newCron by remember { mutableStateOf("") }
    var newCommand by remember { mutableStateOf("") }
    list.getOrNull(editing)?.let { job ->
        val isCommand = job.getString("action") == "command"
        val ok = runCatching { due(newCron, Calendar.getInstance()) }.isSuccess && (!isCommand || newCommand.isNotBlank())
        AlertDialog(onDismissRequest = { editing = -1 }, title = { Text("Edit job ${editing + 1}") },
            text = { Column { Field(newCron, "Cron expression") { newCron = it }; if (isCommand) Field(newCommand, "Command") { newCommand = it } } },
            confirmButton = { TextButton({
                update(list.mapIndexed { n, j -> if (n == editing) JSONObject(j.toString()).put("cron", newCron).put("command", newCommand) else j })
                editing = -1
            }, enabled = ok) { Text("Save") } },
            dismissButton = { TextButton({ editing = -1 }) { Text("Cancel") } })
    }

    if (browse != "") {
        Browser(browse) { f ->
            if (f != null) command = (if (browse == "php") "php " else "sh ") + "'" + f.path.replace("'", "'\\''") + "'"
            browse = ""
        }
    } else if (adding) {
        Text("Add job", color = Color.White)
        Field(cron, "Cron expression") { cron = it; message = "" }
        Button({ message = if (valid()) "Expression is valid" else "Invalid expression" }) { Text("Check expression") }
        Text(message, color = Green)
        listOf("restart" to "Restart servers", "keep" to "Keep servers always up", "command" to "Execute console command").forEach { (key, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(action == key, { action = key }); Text(label, color = Color.White)
            }
        }
        if (action == "command") {
            Field(command, "Command or path to script") { command = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ browse = "sh" }) { Text("Console script") }
                Button({ browse = "php" }) { Text("PHP script") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(output, { output = it }); Text("Save job output to log", color = Color.White)
            }
        }
        Row {
            TextButton({ adding = false }) { Text("Cancel") }
            Button({
                update(list + JSONObject().put("cron", cron).put("action", action).put("command", command).put("output", output).put("active", true))
                adding = false
            }, enabled = valid() && (action != "command" || command.isNotBlank())) { Text("Save job") }
        }
    } else if (viewing) {
        TextButton({ viewing = false }) { Text("Back") }
        val log = File(c.filesDir, "scheduler.log")
        Text(if (log.exists()) log.readLines().takeLast(200).joinToString("\n") else "Log is empty", color = Green)
    } else {
        Toggle("Enable scheduler", enabled) { enabled = it; prefs.edit().putBoolean("on", it).apply() }
        Toggle("Enable logging", logging) { logging = it; prefs.edit().putBoolean("log", it).apply() }
        Button({ viewing = true }) { Text("Open log file") }
        Text("Jobs: ${list.size}   Active jobs: ${list.count { it.getBoolean("active") }}", color = Color.White)
        Text("Jobs run while a server is running.", color = Muted)
        list.forEachIndexed { i, job ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val what = job.getString("action").let { if (it == "command") job.getString("command") else "$it servers" }
                Text("id ${i + 1}: ${job.getString("cron")} --- $what", Modifier.weight(1f).combinedClickable(onClick = {}, onLongClick = {
                    editing = i; newCron = job.getString("cron"); newCommand = job.getString("command")
                }), color = Color.White, maxLines = 2)
                Checkbox(job.getBoolean("active"), { on -> update(list.mapIndexed { n, j -> if (n == i) JSONObject(j.toString()).put("active", on) else j }) })
                TextButton({ update(list.filterIndexed { n, _ -> n != i }) }) { Text("✕") }
            }
        }
        Button({ adding = true }) { Text("+ Add job") }
    }
}
