package com.theerfan.mu.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Stub for the upcoming Piano module so it stays front-and-center on the instrument switcher. */
@Composable
fun PianoStubCard() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1D2230), Color(0xFF131B2E), Color(0xFF1D3566))))
                .border(1.dp, MuColors.stroke, RoundedCornerShape(28.dp))
                .padding(20.dp),
        ) {
            Column {
                Pill("COMING NEXT", MuColors.accent, MuColors.accent.copy(alpha = 0.2f))
                Spacer(Modifier.height(14.dp))
                Text("Piano", style = MaterialTheme.typography.headlineLarge, color = Color.White)
                Text(
                    "Placeholder module for piano practice — ready to build once guitar & singing feel dialed in.",
                    color = MuColors.textDim,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(18.dp))
                // Mini stylized 1-octave piano keyboard graphic
                Canvas(Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(14.dp))) {
                    val whiteCount = 7
                    val ww = size.width / whiteCount
                    val gap = 2.5.dp.toPx()
                    for (i in 0 until whiteCount) {
                        drawRoundRect(
                            Color(0xFFF2F4F8),
                            Offset(i * ww + gap / 2f, 0f),
                            Size(ww - gap, size.height),
                            CornerRadius(6.dp.toPx()),
                        )
                    }
                    val blackOffsets = listOf(0.68f, 1.72f, 3.66f, 4.70f, 5.74f)
                    val bw = ww * 0.62f
                    val bh = size.height * 0.60f
                    for (pos in blackOffsets) {
                        drawRoundRect(
                            Color(0xFF14161B),
                            Offset(pos * ww, 0f),
                            Size(bw, bh),
                            CornerRadius(5.dp.toPx()),
                        )
                    }
                }
            }
        }

        MuCard(Modifier.fillMaxWidth()) {
            Text("PLANNED FOR PIANO", style = OverlineStyle.copy(color = MuColors.accent))
            Spacer(Modifier.height(10.dp))
            val items = listOf(
                "Falling-notes keyboard highway" to "Left & right hand lanes with finger numbers and Wait Mode.",
                "Mic + USB / Bluetooth MIDI" to "Listen through the phone mic for acoustic pianos or plug in any MIDI keyboard for instant polyphonic detection.",
                "Chords, scales & sight-reading" to "Guided progressions, hand-independence drills, and MusicXML / Songsterr keyboard tracks.",
            )
            for ((title, desc) in items) {
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(MuColors.accent))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(title, color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(desc, color = MuColors.textMuted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
