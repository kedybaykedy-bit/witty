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

    /**
     * Lock is driven by focus, not by a fixed delay after backgrounding:
     * while the activity is resumed the app never locks itself, and three
     * seconds after it loses the foreground the lock screen comes back.
     *
     * onPause (rather than onWindowFocusChanged) is used on purpose: Compose
     * dialogs and bottom sheets live in their own window and would otherwise
     * drop window focus and lock the app while the user is still inside it.
     */
    override fun onPause() {
        super.onPause()
        if (isChangingConfigurations) return
        lockHandler.removeCallbacks(lockRunnable)
        lockHandler.postDelayed(lockRunnable, 3000)
    }

    override fun onResume() {
        super.onResume()
        lockHandler.removeCallbacks(lockRunnable)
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
