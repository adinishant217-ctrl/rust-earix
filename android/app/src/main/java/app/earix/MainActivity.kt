package app.earix

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewmodel.compose.viewModel
import app.earix.playback.PlayerViewModel
import app.earix.settings.LanguageManager
import app.earix.ui.EarixAppRoot
import app.earix.ui.EarixTheme

class MainActivity : ComponentActivity() {
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * Applies the stored app language before the activity inflates. On Android
     * 13+ the per-app locale already does this; below it, this is the hook that
     * makes the saved choice take effect.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguageManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The Home wallpaper and the intro both draw edge to edge; insets are
        // handled in Compose so the dock can sit above the gesture bar.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            EarixTheme {
                val vm: PlayerViewModel = viewModel()
                EarixAppRoot(vm)
            }
        }
    }
}
