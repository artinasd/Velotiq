package com.pira.veloce

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun LogPage(policy: Policy, session: Session, back: () -> Unit) {
    val lang = LocalLang.current
    val clipboard = LocalClipboardManager.current
    var entries by remember { mutableStateOf(TunnelLogs.snapshot()) }
    val format = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT) }
    // Batch UI updates only while the page is open; native logs are retained
    // in the bounded ring even if Home is visible or the app is backgrounded.
    LaunchedEffect(Unit) {
        while (true) {
            entries = TunnelLogs.snapshot()
            delay(600)
        }
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.Outlined.ArrowBack, tr(lang, "Back")) }
            Text(tr(lang, "Connection logs"), Modifier.weight(1f), fontSize = 22.sp)
            TextButton(
                enabled = entries.isNotEmpty(),
                onClick = {
                    clipboard.setText(AnnotatedString(entries.joinToString("\n") {
                        "${format.format(Date(it.time))} ${it.level} [${it.source}] ${it.text}"
                    }))
                },
            ) { Text(tr(lang, "Copy")) }
            TextButton(onClick = { TunnelLogs.clear(); entries = emptyList() }) {
                Text(tr(lang, "Clear"))
            }
        }
        Text(tr(lang, "Core log level") + ": " + policy.logLevel, color = tint)
        Text(tr(lang, "Detailed logs can contain destinations. Warning is the default."),
            color = Mist, fontSize = 12.sp)
        if (session.problem != null)
            Text(trMessage(lang, session.problem), color = Coral, fontSize = 13.sp)
        if (entries.isEmpty()) {
            Text(tr(lang, if (policy.logLevel == "off") "Logging is off." else "No logs at this level yet."),
                Modifier.padding(12.dp), color = Mist)
        }
        // Newest first for diagnostics; long-press selects/copies individual text.
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(entries.asReversed(), key = { it.id }) { line ->
                SelectionContainer {
                    Column {
                        Text(
                            "${format.format(Date(line.time))}  ${line.level} · ${line.source}",
                            fontSize = 11.sp,
                            color = when (line.level) {
                                "ERROR", "FATAL", "PANIC" -> Coral
                                "WARN", "WARNING" -> Violet
                                else -> tint
                            },
                        )
                        Text(line.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                HorizontalDivider(color = Line)
            }
        }
    }
}
