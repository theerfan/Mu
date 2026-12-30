package com.theerfan.mu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.play.Attempt
import com.theerfan.mu.play.Passage
import com.theerfan.mu.play.PassageResult

@Composable
internal fun PracticeCard(
    results: List<PassageResult>, focused: Passage?, ready: Boolean, preparing: String?, error: String?,
    onPractice: (Passage, Float, Boolean) -> Unit,
) {
    if (results.isEmpty()) return
    val focus = results.firstOrNull { it.part == focused } ?: results.maxBy { it.priority }
    var selected by remember(results, focused) { mutableStateOf(focus) }
    val part = selected.part
    val latest = selected.latest
    val speed = latest.speed
    val suggested = latest.suggestedSpeed
    val alternate = if (suggested != speed) speed else latest.slowerSpeed
    val available = ready && preparing == null
    MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val summary = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selected == focus && latest.issues > 0) "PRACTICE THIS PART" else "BY PASSAGE", style = OverlineStyle)
                    Spacer(Modifier.width(12.dp))
                    Text(part.label, color = MuColors.cyan, fontWeight = FontWeight.Bold)
                }
                LazyRow(state = rememberLazyListState(results.indexOf(focus)), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(results, key = { it.part.bar }) { item ->
                        val tint = when {
                            item.latest.errors > 0 -> MuColors.wrong
                            item.latest.issues > 0 -> MuColors.star
                            else -> MuColors.primary
                        }
                        val shape = RoundedCornerShape(10.dp)
                        Column(Modifier.clip(shape).background(tint.copy(alpha = 0.14f))
                            .border(1.5.dp, if (item == selected) MuColors.text else MuColors.stroke, shape)
                            .clickable { selected = item }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(item.part.label, color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("${item.latest.hits}/${item.latest.total} hits", color = tint, fontSize = 12.sp)
                        }
                    }
                }
                Text(latest.details, color = MuColors.text, fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    selected.previous?.let { Take("Previous", it) }
                    Take("Latest", latest)
                }
            }
        }
        val actions = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (part.start > 0) Text("Lead-in from bar ${part.bar - 1} · Score ${part.label.lowercase()}", color = MuColors.textDim, fontSize = 13.sp)
                if (error != null) Banner(error, MuColors.wrong)
                Column {
                    ChunkyButton(preparing ?: "Practice ${part.label.lowercase()} at $suggested%", { onPractice(part, suggested / 100f, false) },
                        Modifier.fillMaxWidth(), enabled = available, height = 50.dp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                        if (alternate != suggested) TextButton(onClick = { onPractice(part, alternate / 100f, false) }, enabled = available) {
                            Text(if (alternate < suggested) "Slow to $alternate%" else "Retry at $alternate%", color = MuColors.cyan)
                        }
                        TextButton(onClick = { onPractice(part, 1f, true) }, enabled = available) {
                            Text("In context · 100%", color = MuColors.cyan)
                        }
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 660.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { summary() }
                    Box(Modifier.weight(1f)) { actions() }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { summary(); actions() }
        }
    }
}

@Composable
private fun Take(label: String, take: Attempt) {
    Text("$label · ${take.speed}% · ${take.hits}/${take.total}" + (take.distance?.let { " · $it ms off" } ?: ""),
        color = MuColors.textDim, fontSize = 13.sp)
}
