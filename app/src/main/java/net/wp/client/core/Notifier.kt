package net.wp.client.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.NotificationManagerCompat
import net.wp.client.MainActivity
import net.wp.client.R

object Notifier {
    const val CH_SERVICE = "wp_service"
    const val CH_MESSAGES = "wp_messages"
    const val CH_CALLS = "wp_calls"
    const val SERVICE_ID = 1001

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Bağlantı", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Arka planda açık tutan bildirim"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_MESSAGES, "Mesajlar", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Gelen mesaj bildirimleri"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CALLS, "Aramalar", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Gelen arama bildirimleri"
            }
        )
    }

    private fun openIntent(ctx: Context, chat: String?): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (chat != null) putExtra("chat", chat)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(ctx, (chat ?: "root").hashCode(), intent, flags)
    }

    /** Inline "yanıtla" action; works from the shade without opening the app. */
    private fun replyAction(ctx: Context, chat: String, id: String): NotificationCompat.Action {
        val remote = RemoteInput.Builder(net.wp.client.ReplyReceiver.KEY_REPLY)
            .setLabel("Yanıtla")
            .build()
        val intent = Intent(ctx, net.wp.client.ReplyReceiver::class.java).apply {
            putExtra(net.wp.client.ReplyReceiver.EXTRA_CHAT, chat)
            putExtra(net.wp.client.ReplyReceiver.EXTRA_ID, id)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        val pi = PendingIntent.getBroadcast(ctx, (chat + id).hashCode(), intent, flags)
        return NotificationCompat.Action.Builder(android.R.drawable.ic_menu_send, "Yanıtla", pi)
            .addRemoteInput(remote)
            .setAllowGeneratedReplies(true)
            .build()
    }

    fun serviceNotification(ctx: Context, text: String): Notification {
        ensureChannels(ctx)
        return NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("witty")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openIntent(ctx, null))
            .build()
    }

    fun message(ctx: Context, id: String, chat: String, title: String, body: String) {
        ensureChannels(ctx)
        // With the app lock enabled the shade must not leak who wrote what:
        // show a neutral placeholder instead of the sender and message text.
        val hidden = Core.lockEnabled.value && Core.locked.value
        val shownTitle = if (hidden) "witty" else title
        val shownBody = if (hidden) "Yeni mesaj · görmek için kilidi aç" else body
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(shownTitle)
            .setContentText(shownBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shownBody))
            .setAutoCancel(true)
            .setGroup("wp")
            .setContentIntent(openIntent(ctx, chat))
            .addAction(replyAction(ctx, chat, id))
            .build()
        if (!hasPermission(ctx)) return
        NotificationManagerCompat.from(ctx).notify((chat + id).hashCode(), n)
    }

    fun incomingCall(ctx: Context, from: String) {
        ensureChannels(ctx)
        val name = Core.resolveName(from)
        val n = NotificationCompat.Builder(ctx, CH_CALLS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Gelen arama: $name")
            .setContentText("Bu istemci sesli/görüntülü aramayı desteklemiyor. Yanıtlamak için telefonunu kullan.")
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, null))
            .build()
        if (!hasPermission(ctx)) return
        NotificationManagerCompat.from(ctx).notify(("call" + from).hashCode(), n)
    }

    fun connectionLost(ctx: Context) {
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Oturum kapandı")
            .setContentText("Telefonundan bağlantıyı kaldırdın. Yeniden eşleştirmen gerekiyor.")
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, null))
            .build()
        if (!hasPermission(ctx)) return
        NotificationManagerCompat.from(ctx).notify(77, n)
    }

    fun toast(ctx: Context, msg: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun hasPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
