package net.wp.client

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import net.wp.client.core.Core

/**
 * Handles the inline reply action attached to message notifications. The text
 * is queued through the normal outbox, so it is still sent if the bridge is
 * reconnecting when the reply arrives.
 */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chat = intent.getStringExtra(EXTRA_CHAT) ?: return
        val messageId = intent.getStringExtra(EXTRA_ID).orEmpty()
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_REPLY)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) return
        Core.attach(context)
        Core.sendText(chat, text)
        NotificationManagerCompat.from(context).cancel((chat + messageId).hashCode())
    }

    companion object {
        const val KEY_REPLY = "wp_reply"
        const val EXTRA_CHAT = "chat"
        const val EXTRA_ID = "id"
    }
}
