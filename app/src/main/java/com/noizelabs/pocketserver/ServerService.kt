package com.noizelabs.pocketserver

import android.app.*
import android.content.Intent
import android.os.*
import android.system.Os
import androidx.compose.runtime.*
import java.io.File
import kotlin.concurrent.thread

object Server {
    var running by mutableStateOf(false)
    val logs = mutableStateListOf<String>()
    private val main = Handler(Looper.getMainLooper())
    fun log(line: String) = main.post { logs.add(line); if (logs.size > 500) logs.removeAt(0) }
    fun setState(on: Boolean) = main.post { running = on }
}

class ServerService : Service() {
    private var process: java.lang.Process? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = NotificationChannel("server", "Server", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "server").setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("PocketServer is running").setContentIntent(open).build())
        if (process == null) start(intent?.getIntExtra("port", 8080) ?: 8080)
        return START_NOT_STICKY
    }

    private fun start(port: Int) {
        try {
            val native = applicationInfo.nativeLibraryDir
            // Recreate versioned library names that Android won't package directly
            val libs = File(filesDir, "lib").apply { deleteRecursively(); mkdirs() }
            assets.open("libs.txt").bufferedReader().forEachLine {
                val (name, packed) = it.split(" ")
                Os.symlink("$native/$packed", "$libs/$name")
            }
            val project = File(filesDir, "project")
            val p = ProcessBuilder("$native/libnode.so", "index.js").directory(project).redirectErrorStream(true)
            p.environment().putAll(mapOf(
                "LD_LIBRARY_PATH" to libs.path, "PORT" to "$port", "HOME" to filesDir.path,
                "TMPDIR" to cacheDir.path, "OPENSSL_CONF" to "/dev/null",
                "SSL_CERT_DIR" to "/system/etc/security/cacerts"))
            val started = p.start()
            process = started
            Server.setState(true); Server.log("Starting on port $port")
            thread {
                runCatching { started.inputStream.bufferedReader().forEachLine { Server.log(it) } }
                val code = started.waitFor()
                Server.log("Server exited with code $code")
                if (process === started) { process = null; Server.setState(false); stopSelf() }
            }
        } catch (e: Exception) {
            Server.log("Couldn't start: ${e.message}"); stopSelf()
        }
    }

    override fun onDestroy() {
        process?.destroy(); process = null
        Server.setState(false)
    }
}
