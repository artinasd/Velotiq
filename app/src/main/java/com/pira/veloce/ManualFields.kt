package com.pira.veloce

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** Order matters in the TLS ClientHello, so presets preserve the user's order. */
internal object ManualFields {
    val alpnPresets = listOf("h3", "h2", "http/1.1", "h3,h2,http/1.1", "h3,h2", "h2,http/1.1")
    fun alpn(value: Any?): String = when (value) {
        is JSONArray -> (0 until value.length()).joinToString(",") { value.getString(it) }
        is String -> value
        else -> ""
    }
    fun alpnJson(input: String): JSONArray? =
        input.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
            .takeIf { it.isNotEmpty() }?.let { JSONArray(it) }

    data class Header(val name: String = "", val value: String = "", val list: Boolean = false)
    fun readHeaders(value: Any?): List<Header> {
        val obj = value as? JSONObject ?: return emptyList()
        return obj.keys().asSequence().map { key ->
            val field = obj.get(key)
            if (field is JSONArray) Header(key, (0 until field.length()).joinToString("\n") { field.getString(it) }, true)
            else Header(key, field.toString())
        }.toList()
    }

    /** Keep existing array-valued headers and disallow duplicate names and line injection. */
    fun headerJson(rows: List<Header>): JSONObject? {
        val result = JSONObject()
        val seen = mutableSetOf<String>()
        val namePattern = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        rows.forEach { row ->
            if (row.name.isBlank() && row.value.isBlank()) return@forEach
            val key = row.name.trim()
            require(namePattern.matches(key) && seen.add(key.lowercase())) { "Invalid or duplicate header name" }
            require('\r' !in row.value && (row.list || '\n' !in row.value)) { "Invalid header value" }
            result.put(key, if (row.list) JSONArray(row.value.split('\n')) else row.value)
        }
        return result.takeIf { it.length() > 0 }
    }
}

@Composable
internal fun AlpnField(current: Any?, edit: (Any?) -> Unit) {
    val lang = LocalLang.current
    val currentValue = ManualFields.alpn(current)
    var custom by remember { mutableStateOf(currentValue.isNotBlank() && currentValue !in ManualFields.alpnPresets) }
    var text by remember { mutableStateOf(currentValue) }
    Pick("ALPN", if (custom) "Custom" else currentValue,
        listOf("") + ManualFields.alpnPresets + "Custom") { choice ->
        custom = choice == "Custom"
        if (!custom) {
            text = choice
            edit(ManualFields.alpnJson(choice))
        }
    }
    if (custom) {
        OutlinedTextField(text, { input ->
            text = input
            edit(ManualFields.alpnJson(input))
        }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr(lang, "Custom ALPN")) },
            placeholder = { Text("h2,http/1.1") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr))
    }
}

@Composable
internal fun HeaderFields(current: Any?, edit: (Any?) -> Unit, invalid: (String?) -> Unit) {
    val lang = LocalLang.current
    val rows = remember { mutableStateListOf<ManualFields.Header>().apply { addAll(ManualFields.readHeaders(current)) } }
    fun publish() {
        runCatching { ManualFields.headerJson(rows) }
            .onSuccess { invalid(null); edit(it) }
            .onFailure { invalid(it.message ?: "Check headers") }
    }
    Text(tr(lang, "Headers"), color = Mist)
    rows.forEachIndexed { index, row ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val known = listOf("Host", "User-Agent", "Origin", "Referer", "Accept", "Authorization")
                Box(Modifier.weight(1f)) {
                    Pick("Header name", row.name.ifBlank { "Custom" },
                        (known + listOf(row.name, "Custom")).distinct().filter { it.isNotBlank() }) {
                        rows[index] = row.copy(name = if (it == "Custom") "" else it)
                        publish()
                    }
                }
                IconButton(onClick = { rows.removeAt(index); publish() }) {
                    Icon(Icons.Outlined.DeleteOutline, tr(lang, "Remove item"), tint = Coral)
                }
            }
            if (row.name !in listOf("Host", "User-Agent", "Origin", "Referer", "Accept", "Authorization")) {
                OutlinedTextField(row.name, { name -> rows[index] = row.copy(name = name); publish() },
                    Modifier.fillMaxWidth(), label = { Text(tr(lang, "Header name")) }, singleLine = true,
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr))
            }
            OutlinedTextField(row.value, { value -> rows[index] = row.copy(value = value); publish() },
                Modifier.fillMaxWidth(), label = { Text(tr(lang, "Header value")) },
                singleLine = !row.list, minLines = if (row.list) 2 else 1,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr))
        }
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { menu = true }) { Text(tr(lang, "Add header")) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            listOf("Host", "User-Agent", "Origin", "Referer", "Accept", "Authorization", "Custom").forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    enabled = name == "Custom" || rows.none { it.name.equals(name, ignoreCase = true) },
                    onClick = {
                        menu = false
                        rows.add(ManualFields.Header(if (name == "Custom") "" else name))
                        publish()
                    },
                )
            }
        }
    }
}
