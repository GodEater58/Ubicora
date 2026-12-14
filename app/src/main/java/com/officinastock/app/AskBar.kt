package com.officinastock.app

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Turns a spoken or typed question ("dove sono le fascette?") into the search term ("fascette"). */
object AskQuery {
    // Longest first: "dove sono" must win over "dove", "ho ancora" over "ho".
    private val openers = listOf("dove sono", "dove si trovano", "dove si trova", "dov'è", "dov’è", "dov'e", "dov’e", "dove è", "dove e", "dove", "trovami", "trova",
        "cerca", "mostrami", "fammi vedere", "quanti", "quante", "quanto", "quanta", "ci sono", "ho ancora", "ho",
        "il", "lo", "la", "i", "gli", "le", "l'", "l’", "un'", "un’", "dell'", "dell’", "all'", "all’", "un", "una", "uno", "dei", "delle", "degli", "del", "della", "di")
    private const val PUNCTUATION = "?!.,; "

    fun parse(text: String): String {
        // "le viti, per favore?": what follows a comma is politeness, not part of the name.
        var rest = text.lowercase().substringBefore(',').trim { it in PUNCTUATION }
        while (true) {
            // The opener must end a word, so "ho" does not eat "hobby".
            val cut = openers.firstOrNull { o -> rest.startsWith(o) && (o.last() == '\'' || o.last() == '’' || rest.length == o.length || rest[o.length] == ' ') }
                ?: break
            rest = rest.substring(cut.length).trim { it in PUNCTUATION }
        }
        // "quanti guanti ho": the closing verb is not part of the name.
        if (rest.endsWith(" ho")) rest = rest.removeSuffix(" ho").trim()
        return rest
    }

    fun matches(items: List<StockItem>, text: String, limit: Int = 5): List<StockItem> {
        val term = parse(text)
        if (term.isBlank()) return emptyList()
        // Lazy: stops at the first [limit] hits instead of testing every article on each keystroke.
        return items.asSequence().filter { it.matchesSearch(term) }.take(limit).toList()
    }
}

/** "Cerca o chiedi": a glass pill with voice input; the matches open right under it. */
@Composable fun AskBar(model: StockViewModel, onItemFocus: (Long) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var text by rememberSaveable { mutableStateOf("") }
    val items = model.ui.items
    // Matching waits for a pause in typing (clearing is immediate), like the Articoli search.
    val typed by produceState(text, text) { if (text.isNotBlank()) kotlinx.coroutines.delay(120); value = text }
    // The term shown and the results come from the same (debounced) text: no «nessun articolo» flash while typing.
    val term = AskQuery.parse(typed)
    val settled = typed == text
    val found = remember(items, typed) { AskQuery.matches(items, typed) }
    val speech = remember(context) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Cosa cerchi?")
        }
    }
    val canSpeak = remember(speech) { runCatching { speech.resolveActivity(context.packageManager) != null }.getOrDefault(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text = it }
        }
    }
    fun open(item: StockItem) {
        // A place deleted meanwhile counts as no place, as in the row text.
        if (item.placementId != null && model.ui.placements.any { it.id == item.placementId }) model.showItemOnMap(item.id) else onItemFocus(item.id)
        text = ""
        keyboard?.hide()
        focus.clearFocus()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp).todayGlass(RoundedCornerShape(28.dp)).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = TextSecondary)
            BasicTextField(value = text, onValueChange = { text = it }, singleLine = true,
                textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp), cursorBrush = SolidColor(Mint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { AskQuery.matches(items, text).singleOrNull()?.let { open(it) } ?: keyboard?.hide() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) Text("Cerca o chiedi", color = TextSecondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                })
            if (text.isNotEmpty()) IconButton(onClick = { text = "" }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "Cancella la ricerca", tint = TextSecondary)
            }
            if (canSpeak) IconButton(onClick = { runCatching { launcher.launch(speech) } }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Mic, contentDescription = "Cerca parlando, per esempio: dove sono le fascette?", tint = TextPrimary)
            }
        }
        if (settled && text.isNotBlank() && term.isNotBlank()) {
            if (found.isEmpty()) {
                Text("Nessun articolo per \"$term\"", color = TextSecondary, fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().todayGlass(RoundedCornerShape(22.dp)).padding(16.dp))
            } else {
                Column(Modifier.fillMaxWidth().todayGlass(RoundedCornerShape(22.dp))) {
                    found.forEachIndexed { index, item ->
                        if (index > 0) HorizontalLine()
                        val place = item.placementId?.let { id -> model.ui.placements.firstOrNull { it.id == id }?.label } ?: "Senza posto"
                        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Apri ${item.name}") { open(item) }
                            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                            Text(item.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$place · ${amount(item.quantity)} ${item.unit}", color = if (item.lowStock) Amber else TextSecondary,
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun HorizontalLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(GlassEdge))
}
