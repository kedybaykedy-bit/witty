package net.wp.client.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.wp.client.core.Core
import net.wp.client.core.Notifier

/**
 * Keeps the WhatsApp websocket alive so messages arrive while the app is in the
 * background. Runs the single event loop that feeds Core.
 */
class WaService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Core.attach(applicationContext)
        Core.startBridge()
        startForegroundCompat()
        scope.launch { Core.eventLoop() }
        scope.launch {
            Core.conn.collect { conn ->
                val text = when (conn.phase) {
                    net.wp.client.core.Phase.ONLINE -> "Bağlı · mesajlar arka planda alınıyor"
                    net.wp.client.core.Phase.CONNECTING -> "Bağlanıyor…"
                    net.wp.client.core.Phase.OFFLINE -> "Bağlantı yok · yeniden deniyor"
                    net.wp.client.core.Phase.PAIRING -> "Eşleştirme bekleniyor"
                    else -> "Hazır"
                }
                runCatching {
                    androidx.core.app.NotificationManagerCompat.from(this@WaService)
                        .notify(Notifier.SERVICE_ID, Notifier.serviceNotification(this@WaService, text))
                }
            }
        }
        Core.connect()
    }

    private fun startForegroundCompat() {
        val notif = Notifier.serviceNotification(this, "Bağlanıyor…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifier.SERVICE_ID, notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(Notifier.SERVICE_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "net.wp.client.STOP"
    }
}
