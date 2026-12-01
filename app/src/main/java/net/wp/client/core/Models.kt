package net.wp.client.core

import org.json.JSONObject

data class ChatRow(
    val jid: String,
    val kind: String,
    val name: String,
    val unread: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val mutedUntil: Long,
    val lastTS: Long,
    val lastText: String,
    val lastFromMe: Boolean,
    val ephemeral: Int,
    val about: String,
    val avatarPath: String?,
)

data class MsgRow(
    val id: String,
    val chat: String,
    val ts: Long,
    val sender: String,
    val fromMe: Boolean,
    val kind: String,
    val payload: JSONObject,
    val mediaPath: String?,
    val state: Int,        // 0 pending, 1 sent, 2 delivered, 3 read, -1 failed
    val deleted: Boolean,
    val seen: Boolean,
    val reactions: String,
) {
    val text: String get() = payload.optString("text")
    val caption: String get() = payload.optString("caption")
    val senderName: String get() = payload.optString("senderName")
}

data class ContactRow(
    val jid: String,
    val phone: String,
    val fullName: String,
    val firstName: String,
    val pushName: String,
    val businessName: String,
    val avatarPath: String?,
    val about: String,
    val online: Boolean,
    val lastSeen: Long,
) {
    val display: String
        get() = sequenceOf(fullName, firstName, pushName, businessName, phone)
            .firstOrNull { it.isNotBlank() } ?: jid.substringBefore('@')
}

data class OutboxItem(
    val id: String,
    val chat: String,
    val kind: String,
    val text: String,
    val caption: String,
    val mediaPath: String?,
    val replyTo: String,
    val replySender: String,
    val seconds: Int,
    val ts: Long,
    val attempts: Int = 0,
)

enum class Phase { BOOT, NEED_PAIR, PAIRING, CONNECTING, ONLINE, OFFLINE, LOGGED_OUT, BANNED }

data class ConnState(
    val phase: Phase = Phase.BOOT,
    val qr: String = "",
    val pairCode: String = "",
    val detail: String = "",
    val ownJid: String = "",
    val ownName: String = "",
)

data class StorageInfo(
    val usedBytes: Long = 0,
    val limitBytes: Long = 200L * 1024 * 1024,
    val files: Int = 0,
)
