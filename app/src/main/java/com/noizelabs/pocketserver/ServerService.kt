package com.noizelabs.pocketserver

import android.app.*
import android.content.Intent
import android.os.*
import android.system.Os
import androidx.compose.runtime.*
import java.io.File
import kotlin.concurrent.thread

object Server {
    val running = mutableStateListOf<String>()
    val logs = mutableStateListOf<String>()
    val main = Handler(Looper.getMainLooper())
    fun log(line: String) = main.post { logs.add(line); if (logs.size > 500) logs.removeAt(0) }
}

class ServerService : Service() {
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
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketserver:run").apply { acquire() }

        if (intent == null) listOf("web", "node").forEach {   // restarted by Android
            val port = prefs.getInt(it, 0); if (port > 0) start(it, port)
        } else {
            val name = intent.getStringExtra("name")!!
            val port = intent.getIntExtra("port", 0)
            if (port > 0) start(name, port) else stop(name)
        }
        if (groups.isEmpty()) stopSelf()
        return START_STICKY
    }

    private fun start(name: String, port: Int) {
        if (name in groups) return
        val started = mutableListOf<java.lang.Process>()
        try {
            val native = applicationInfo.nativeLibraryDir
            val libs = File(filesDir, "lib").apply { mkdirs() }
            assets.open("libs.txt").bufferedReader().forEachLine {
                val (soname, packed) = it.split(" ")
                val link = File(libs, soname)
                link.delete(); Os.symlink("$native/$packed", link.path)
            }
            fun run(dir: File, vararg cmd: String) {
                val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true)
                p.environment().putAll(mapOf(
                    "LD_LIBRARY_PATH" to libs.path, "PORT" to "$port", "HOME" to filesDir.path,
                    "TMPDIR" to cacheDir.path, "OPENSSL_CONF" to "/dev/null",
                    "SSL_CERT_DIR" to "/system/etc/security/cacerts"))
                started.add(p.start())
            }
            if (name == "node") run(File(filesDir, "project"), "$native/libnode.so", "index.js")
            else {
                val dir = File(filesDir, "web").apply { mkdirs() }
                val tmp = cacheDir.path
                File(dir, "fpm.conf").writeText("""
                    [global]
                    daemonize = no
                    error_log = $dir/php.log
                    [www]
                    listen = 127.0.0.1:9000
                    pm = static
                    pm.max_children = 2
                    catch_workers_output = yes
                """.trimIndent())
                File(dir, "nginx.conf").writeText("""
                    daemon off; master_process off; pid $dir/nginx.pid; error_log stderr;
                    events { worker_connections 64; }
                    http {
                      types { text/html html; text/css css; application/javascript js; image/png png; image/jpeg jpg; image/svg+xml svg; }
                      default_type application/octet-stream;
                      access_log $dir/access.log;
                      client_body_temp_path $tmp/body; fastcgi_temp_path $tmp/fcgi; proxy_temp_path $tmp/proxy;
                      uwsgi_temp_path $tmp/uwsgi; scgi_temp_path $tmp/scgi;
                      server {
                        listen 127.0.0.1:$port; root $filesDir/www; index index.php index.html;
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
                          fastcgi_param SERVER_PROTOCOL ${'$'}server_protocol;
                        }
                      }
                    }
                """.trimIndent())
                val access = File(dir, "access.log").apply { writeText("") }
                run(dir, "$native/libphpfpm.so", "-n", "-F", "-p", dir.path, "-y", "$dir/fpm.conf",
                    "-d", "opcache.enable=0", "-d", "sys_temp_dir=$tmp", "-d", "session.save_path=$tmp")
                run(dir, "$native/libnginx.so", "-p", dir.path, "-e", "stderr", "-c", "$dir/nginx.conf")
                run(dir, "/system/bin/tail", "-f", access.path)
            }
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
                            if (groups.isEmpty()) stopSelf()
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
        groups.remove(name)?.forEach { it.destroy() }
        Server.running.remove(name)
        prefs.edit().remove(name).apply()
    }

    override fun onDestroy() {
        groups.values.flatten().forEach { it.destroy() }
        groups.clear(); Server.running.clear()
        wake?.release(); wake = null
    }
}
