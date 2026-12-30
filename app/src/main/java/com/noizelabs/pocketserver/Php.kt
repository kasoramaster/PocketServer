package com.noizelabs.pocketserver

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import java.io.File

fun phpVersions(c: Context) = listOf("8.6.1", "8.5.14", "8.4.29", "8.3.38", "8.2.37", "8.1.34", "8.0.30", "7.4.33", "7.3.33", "5.6.40")
    .filter { File(c.applicationInfo.nativeLibraryDir, "libfpm_${id(it)}.so").exists() }

private fun id(v: String) = v.substringBeforeLast('.').replace('.', '_')
private fun chosen(c: Context) = c.getSharedPreferences("php", 0).getString("v", "")!!.takeIf { it in phpVersions(c) }

fun phpCli(c: Context) = chosen(c)?.let { "libphp_${id(it)}.so" } ?: "libphp.so"
fun phpFpm(c: Context) = chosen(c)?.let { "libfpm_${id(it)}.so" } ?: "libphpfpm.so"

@Composable
fun PhpPicker(c: Context) {
    var show by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(chosen(c) ?: "") }
    OutlinedButton({ show = true }, Modifier.fillMaxWidth()) { Text("PHP version: " + current.ifEmpty { "Default (all extensions)" }) }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text("Select PHP version") },
        confirmButton = { TextButton({ show = false }) { Text("Close") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (listOf("") + phpVersions(c)).forEach { v ->
                    val pick = {
                        current = v; c.getSharedPreferences("php", 0).edit().putString("v", v).apply()
                        Server.log("PHP changed. Stop all servers, then start again")
                        show = false
                    }
                    Row(Modifier.fillMaxWidth().clickable(onClick = pick), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(v == current, pick)
                        Text(v.ifEmpty { "Default (all extensions)" })
                    }
                }
            }
        })
}
