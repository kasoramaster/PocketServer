package com.noizelabs.pocketserver

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

class Palette(val name: String, val accent: Color, val deep: Color, val ink: Color, val top: Color, val card: Color)

val THEMES = listOf(
    Palette("Purple Neon", Color(0xFFB44CFF), Color(0xFF4A3CFF), Color(0xFF07041A), Color(0xFF1B0B4D), Color(0xFF1C1250)),
    Palette("Glassmorphism", Color(0xFF8FD3FF), Color(0xFF5A8CFF), Color(0xFF0A1433), Color(0xFF2B4FA8), Color(0x33FFFFFF)),
    Palette("AMOLED Green", Color(0xFF22F06A), Color(0xFF00A843), Color(0xFF000000), Color(0xFF000000), Color(0xFF0A2413)),
    Palette("Netflix Red", Color(0xFFFF2B36), Color(0xFFB00610), Color(0xFF000000), Color(0xFF2A0003), Color(0xFF2B0508)),
    Palette("Emerald", Color(0xFF39E87C), Color(0xFF00A862), Color(0xFF03140B), Color(0xFF0B3D24), Color(0xFF103A26)),
    Palette("Ocean", Color(0xFF4FC3FF), Color(0xFF2F6BFF), Color(0xFF03101C), Color(0xFF0B2A4A), Color(0xFF12314F)),
    Palette("Violet", Color(0xFFC08CFF), Color(0xFF7B4DFF), Color(0xFF10061C), Color(0xFF2A124A), Color(0xFF311B52)),
    Palette("Amber", Color(0xFFFFC14D), Color(0xFFFF8A00), Color(0xFF170E02), Color(0xFF402800), Color(0xFF45300A)),
    Palette("Crimson", Color(0xFFFF6B7D), Color(0xFFD61F45), Color(0xFF1A0408), Color(0xFF4A0D19), Color(0xFF4F1420)))

var palette by mutableStateOf(THEMES[0])

val Green get() = palette.accent
val Ink get() = palette.ink
val Surf get() = palette.ink
val Muted = Color(0xFFA5B0AD)
private val glass get() = palette.name == "Glassmorphism"
val Back get() = Brush.linearGradient(if (glass) listOf(Color(0xFF2B4FA8), Color(0xFF6B3FA8), Color(0xFF0A1433), Color(0xFF1E7FA8)) else listOf(palette.top, palette.ink, Color.Black))
val Go get() = Brush.horizontalGradient(listOf(palette.accent, palette.deep))
val Panel get() = Brush.linearGradient(if (glass) listOf(Color(0x40FFFFFF), Color(0x14FFFFFF)) else listOf(palette.card, palette.ink))
val Edge get() = if (glass) Color(0x55FFFFFF) else Color.Transparent

@Composable
fun SectionLabel(text: String) =
    Text(text.uppercase(), Modifier.padding(top = 12.dp, start = 4.dp), color = Green, fontSize = 12.sp, fontWeight = FontWeight.Bold)

@Composable
fun NavCard(glyph: String, title: String, sub: String, modifier: Modifier = Modifier.fillMaxWidth(), active: Boolean = false, click: () -> Unit) =
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(Panel).border(1.dp, Edge, RoundedCornerShape(16.dp)).clickable(onClick = click).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Go), Alignment.Center) { Text(glyph, color = Ink, fontWeight = FontWeight.Bold) }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(sub, color = if (active) Green else Muted, fontSize = 11.sp)
        }
    }

@Composable
fun ThemePicker(save: (String) -> Unit) = THEMES.forEach { p ->
    NavCard(if (p === palette) "✓" else "", p.name, if (p === palette) "Selected" else "Tap to use", active = p === palette) {
        palette = p; save(p.name)
    }
}
