package com.byso.musicproducer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.byso.musicproducer.split.Stem

object C {
    val Bg = Color(0xFFEAF4FF)
    val Ink = Color(0xFF1B2540)
    val Muted = Color(0xFF55617D)
    val Tray = Color(0xFFD5E4F7)
    val TrayTop = Color(0xFFBCD0EA)
    val Coral = Color(0xFFD8295F)
    val Orange = Color(0xFFFF8A2B)
    val Green = Color(0xFF0B8457)
    val Blue = Color(0xFF1F6BE0)
    val White = Color.White
}

val Stem.color: Color
    get() = when (this) {
        Stem.DRUMS -> Color(0xFFC94A00)
        Stem.BASS -> Color(0xFF6B3FD4)
        Stem.VOCALS -> Color(0xFFD8295F)
        Stem.GUITAR -> Color(0xFF0B8457)
        Stem.PIANO -> Color(0xFF1F6BE0)
        Stem.OTHER -> Color(0xFF6A6200)
    }

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = C.Coral, secondary = C.Blue, background = C.Bg, onBackground = C.Ink, surface = C.White, onSurface = C.Ink,
    ), content = content,
)

fun Color.darker(f: Float = 0.72f) = Color(red * f, green * f, blue * f, alpha)
private fun Color.lighter(f: Float = 0.16f) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)

@Composable
fun Card3D(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(22.dp), C.White, shadowElevation = 6.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Sunken tray, darker along the top edge. */
@Composable
fun Tray(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(0f to C.TrayTop, 0.12f to C.Tray, 1f to C.Tray))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

/** Raised button; it sinks to a flat tray look when [raised] is false. */
@Composable
fun Btn3D(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = C.Coral,
    textColor: Color = C.White, height: Dp = 50.dp, enabled: Boolean = true, raised: Boolean = true,
    fontSize: Int = 15, pad: Dp = 14.dp,
) {
    val face = if (enabled) color else Color(0xFF8C97AC)
    val shape = RoundedCornerShape(15.dp)
    Box(
        modifier.padding(bottom = 4.dp).heightIn(min = height)
            .drawBehind {
                if (raised) drawRoundRect(face.darker(), Offset(0f, 4.dp.toPx()), size, CornerRadius(15.dp.toPx()))
            }
            .clip(shape)
            .background(if (raised) Brush.verticalGradient(0f to face.lighter(), 0.25f to face, 1f to face) else Brush.verticalGradient(listOf(C.TrayTop, C.Tray)))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = pad, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (raised) textColor else C.Ink, fontWeight = FontWeight.Bold, fontSize = fontSize.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun Bar(progress: Float, color: Color = C.Orange) {
    Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(C.TrayTop)) {
        Box(
            Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(7.dp))
                .background(Brush.verticalGradient(listOf(color.lighter(0.35f), color))),
        )
    }
}

@Composable
fun Title(text: String, sub: String? = null) = Column {
    Text(text, color = C.Ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
    if (sub != null) Text(sub, color = C.Muted, fontSize = 14.sp)
}

fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }
fun spoken(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "$s sec" else if (s < 600) "${s / 60} min ${s % 60} sec" else "${(s + 30) / 60} min"
}

/** Shows a short message; always on the main thread, whoever calls it. */
fun toast(ctx: android.content.Context, text: String) = androidx.core.content.ContextCompat.getMainExecutor(ctx).execute {
    android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show()
}

fun count(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
