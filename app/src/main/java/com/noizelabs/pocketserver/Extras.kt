package com.noizelabs.pocketserver

import android.content.Context
import android.system.Os
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import java.io.File
import kotlin.concurrent.thread

fun caFile(c: Context) = File(c.filesDir, "ca.pem").apply {
    writeText(File("/system/etc/security/cacerts").listFiles().orEmpty().joinToString("\n") {
        it.readText().substringBefore("-----END CERTIFICATE-----") + "-----END CERTIFICATE-----" })
}

fun shell(c: Context, command: String, folder: String) = thread {
    try {
        val dir = File(htdocs(), folder)
        require(!folder.contains("..") && dir.isDirectory) { "No folder $folder" }
        val libs = linkLibs(c)
        val native = c.applicationInfo.nativeLibraryDir
        val bin = File(c.filesDir, "bin").apply { mkdirs() }
        mapOf("node" to "libnode.so", "php" to "libphp.so", "git" to "libgit.so",
            "git-remote-https" to "libgitremote.so", "python" to "libpythonbin.so").forEach { (n, so) ->
            File(bin, n).delete(); Os.symlink("$native/$so", "$bin/$n")
        }
        val npm = File(c.filesDir, "npm")
        if (!File(npm, "bin/npm-cli.js").exists()) java.util.zip.ZipInputStream(c.assets.open("npm.zip")).use { zip ->
            generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach {
                val out = File(npm, it.name); out.parentFile!!.mkdirs()
                out.outputStream().use { o -> zip.copyTo(o) }
            }
        }
        val phar = File(c.filesDir, "composer.phar")
        if (!phar.exists()) c.assets.open("composer.phar").use { i -> phar.outputStream().use { i.copyTo(it) } }
        val ca = caFile(c)
        val script = "npm(){ node $npm/bin/npm-cli.js \"\$@\" --no-bin-links --ignore-scripts; }\n" +
            "composer(){ $native/libphp.so -d curl.cainfo=$ca -d openssl.cafile=$ca $phar \"\$@\" --no-interaction --no-scripts; }\n$command"
        val builder = ProcessBuilder("/system/bin/sh", "-c", script).directory(dir).redirectErrorStream(true)
        builder.environment().putAll(mapOf("PATH" to "$bin:/system/bin", "LD_LIBRARY_PATH" to libs.path,
            "HOME" to c.filesDir.path, "PYTHONHOME" to pythonHome(c).path, "TMPDIR" to c.cacheDir.path, "OPENSSL_CONF" to "/dev/null",
            "SSL_CERT_FILE" to ca.path, "NODE_EXTRA_CA_CERTS" to ca.path, "GIT_SSL_CAINFO" to ca.path,
            "GIT_EXEC_PATH" to bin.path, "GIT_TEMPLATE_DIR" to "", "GIT_CONFIG_COUNT" to "1",
            "GIT_CONFIG_KEY_0" to "safe.directory", "GIT_CONFIG_VALUE_0" to "*"))
        Server.log("$ $command")
        val p = builder.start()
        p.inputStream.bufferedReader().forEachLine { Server.log(it) }
        Server.log("exit ${p.waitFor()}")
    } catch (e: Exception) { Server.log("Command failed: ${e.message}") }
}

@Composable
fun Field(value: String, label: String, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) })

@Composable
fun Terminal(c: Context, git: Boolean) {
    var folder by remember { mutableStateOf("") }
    var command by remember { mutableStateOf(if (git) "git clone https://github.com/user/repo.git" else "ls") }
    Field(folder, "Folder in pockethtdocs") { folder = it }
    Field(command, if (git) "Git command" else "Command (php, node, npm, composer, git)") { command = it }
    Button({ shell(c, command, folder) }) { Text("Run") }
}

@Composable
fun FileManager() {
    var dir by remember { mutableStateOf(htdocs()) }
    var file by remember { mutableStateOf<File?>(null) }
    var text by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    fun attempt(action: () -> Unit) { runCatching(action).onFailure { Server.log("Files: ${it.message}") }; version++ }
    val open = file
    if (open != null) {
        Text(open.name, color = Color.White)
        Field(text, "Contents") { text = it }
        Row {
            TextButton({ attempt { open.writeText(text); file = null } }) { Text("Save") }
            TextButton({ file = null }) { Text("Close") }
            TextButton({ if (confirm) { attempt { open.delete() }; file = null }; confirm = !confirm }) { Text(if (confirm) "Confirm delete" else "Delete") }
        }
        return
    }
    if (dir != htdocs()) TextButton({ dir = dir.parentFile!! }) { Text("Back") }
    key(version) {
        dir.listFiles().orEmpty().sortedBy { it.isFile }.forEach { f ->
            TextButton({
                if (f.isDirectory) dir = f
                else if (f.length() > 100_000) Server.log("Files: too large to edit")
                else attempt { text = f.readText(); file = f; confirm = false }
            }) { Text(if (f.isFile) f.name else "${f.name}/") }
        }
    }
    Field(name, "New name (end with / for a folder)") { name = it }
    TextButton({ attempt {
        require(name.isNotBlank() && !name.contains("..")) { "Invalid name" }
        val f = File(dir, name)
        if (name.endsWith("/")) f.mkdirs() else f.createNewFile()
        name = ""
    } }) { Text("Create") }
}

@Composable
fun Scheduler(c: Context) {
    val prefs = c.getSharedPreferences("jobs", 0)
    var jobs by remember { mutableStateOf(prefs.getString("list", "")!!) }
    Text("One job per line: minutes|folder|command\nRuns only while a server is running.", color = Muted)
    Field(jobs, "Example: 15|mysite|php cron.php") { jobs = it }
    Button({ prefs.edit().putString("list", jobs).apply(); Server.log("Jobs saved") }) { Text("Save jobs") }
}

@Composable
fun NoIp(c: Context) {
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    Text("Updates your hostname's IP. Servers still accept only this phone.", color = Muted)
    Field(host, "Hostname") { host = it.trim() }
    Field(user, "Username or DDNS key") { user = it.trim() }
    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Password (not saved)") },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
    Button({ thread {
        runCatching {
            val url = java.net.URL("https://dynupdate.no-ip.com/nic/update?hostname=" + java.net.URLEncoder.encode(host, "UTF-8"))
            val con = url.openConnection() as java.net.HttpURLConnection
            con.setRequestProperty("Authorization", "Basic " + android.util.Base64.encodeToString("$user:$pass".toByteArray(), 2))
            con.setRequestProperty("User-Agent", "NoizeLabs PocketServer/0.6")
            Server.log("No-IP: " + con.inputStream.bufferedReader().readText())
        }.onFailure { Server.log("No-IP: ${it.message}") }
    } }) { Text("Update now") }
}

@Composable
fun Mail(c: Context) {
    val file = File(c.filesDir, "mail.json")
    val old = remember { runCatching { org.json.JSONObject(file.readText()) }.getOrDefault(org.json.JSONObject()) }
    var values by remember { mutableStateOf(listOf("host", "port", "user", "pass", "from").associateWith { old.optString(it) }) }
    Text("Leave host empty for the built-in sender. Copies go to pockethtdocs/outbox.", color = Muted)
    listOf("host" to "SMTP host", "port" to "Port (587 or 465)", "user" to "Username", "pass" to "App password", "from" to "From address").forEach { (key, label) ->
        OutlinedTextField(values[key]!!, { values = values + (key to it.trim()) }, Modifier.fillMaxWidth(), label = { Text(label) },
            visualTransformation = if (key == "pass") androidx.compose.ui.text.input.PasswordVisualTransformation()
                else androidx.compose.ui.text.input.VisualTransformation.None)
    }
    Button({ file.writeText(org.json.JSONObject(values).toString()); Server.log("Mail settings saved") }) { Text("Save") }
}
