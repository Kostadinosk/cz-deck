package dev.czcompanion.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.czcompanion.core.Keys
import dev.czcompanion.core.ScreenStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

private const val EXIT_HOLD_MS = 4000L

@Composable
fun RemoteScreen(model: DeckModel) {
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var status by remember { mutableStateOf("Starting screen mirror…") }
    var text by remember { mutableStateOf("") }
    val keys = remember { Channel<String>(64) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var exiting by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    BackHandler { model.remoteOpen = false }

    // Restarts the mirror after a reconnect.
    LaunchedEffect(model.connection) {
        try {
            val process = model.startScreen()
            val writer = launch(Dispatchers.IO) {
                for (line in keys) runCatching {
                    process.output.write(line.toByteArray())
                    process.output.flush()
                }
            }
            try {
                val stream = runInterruptible(Dispatchers.IO) { ScreenStream(process.input) }
                status = ""
                while (true) {
                    val pixels = runInterruptible(Dispatchers.IO) { stream.nextFrame() }
                    image = Bitmap.createBitmap(pixels, stream.info.width, stream.info.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            } finally {
                writer.cancel()
                withContext(NonCancellable + Dispatchers.IO) { process.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Screen mirror stopped: ${e.message ?: "connection closed"}"
        }
    }

    fun send(line: String) {
        keys.trySend(line)
    }

    @Composable
    fun Key(label: String, code: Int, modifier: Modifier = Modifier) =
        FilledTonalButton({ send(Keys.tap(code)) }, modifier, contentPadding = PaddingValues(4.dp)) { Text(label) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ model.remoteOpen = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Remote control", style = MaterialTheme.typography.titleLarge)
            }
            Box(Modifier.fillMaxWidth().aspectRatio(320f / 170f).background(Color.Black), Alignment.Center) {
                image?.let { Image(it, "Cardputer screen", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None) }
                if (status.isNotEmpty()) Text(status, Modifier.padding(12.dp), color = Color.White)
            }
            Key("▲", Keys.UP, Modifier.width(88.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key("◀", Keys.LEFT, Modifier.width(88.dp))
                Key("OK", Keys.ENTER, Modifier.width(88.dp))
                Key("▶", Keys.RIGHT, Modifier.width(88.dp))
            }
            Key("▼", Keys.DOWN, Modifier.width(88.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key("Esc", Keys.ESC, Modifier.weight(1f))
                Key("Tab", Keys.TAB, Modifier.weight(1f))
                Key("Space", Keys.SPACE, Modifier.weight(1f))
                Key("⌫", Keys.BACKSPACE, Modifier.weight(1f))
            }
            // The launcher closes an app when Esc is held for about three seconds.
            OutlinedButton(
                {
                    exiting = true
                    scope.launch {
                        try {
                            send(Keys.down(Keys.ESC))
                            delay(EXIT_HOLD_MS)
                        } finally {
                            send(Keys.up(Keys.ESC))
                            exiting = false
                        }
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = !exiting,
            ) { Text(if (exiting) "Holding Esc…" else "Exit app") }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Type or paste text") }, maxLines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun typeText(enter: Boolean) = runCatching {
                    send(Keys.type(text) + if (enter) Keys.tap(Keys.ENTER) else "")
                    text = ""
                }.onFailure { model.message = it.message }
                Button({ typeText(false) }, enabled = text.isNotEmpty()) { Text("Send") }
                OutlinedButton({ typeText(true) }) { Text("Send + Enter") }
            }
        }
    }
}
