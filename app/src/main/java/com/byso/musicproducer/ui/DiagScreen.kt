package com.byso.musicproducer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.diag.Entry
import com.byso.musicproducer.diag.State
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagScreen(pad: PaddingValues, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by Diag.entries.collectAsStateWithLifecycle()
    val checks by Diag.checks.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(false) }
    val problems = entries.filter { it.isProblem }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn3D("Back", onBack, color = C.Muted); Title("Diagnostics", "What went wrong, why, and how to fix it")
            }
        }
        item {
            Card3D {
                Btn3D(if (running) "Checking..." else "Check everything", {
                    running = true
                    scope.launch { withContext(Dispatchers.IO) { Diag.runChecks() }; running = false }
                }, Modifier.fillMaxWidth(), color = C.Green, height = 56.dp, fontSize = 18, enabled = !running)
                checks.forEach { c ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val (label, color) = when (c.state) { State.OK -> "OK" to C.Green; State.WARN -> "LOOK" to Color_Warn; State.BAD -> "PROBLEM" to C.Coral }
                        Text("$label  •  ${c.name}", color = color, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                        Text(c.text, color = C.Ink, fontSize = 14.sp)
                        if (c.fix.isNotBlank()) Text("Fix: ${c.fix}", color = C.Blue, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Card3D {
                Text("Send Claude the full report", color = C.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("It has the exact errors and phone details, and your song titles if one failed. Your keys are left out.", color = C.Muted, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn3D("Copy report", {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("report", Diag.report())); toast(ctx, "Report copied. Paste it to Claude.")
                    }, Modifier.weight(1f), color = C.Coral)
                    Btn3D("Share", { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Diag.report()), "Share report")) }, color = C.Blue)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (problems.isEmpty()) "No problems recorded" else "${count(problems.size, "problem")} recorded", Modifier.weight(1f), color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                if (entries.isNotEmpty()) Btn3D("Clear", { Diag.clear() }, color = C.Muted, height = 42.dp, fontSize = 13)
            }
        }
        items(problems) { ProblemCard(it) }
    }
}

private val Color_Warn = androidx.compose.ui.graphics.Color(0xFFA85400)

@Composable
private fun ProblemCard(e: Entry) {
    var open by remember(e) { mutableStateOf(false) }
    Card3D {
        Text("${e.where}  •  ${Diag.stamp(e.time)}", color = C.Muted, fontSize = 13.sp)
        Text(e.what, color = C.Coral, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Cause: ${e.cause}", color = C.Ink, fontSize = 15.sp)
        Text("Fix: ${e.fix}", color = C.Blue, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (e.detail.isNotBlank()) Btn3D(if (open) "Hide details" else "Technical details", { open = !open }, color = C.Muted, height = 42.dp, fontSize = 13)
        if (open) Tray { Text(e.detail, color = C.Ink, fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace) }
    }
}
