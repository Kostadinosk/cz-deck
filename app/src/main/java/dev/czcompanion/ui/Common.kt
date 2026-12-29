package dev.czcompanion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val Teal = Color(0xFF14B8A6)
val Cyan = Color(0xFF38BDF8)
val Amber = Color(0xFFFBBF24)
private val Ink = Color(0xFF0F1722)

@Composable
fun DeckTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Teal, onPrimary = Ink, secondary = Cyan, tertiary = Amber,
        background = Ink, surface = Ink, surfaceVariant = Color(0xFF1A2636),
        surfaceContainer = Color(0xFF16202F), surfaceContainerHigh = Color(0xFF1A2636), surfaceContainerHighest = Color(0xFF223246),
        primaryContainer = Color(0xFF0F4F4A), secondaryContainer = Color(0xFF26425F),
    ),
    content = content,
)

/** A drawing of the handheld: screen on top, key rows below. */
@Composable
fun DeviceArt(connected: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().aspectRatio(1.9f)) {
        val u = size.width / 100f
        fun box(x: Float, y: Float, w: Float, h: Float, color: Color, r: Float = 1f) =
            drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))
        box(16f, 1f, 68f, 50f, if (connected) Teal else Color(0xFF3B4A5E), 4f)
        box(24f, 5f, 52f, 25f, Color(0xFF05080D), 1.5f)
        if (connected) {
            box(28f, 10f, 3f, 3f, Cyan)
            box(33f, 11f, 18f, 1.5f, Cyan)
            box(28f, 16f, 34f, 1.5f, Teal)
            box(28f, 21f, 24f, 1.5f, Teal)
        }
        for (row in 0..2) for (col in 0..10) box(20f + col * 5.5f, 34f + row * 5f, 4.3f, 3.6f, Ink, 0.7f)
    }
}

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)
