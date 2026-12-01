package net.wp.client

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import net.wp.client.core.Core
import net.wp.client.core.Notifier
import net.wp.client.service.WaService
import net.wp.client.ui.App
import net.wp.client.ui.theme.WpTheme

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Core.attach(applicationContext)
        Notifier.ensureChannels(this)

        if (intent?.getBooleanExtra("demo", false) == true) Core.seedDemo()
        val startChat = intent?.getStringExtra("chat")

        ContextCompat.startForegroundService(this, android.content.Intent(this, WaService::class.java))

        setContent {
            val themeMode by Core.theme.collectAsStateWithLifecycle()
            val amoled = themeMode == "amoled"
            val dark = when (themeMode) {
                "dark", "amoled" -> true
                "light" -> false
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            WpTheme(dark = dark, amoled = amoled) {
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { }
                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                App(initialChat = startChat)
            }
        }
    }

    private val lockHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val lockRunnable = Runnable { Core.lockNow() }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        // Grace period: picking a photo or typing in another app for a few
        // seconds should not slam the lock screen in the user's face.
        lockHandler.removeCallbacks(lockRunnable)
        lockHandler.postDelayed(lockRunnable, 8000)
    }

    override fun onStart() {
        super.onStart()
        lockHandler.removeCallbacks(lockRunnable)
        // Reconcile unread badges with the primary phone whenever the app is
        // brought forward; throttled inside Core.
        runCatching { Core.syncUnreadWithPhone() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
