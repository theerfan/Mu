package com.theerfan.mu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Keep the drag detector alive across cursor updates. The lane supplies its actual drawing scale. */
@Composable
internal fun Modifier.chartGestures(
    onTap: (() -> Unit)?, onScrubBy: ((Double) -> Unit)?, pixelsPerSecond: Density.(Float) -> Float,
): Modifier {
    if (onTap == null) return this
    val scrub by rememberUpdatedState(onScrubBy)
    val scale by rememberUpdatedState(pixelsPerSecond)
    val tap = clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
        role = Role.Button, onClickLabel = if (onScrubBy == null) "Pause to review" else "Resume", onClick = onTap,
    )
    if (onScrubBy == null) return tap
    return tap.pointerInput(Unit) {
        detectHorizontalDragGestures { change, dx ->
            change.consume()
            scrub?.invoke(-dx.toDouble() / scale(size.width.toFloat()))
        }
    }
}

@Composable
internal fun PauseMenuButton(onClick: () -> Unit, compact: Boolean) {
    val shape = RoundedCornerShape(15.dp)
    Row(Modifier.height(48.dp).clip(shape).background(MuColors.surfaceHi).border(1.dp, MuColors.stroke, shape)
        .semantics { contentDescription = "Pause menu" }.clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        PauseGlyph(Modifier.size(22.dp), MuColors.text)
        if (!compact) {
            Spacer(Modifier.width(5.dp))
            Text("Menu", color = MuColors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ReviewHeader(position: Double, end: Double, onMenu: () -> Unit, compact: Boolean, bar: Int? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (bar == null) "Paused" else "Paused  ·  Bar $bar", color = MuColors.primary,
                fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
            Text("${clock(position)} / ${clock(end)}", color = MuColors.textDim, fontSize = 13.sp, lineHeight = 17.sp)
        }
        if (!compact) {
            Text("Drag to review   ·   Tap to resume", color = MuColors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
        } else {
            Text("Drag to review\nTap to resume", color = MuColors.text, fontSize = 13.sp, lineHeight = 17.sp)
        }
        PauseMenuButton(onMenu, compact)
    }
}
