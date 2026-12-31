package com.noizelabs.pocketserver

import android.app.*
import android.content.Intent
import android.os.*
import android.system.Os
import androidx.compose.runtime.*
import java.io.File
import kotlin.concurrent.thread

val WEB = listOf("nginx", "apache", "lighttpd")
fun htdocs() = File(Environment.getExternalStorageDirectory(), "pockethtdocs")

object Server {
    val running = mutableStateListOf<String>()
    val logs = mutableStateListOf<String>()
    val main = Handler(Looper.getMainLooper())
    fun log(line: String) = main.post { logs.add(line); if (logs.size > 500) logs.removeAt(0) }
}

fun linkLibs(c: android.content.Context): File {
    val libs = File(c.filesDir, "lib")
    c.assets.open("libs.txt").bufferedReader().forEachLine {
        val (soname, packed) = it.split(" ")
        val link = File(libs, soname)
        link.parentFile!!.mkdirs(); if (runCatching { Os.readlink(link.path) }.getOrNull() == c.applicationInfo.nativeLibraryDir + "/" + packed) return@forEachLine; link.delete()
        Os.symlink("${c.applicationInfo.nativeLibraryDir}/$packed", link.path)
    }
    return libs
}

fun tool(c: android.content.Context, command: String, folder: String) = thread {
    val words = command.trim().split(Regex("\\s+"))
    val name = words[0]
    val args = words.drop(1).toTypedArray()
    try {
        require(name == "npm" || name == "composer") { "Start with npm or composer" }
        require(Regex("[\\w-]*").matches(folder)) { "Invalid folder name" }
        val dir = File(htdocs(), folder)
        require(dir.isDirectory) { "No folder $folder in pockethtdocs" }
        val native = c.applicationInfo.nativeLibraryDir
        val libs = linkLibs(c)
        val ca = File(c.filesDir, "ca.pem")
        ca.writeText(File("/system/etc/security/cacerts").listFiles().orEmpty().joinToString("\n") {
            it.readText().substringBefore("-----END CERTIFICATE-----") + "-----END CERTIFICATE-----" })
        val cmd = if (name == "npm") {
            val npm = File(c.filesDir, "npm")
            if (!File(npm, "bin/npm-cli.js").exists()) java.util.zip.ZipInputStream(c.assets.open("npm.zip")).use { zip ->
                generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach {
                    val out = File(npm, it.name); out.parentFile!!.mkdirs()
                    out.outputStream().use { o -> zip.copyTo(o) }
                }
            }
            listOf("$native/libnode.so", "$npm/bin/npm-cli.js", *args, "--no-bin-links", "--ignore-scripts")
        } else {
            val phar = File(c.filesDir, "composer.phar")
            c.assets.open("composer.phar").use { i -> phar.outputStream().use { i.copyTo(it) } }
            listOf("$native/libphp.so", "-n", "-d", "curl.cainfo=$ca", "-d", "openssl.cafile=$ca",
                "-d", "sys_temp_dir=${c.cacheDir}", phar.path, *args, "--no-interaction", "--no-scripts")
        }
        val builder = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true)
        builder.environment().putAll(mapOf("LD_LIBRARY_PATH" to libs.path, "HOME" to c.filesDir.path,
            "TMPDIR" to c.cacheDir.path, "OPENSSL_CONF" to "/dev/null",
            "SSL_CERT_FILE" to ca.path, "NODE_EXTRA_CA_CERTS" to ca.path))
        Server.log("> $command")
        val process = builder.start()
        process.inputStream.bufferedReader().forEachLine { Server.log("$name: $it") }
        Server.log("$name: finished with code ${process.waitFor()}")
    } catch (e: Exception) { Server.log("$name: ${e.message}") }
}

fun dbPassword(c: android.content.Context): String {
    val prefs = c.getSharedPreferences("db", 0)
    return prefs.getString("pw", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").take(20)
        .also { prefs.edit().putString("pw", it).apply() }
}

class ServerService : Service() {
    private var preparing = false
    private var pending = 0
    private val restarts = mutableMapOf<String, Int>()
    private var ftp: org.apache.ftpserver.FtpServer? = null
    private fun mode() = getSharedPreferences("perf", 0).getInt("mode", 1)

    private fun wanted() = getSharedPreferences("wanted", MODE_PRIVATE)
    private fun idle() = groups.isEmpty() && !preparing && pending == 0 && !(wanted().all.isNotEmpty() &&
        getSharedPreferences("jobs", 0).getBoolean("on", true) && jobs(this).any { it.getString("action") == "keep" && it.getBoolean("active") })

    private val ticker = object : Runnable {
        override fun run() {
            Server.main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 200)
            val prefs = getSharedPreferences("jobs", 0)
            if (!prefs.getBoolean("on", true)) return
            val now = java.util.Calendar.getInstance()
            jobs(this@ServerService).forEach { job ->
                if (!job.getBoolean("active") || !runCatching { due(job.getString("cron"), now) }.getOrDefault(false)) return@forEach
                val logging = prefs.getBoolean("log", true)
                val action = job.getString("action")
                if (logging) jobLog(applicationContext, "ran: $action ${job.getString("command")}")
                when (action) {
                    "keep" -> wanted().all.forEach { (n, port) -> if (n !in groups) start(n, port as Int) }
                    "restart" -> groups.keys.filter { it != "php" }.forEach { n ->
                        val port = this@ServerService.prefs.getInt(n, 0)
                        stop(n); Server.main.postDelayed({ start(n, port) }, 2000)
                    }
                    else -> shell(applicationContext, job.getString("command"), "") { line ->
                        Server.log(line)
                        if (logging && job.getBoolean("output")) jobLog(applicationContext, line)
                    }
                }
            }
        }
    }

    override fun onCreate() { super.onCreate(); Server.main.postDelayed(ticker, 60_000 - System.currentTimeMillis() % 60_000) }

    private fun dbArgs() = listOf("--defaults-file=${dbConfig(this)}", "--datadir=${dbData(this)}",
        "--lc-messages-dir=$filesDir/mariadb${dbId(this)}", "--character-sets-dir=$filesDir/mariadb${dbId(this)}/charsets",
        "--tmpdir=$cacheDir", "--innodb-flush-method=fsync")

    private fun prepareDb(port: Int) {
        preparing = true
        Server.log("mariadb: creating database, first run only")
        thread {
            val data = dbData(this)
            try {
                val share = File(filesDir, "mariadb${dbId(this)}")
                java.util.zip.ZipInputStream(assets.open(if (dbId(this) == "") "mariadb.zip" else "my${dbId(this)}.zip")).use { zip ->
                    generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach {
                        val out = File(share, it.name); out.parentFile!!.mkdirs()
                        out.outputStream().use { o -> zip.copyTo(o) }
                    }
                }
                data.deleteRecursively(); data.mkdirs()
                val sql = "create database if not exists mysql;\nuse mysql;\nSET @auth_root_socket=NULL;\n" +
                    listOf("system_tables", "performance_tables", "system_tables_data").joinToString("\n") { n ->
                        (File(share, "mariadb_$n.sql").takeIf { it.exists() } ?: File(share, "mysql_$n.sql")).readText() }
                val builder = dbProcess(this, "d", dbArgs() + "--bootstrap").redirectErrorStream(true)
                val p = builder.start()
                thread { runCatching { p.outputStream.bufferedWriter().use { it.write(sql) } } }
                p.inputStream.bufferedReader().forEachLine { Server.log("mariadb: $it") }
                check(p.waitFor() == 0) { "setup failed" }
                File(data, "ready").writeText("1")
            } catch (e: Exception) { Server.log("mariadb: ${e.message}") }
            Server.main.post {
                preparing = false
                if (File(data, "ready").exists()) start("mariadb", port)
                if (idle()) stopSelf()
            }
        }
    }
    private val groups = mutableMapOf<String, List<java.lang.Process>>()
    private var wake: PowerManager.WakeLock? = null
    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("server", "Server", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "server").setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("PocketServer is running").setContentIntent(open).build())
        if (wake == null && mode() > 0) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketserver:run").apply { acquire() }

        showBubble(this)
        if (intent == null) listOf("mariadb", "nginx", "apache", "lighttpd", "node", "python", "redis", "ftp").forEach {   // restarted by Android
            val port = prefs.getInt(it, 0); if (port > 0) start(it, port)
        } else {
            val name = intent.getStringExtra("name")!!
            val port = intent.getIntExtra("port", 0)
            if (port > 0) { restarts.remove(name); wanted().edit().putInt(name, port).apply(); start(name, port) }
            else { wanted().edit().remove(name).apply(); stop(name) }
        }
        if (idle()) stopSelf()
        return START_STICKY
    }

    private fun start(name: String, port: Int) {
        if (name in groups) return
        if (name == "python" && !File(filesDir, "python/ready2").exists()) {
            if (!preparing) {
                preparing = true
                Server.log("python: unpacking, first run only")
                thread {
                    val ok = runCatching { pythonHome(this) }.onFailure { Server.log("python: ${it.message}") }.isSuccess
                    Server.main.post { preparing = false; if (ok) start("python", port); if (idle()) stopSelf() }
                }
            }
            return
        }
        if (name == "ftp") {
            try {
                ftp = startFtp(this, port); groups[name] = emptyList(); Server.running.add(name)
                prefs.edit().putInt(name, port).apply(); Server.log("ftp: listening on port $port")
            } catch (e: Exception) { Server.log("ftp: couldn't start: ${e.message}") }
            return
        }
        if (name == "mariadb" && !File(dbData(this), "ready").exists()) {
            if (!preparing) prepareDb(port)
            return
        }
        if (name in WEB) start("php", 9000)
        val started = mutableListOf<java.lang.Process>()
        try {
            val native = applicationInfo.nativeLibraryDir
            val libs = linkLibs(this)
            fun run(dir: File, vararg cmd: String) {
                val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true)
                p.environment().putAll(mapOf(
                    "LD_LIBRARY_PATH" to libs.path, "PORT" to "$port", "HOME" to filesDir.path, "PYTHONHOME" to "$filesDir/python",
                    "TMPDIR" to cacheDir.path, "OPENSSL_CONF" to "/dev/null",
                    "SSL_CERT_DIR" to "/system/etc/security/cacerts"))
                started.add(p.start())
            }
            val root = htdocs().apply { mkdirs() }.path
            val dir = File(filesDir, "run/$name").apply { mkdirs() }
            val tmp = cacheDir.path
            val log = File(dir, "server.log").apply { writeText("") }
            fun conf(text: String) = File(dir, "server.conf").apply { writeText(text.trimIndent()) }.path
            when (name) {
                "redis" -> {
                    val pw = redisPassword(this)
                    val auth = if (pw.isEmpty()) emptyArray() else arrayOf("--requirepass", pw)
                    run(dir, "$native/libredis.so", redisConfig(this).path, "--port", "$port", "--bind", "127.0.0.1",
                        "--dir", dir.path, "--logfile", log.path, "--ignore-warnings", "ARM64-COW-BUG", *auth)
                }
                "python" -> {
                    
                    val app = File(root, "python")
                    val entry = listOf("main.py", "app.py").firstOrNull { File(app, it).exists() }
                    val args = if (entry != null) arrayOf("-u", entry)
                        else arrayOf("-u", "-m", "http.server", "$port", "--bind", "127.0.0.1", "--directory", root)
                    run(if (app.isDirectory) app else dir, "$native/libpythonbin.so", *args)
                }
                "mariadb" -> {
                    val pw = dbPassword(this)
                    val init = File(dir, "init.sql")
                    init.writeText(listOf("localhost", "127.0.0.1").joinToString("") {
                        "CREATE USER IF NOT EXISTS 'admin'@'$it' IDENTIFIED BY '$pw';\nGRANT ALL ON *.* TO 'admin'@'$it' WITH GRANT OPTION;\n" } +
                        "CREATE USER IF NOT EXISTS 'root'@'localhost';\nALTER USER 'root'@'localhost' IDENTIFIED BY '';\nGRANT ALL ON *.* TO 'root'@'localhost' WITH GRANT OPTION;\n")
                    val web = File(htdocs(), "adminer").apply { mkdirs() }
                    assets.open("adminer.php").use { i -> File(web, "index.php").outputStream().use { i.copyTo(it) } }
                    started.add(dbProcess(this, "d", dbArgs() + listOf("--port=$port", "--bind-address=127.0.0.1",
                        "--skip-name-resolve", "--socket=$filesDir/mysql.sock", "--init-file=$init", "--log-error=$log")).redirectErrorStream(true).start())
                }
                "node" -> {
                    val router = File(dir, "router.js")
                    assets.open("router.js").use { i -> router.outputStream().use { i.copyTo(it) } }
                    run(dir, "$native/libnode.so", router.path, root)
                }
                "php" -> run(dir.also { assets.open("sendmail.php").use { i -> File(filesDir, "sendmail.php").outputStream().use { i.copyTo(it) } } }, "$native/${phpFpm(this)}", "-c", phpIni(this).path, "-F", "-p", dir.path, "-y",
                    conf("""
                        [global]
                        error_log = $log
                        [www]
                        listen = 127.0.0.1:9000
                        pm = static
                        pm.max_children = ${listOf(1, 2, 4)[mode()]}
                        catch_workers_output = yes
                        clear_env = no
                    """), "-d", "mysqli.default_socket=$filesDir/mysql.sock", "-d", "pdo_mysql.default_socket=$filesDir/mysql.sock", "-d", "sendmail_path=\"$native/libphp.so -n -d openssl.cafile=${caFile(this)} $filesDir/sendmail.php\"", *(if (File(native, "libphpredis.so").exists() && phpFpm(this) == "libphpfpm.so") arrayOf("-d", "extension=\"$native/libphpredis.so\"") else emptyArray()), "-d", "log_errors=On", "-d", "error_log=$log", "-d", "opcache.enable=0", "-d", "sys_temp_dir=$tmp", "-d", "session.save_path=$tmp")
                "nginx" -> run(dir, "$native/libnginx.so", "-p", dir.path, "-e", "stderr", "-c", conf("""
                    daemon off; master_process off; pid $dir/pid; error_log stderr;
                    events { worker_connections 64; }
                    http {
                      types { text/html html; text/css css; application/javascript js; image/png png; image/jpeg jpg; image/svg+xml svg; }
                      access_log $log;
                      client_body_temp_path $tmp/body; fastcgi_temp_path $tmp/fcgi; proxy_temp_path $tmp/proxy;
                      uwsgi_temp_path $tmp/uwsgi; scgi_temp_path $tmp/scgi;
                      server {
                        listen 127.0.0.1:$port; root $root; index index.php index.html;
                        ${nginxRules(File(root))}
                        location ~ \.php${'$'} {
                          try_files ${'$'}uri =404;
                          fastcgi_pass 127.0.0.1:9000;
                          fastcgi_param SCRIPT_FILENAME ${'$'}document_root${'$'}fastcgi_script_name;
                          fastcgi_param SCRIPT_NAME ${'$'}fastcgi_script_name;
                          fastcgi_param REQUEST_METHOD ${'$'}request_method;
                          fastcgi_param REQUEST_URI ${'$'}request_uri;
                          fastcgi_param QUERY_STRING ${'$'}query_string;
                          fastcgi_param CONTENT_TYPE ${'$'}content_type;
                          fastcgi_param CONTENT_LENGTH ${'$'}content_length;
                          fastcgi_param HTTP_COOKIE ${'$'}http_cookie;
                        }
                      }
                    }
                """))
                "apache" -> {
                    val mods = listOf("mpm_prefork", "mpm_worker", "mpm_event", "unixd", "authz_core", "mime", "dir", "log_config", "proxy", "proxy_fcgi", "rewrite", "headers", "expires", "filter", "deflate", "env", "setenvif", "alias", "autoindex", "negotiation", "authz_host", "authz_user", "authn_core", "authn_file", "auth_basic", "access_compat")
                        .filter { File(libs, "apache/mod_$it.so").exists() }
                    val mpm = mods.firstOrNull { it.startsWith("mpm") }
                    val load = mods.filter { !it.startsWith("mpm") || it == mpm }
                        .joinToString("\n") { "LoadModule ${it}_module $libs/apache/mod_$it.so" }
                    run(dir, "$native/libhttpd.so", "-X", "-d", dir.path, "-f", conf(listOf(load,
                        "ServerName 127.0.0.1", "Listen 127.0.0.1:$port", "PidFile $dir/pid",
                        "DefaultRuntimeDir $dir", "Mutex file:$dir default", "ErrorLog $log",
                        "DocumentRoot $root", "DirectoryIndex index.php index.html",
                        "TypesConfig /dev/null", "AddType text/html .html", "AddType text/css .css",
                        "AddType application/javascript .js",
                        "<Directory $root>", "Require all granted", "AllowOverride All", "Options FollowSymLinks", "</Directory>",
                        "<FilesMatch \"\\.php$\">", "SetHandler proxy:fcgi://127.0.0.1:9000", "</FilesMatch>").joinToString("\n")))
                }
                "lighttpd" -> run(dir, "$native/liblighttpd.so", "-D", "-m", "$libs/lighttpd", "-f", conf("""
                    server.modules = ("mod_indexfile", "mod_access", "mod_rewrite", "mod_fastcgi", "mod_staticfile")
                    server.document-root = "$root"
                    server.bind = "127.0.0.1"
                    server.port = $port
                    server.errorlog = "$log"
                    server.upload-dirs = ("$tmp")
                    index-file.names = ("index.php", "index.html")
                    mimetype.assign = (".html" => "text/html", ".css" => "text/css", ".js" => "application/javascript")
                    fastcgi.server = (".php" => (("host" => "127.0.0.1", "port" => 9000)))
                    ${lighttpdRules(File(root))}
                """))
            }
            if (name.startsWith("app:")) {
                val app = appConfig(this, name)
                val builder = shellProcess(this, "exec " + app.getString("command"), name.removePrefix("app:"))
                builder.environment()["PORT"] = "$port"
                started.add(builder.start())
            }
            run(dir, "/system/bin/tail", "-f", log.path)
            groups[name] = started
            Server.running.add(name)
            prefs.edit().putInt(name, port).apply()
            Server.log("$name: starting on port $port")
            started.forEach { p ->
                thread {
                    runCatching { p.inputStream.bufferedReader().forEachLine { Server.log("$name: $it") } }
                    val code = p.waitFor()
                    Server.main.post {
                        if (groups[name] === started) {
                            Server.log("$name: a process exited with code $code"); stop(name)
                            val tries = restarts.getOrDefault(name, 0)
                            if (name.startsWith("app:") && appConfig(this, name).optBoolean("restart") && tries < 5) {
                                restarts[name] = tries + 1; pending++
                                Server.main.postDelayed({ pending--; if (wanted().contains(name)) start(name, port); if (idle()) stopSelf() }, 3000)
                            }
                            if (idle()) stopSelf()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            started.forEach { it.destroy() }
            Server.log("$name: couldn't start: ${e.message}")
        }
    }

    private fun stop(name: String) {
        if (name == "ftp") { ftp?.stop(); ftp = null }
        groups.remove(name)?.forEach { it.destroy() }
        Server.running.remove(name)
        prefs.edit().remove(name).apply()
        if (name in WEB && WEB.none { it in groups }) stop("php")
    }

    override fun onDestroy() {
        ftp?.stop()
        hideBubble(this)
        Server.main.removeCallbacks(ticker)
        groups.values.flatten().forEach { it.destroy() }
        groups.clear(); Server.running.clear()
        wake?.release(); wake = null
    }
}
