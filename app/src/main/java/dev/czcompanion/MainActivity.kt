package dev.czcompanion

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import dev.czcompanion.ui.DeckApp
import dev.czcompanion.ui.DeckModel
import dev.czcompanion.ui.DeckTheme

class MainActivity : ComponentActivity() {
    private val model: DeckModel by viewModels()

    private val askLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) model.message = "Without local network access, Wi-Fi and USB connections are blocked. You can allow it in Android's app settings."
    }

    override fun onResume() {
        super.onResume()
        model.checkConnection()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        setContent { DeckTheme { DeckApp(model) } }
        // Android 17 blocks connections to devices on the local network until this is granted.
        if (Build.VERSION.SDK_INT >= 37 && savedInstanceState == null &&
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            askLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
}
