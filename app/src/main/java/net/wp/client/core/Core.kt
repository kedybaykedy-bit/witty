package net.wp.client.core

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Single source of truth for the whole app: owns the native bridge, the SQLite
 * cache and every StateFlow the UI reads. The foreground service drives
 * [eventLoop]; the UI only calls the actions below.
 */
object Core {
    lateinit var app: Context
    lateinit var db: Db
    lateinit var mediaDir: File
    lateinit var cacheDir: File
    lateinit var outboxDir: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bridge: wabridge.Client? = null
    private val photoTried = mutableSetOf<String>()

    val conn = MutableStateFlow(ConnState())
    val chats = MutableStateFlow<List<ChatRow>>(emptyList())
    val archived = MutableStateFlow<List<ChatRow>>(emptyList())
    val contacts = MutableStateFlow<List<ContactRow>>(emptyList())
    val groups = MutableStateFlow<List<JSONObject>>(emptyList())
    val statuses = MutableStateFlow<List<MsgRow>>(emptyList())
    val openMessages = MutableStateFlow<List<MsgRow>>(emptyList())
    val typing = MutableStateFlow<Map<String, TypingInfo>>(emptyMap())
    val storage = MutableStateFlow(StorageInfo())
    val theme = MutableStateFlow("system")
    val quickReactions = MutableStateFlow(DEFAULT_QUICK)
    val statusPrivacy = MutableStateFlow<List<String>>(emptyList())
    val blocked = MutableStateFlow<List<String>>(emptyList())
    val lockEnabled = MutableStateFlow(false)
    val locked = MutableStateFlow(false)
    /** Also lock the phone's own screen (needs the device-admin permission). */
    val lockDeviceScreen = MutableStateFlow(false)
    val wallpaperRev = MutableStateFlow(0)
    /** -1 = idle, otherwise the percentage WhatsApp reports for history sync. */
    val syncProgress = MutableStateFlow(-1)

    @Volatile
    private var flushing = false

    /** Debug fixture mode: network events are ignored so screenshots stay stable. */
    @Volatile
    var demoMode = false

    var openChat: String? = null
        private set
    private var openLoaded = 0

    /** Messages loaded per page when a chat is opened or scrolled up. */
    private const val PAGE = 30

    fun attach(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        db = Db(app)
        mediaDir = File(app.filesDir, "media").apply { mkdirs() }
        cacheDir = File(app.cacheDir, "out").apply { mkdirs() }
        outboxDir = File(app.filesDir, "outbox").apply { mkdirs() }
        loadPrefs()
        runCatching { refreshAll() }
        scope.launch {
            runCatching { mergeLidChats() }
                .onFailure { android.util.Log.e("wp", "lid merge failed", it) }
        }
        runCatching { scanStorage(); enforceQuota() }
        runCatching {
            val n = db.cleanupNoiseMessages()
            if (n > 0) android.util.Log.i("wp", "removed $n noise messages")
        }
    }

    private fun loadPrefs() {
        conn.value = conn.value.copy(
            ownJid = db.get("own_jid"),
            ownName = db.get("own_name"),
        )
        theme.value = db.get("theme", "system")
        lockEnabled.value = db.get("app_lock", "false") == "true"
        lockDeviceScreen.value = db.get("lock_device_screen", "false") == "true"
        // Cold start with the lock enabled should ask for authentication too.
        locked.value = lockEnabled.value
        resolveQuick()
    }

    /**
     * The five quick slots are "sık kullanılanlar": empty slots fill from the
     * usage counter, and a slot the user assigned by hand stays pinned.
     */
    private fun resolveQuick() {
        val slots = readSlots().toMutableList()
        val used = slots.filter { it.isNotBlank() }.toMutableSet()
        val usage = readUsage()
        val order = usage.entries.sortedByDescending { it.value }.map { it.key } +
            DEFAULT_QUICK + FALLBACK_EMOJI
        var cursor = 0
        for (i in slots.indices) {
            if (slots[i].isNotBlank()) continue
            while (cursor < order.size && order[cursor] in used) cursor++
            slots[i] = order.getOrElse(cursor) { DEFAULT_QUICK[i] }
            used += slots[i]
        }
        quickReactions.value = slots
    }

    private fun readSlots(): List<String> {
        val raw = db.get("quick_slots", "")
        val arr = runCatching { JSONArray(raw) }.getOrNull()
        return if (arr != null && arr.length() == 5) (0 until 5).map { arr.optString(it) } else List(5) { "" }
    }

    private fun readUsage(): Map<String, Int> {
        val raw = db.get("reaction_usage", "")
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { o.optInt(it) }
        }.getOrDefault(emptyMap())
    }

    /** Counts every reaction the user sends so the quick row learns their habits. */
    private fun recordUsage(emoji: String) {
        if (emoji.isBlank()) return
        val usage = readUsage().toMutableMap()
        usage[emoji] = (usage[emoji] ?: 0) + 1
        db.put("reaction_usage", JSONObject(usage).toString())
        resolveQuick()
    }

    fun setQuickReaction(index: Int, emoji: String) {
        if (index !in 0..4 || emoji.isBlank()) return
        val slots = readSlots().toMutableList()
        slots[index] = emoji
        db.put("quick_slots", JSONArray(slots).toString())
        resolveQuick()
    }

    /** Drops pins so the row goes back to pure "most used" ordering. */
    fun resetQuickReactions() {
        db.put("quick_slots", JSONArray(List(5) { "" }).toString())
        resolveQuick()
    }

    fun setTheme(mode: String) {
        db.put("theme", mode)
        theme.value = mode
    }

    private fun loadLimit(): Long =
        db.get("quota", (200L * 1024 * 1024).toString()).toLongOrNull() ?: (200L * 1024 * 1024)

    // ---------------- lifecycle ----------------

    @Synchronized
    fun startBridge() {
        if (bridge != null) return
        try {
            val store = File(app.filesDir, "store").apply { mkdirs() }
            bridge = wabridge.Client(store.absolutePath, mediaDir.absolutePath)
            val own = bridge?.ownJID().orEmpty()
            if (own.isNotEmpty()) {
                conn.value = conn.value.copy(ownJid = own, ownName = bridge?.ownPushName().orEmpty())
                db.put("own_jid", own)
            }
            if (!demoMode) {
                conn.value = conn.value.copy(
                    phase = if (own.isNotEmpty()) Phase.CONNECTING else Phase.NEED_PAIR
                )
            }
        } catch (t: Throwable) {
            conn.value = conn.value.copy(phase = Phase.OFFLINE, detail = "bridge: ${t.message}")
        }
    }

    fun connect() {
        if (demoMode) return
        startBridge()
        scope.launch {
            runCatching { bridge?.connect() }
                .onFailure { conn.value = conn.value.copy(phase = Phase.OFFLINE, detail = it.message.orEmpty()) }
        }
    }

    suspend fun requestPairCode(phone: String): String = withContext(Dispatchers.IO) {
        startBridge()
        val b = bridge ?: throw IllegalStateException("bridge not ready")
        if (!b.isConnected()) b.connect()
        var waited = 0
        while (!b.isConnected() && waited < 20_000) {
            Thread.sleep(250); waited += 250
        }
        b.pairPhone(phone, "wp")
    }

    fun logout() {
        scope.launch {
            runCatching { bridge?.logout() }
            runCatching { bridge?.close() }
            bridge = null
            db.dropAll()
            mediaDir.listFiles()?.forEach { it.delete() }
            photoTried.clear()
            conn.value = ConnState(phase = Phase.NEED_PAIR)
            refreshAll()
        }
    }

    // ---------------- event loop ----------------

    suspend fun eventLoop() {
        var lastPeriodic = 0L
        while (true) {
            val raw = try {
                bridge?.nextEvent(2000).orEmpty()
            } catch (t: Throwable) {
                ""
            }
            if (raw.isNotEmpty()) {
                runCatching { handle(JSONObject(raw)) }
                    .onFailure { conn.value = conn.value.copy(detail = "event: ${it.message}") }
            }
            // Piggyback the periodic unread reconciliation on this loop: it is
            // guaranteed to be running whenever the service is up.
            val now = System.currentTimeMillis()
            if (now - lastPeriodic > 60_000) {
                lastPeriodic = now
                runCatching { periodicUnreadSync() }
            }
        }
    }

    /**
     * Reading on the phone is invisible here unless the phone tells us, so ask
     * it about every chat that still shows a badge.
     */
    private suspend fun periodicUnreadSync() {
        if (conn.value.phase != Phase.ONLINE) return
        val b = bridge ?: return
        val unread = runCatching { db.chats(false).filter { it.unread > 0 } }.getOrDefault(emptyList())
        if (unread.isEmpty()) return
        android.util.Log.d("wp", "periodic unread sync: ${unread.size} chats")
        for (c in unread.take(3)) {
            val last = runCatching { db.messages(c.jid, 0, 1).firstOrNull() }.getOrNull() ?: continue
            runCatching { b.requestChatHistory(c.jid, last.id, last.fromMe, last.ts, 1) }
                .onFailure { android.util.Log.w("wp", "watch req ${c.jid}: ${it.message}") }
            kotlinx.coroutines.delay(800)
        }
    }

    private suspend fun handle(ev: JSONObject) {
        val kind0 = ev.optString("evt")
        if (demoMode && kind0 in setOf(
                "qr", "qr_timeout", "qr_error", "qr_closed", "pair_success", "connected",
                "disconnected", "stream_error", "connect_failure", "logged_out", "banned",
            )
        ) return
        if (kind0 != "msg" && kind0 != "history_batch" && kind0 != "typing") {
            android.util.Log.i("wp", "event: $kind0 ${ev.toString().take(200)}")
        }
        when (kind0) {
            "qr" -> {
                val code = ev.optString("code")
                conn.value = conn.value.copy(phase = Phase.PAIRING, qr = code, pairCode = "", detail = "")
            }
            "qr_timeout" -> conn.value = conn.value.copy(detail = "QR süresi doldu, yenileniyor…")
            "qr_error", "qr_closed" -> Unit
            "pair_success" -> {
                val jid = ev.optString("jid")
                conn.value = conn.value.copy(phase = Phase.CONNECTING, ownJid = jid, qr = "", pairCode = "")
                db.put("own_jid", jid)
                syncAll()
            }
            "connected" -> {
                android.util.Log.i("wp", "connected")
            conn.value = conn.value.copy(phase = Phase.ONLINE, detail = "")
                if (syncProgress.value < 0) syncProgress.value = 0
                runCatching { bridge?.setOnline(true) }
                scope.launch { flushOutbox() }
                syncAll()
                scope.launch {
                    kotlinx.coroutines.delay(2500)
                    runCatching { bridge?.syncAppState() }
                        .onFailure { android.util.Log.w("wp", "appstate sync failed: ${it.message}") }
                }
                scope.launch {
                    val own = bareUser(conn.value.ownJid)
                    if (own.contains('@')) {
                        val n = runCatching { db.purgeSelfChatNoise(own) }.getOrDefault(0)
                        android.util.Log.i("wp", "self chat purge: own=$own deleted=$n")
                        // Keep the row's preview in step with whatever survived.
                        db.messages(own, 0, 1).firstOrNull()?.let { newest ->
                            db.setChatFlag(own, "lastTS", newest.ts)
                            db.setChatFlag(own, "lastText", previewOf(newest))
                            db.setChatFlag(own, "lastFromMe", if (newest.fromMe) 1 else 0)
                        }
                        if (n > 0) refreshChats()
                    }
                }
                scope.launch {
                    kotlinx.coroutines.delay(9000)
                    runCatching { syncUnreadWithPhone() }
                }
                scope.launch {
                    kotlinx.coroutines.delay(4000)
                    runCatching { mergeLidChats() }
                        .onFailure { android.util.Log.w("wp", "lid merge failed: ${it.message}") }
                }
            }
            "disconnected", "stream_error" -> {
                android.util.Log.w("wp", "disconnected (${ev.optString("code")})")
                if (conn.value.phase != Phase.NEED_PAIR && conn.value.phase != Phase.PAIRING)
                    conn.value = conn.value.copy(phase = Phase.OFFLINE)
            }
            "connect_failure" -> {
                val reason = ev.optString("reason")
                // A rejected session means the phone removed this device: offer
                // pairing again instead of retrying forever.
                val rejected = reason.contains("not_authorized", true) ||
                    reason.contains("logged_out", true) ||
                    reason.contains("invalid", true)
                conn.value = conn.value.copy(
                    phase = if (rejected) Phase.LOGGED_OUT else Phase.OFFLINE,
                    detail = ev.optString("msg").ifBlank { reason },
                )
            }
            "banned" -> conn.value = conn.value.copy(phase = Phase.BANNED, detail = ev.optString("code"))
            "logged_out" -> {
                conn.value = conn.value.copy(phase = Phase.LOGGED_OUT, detail = ev.optString("reason"))
                Notifier.connectionLost(app)
            }
            "msg" -> onMessage(ev)
            "log" -> {
                val lvl = ev.optString("level")
                android.util.Log.println(
                    if (lvl == "E") android.util.Log.ERROR else android.util.Log.WARN,
                    "whatsmeow", ev.optString("msg"),
                )
            }
            "connect_error" -> {
                android.util.Log.e("wp", "connect_error: ${ev.optString("err")}")
                conn.value = conn.value.copy(phase = Phase.OFFLINE, detail = ev.optString("err"))
            }
            "history_batch" -> onHistoryBatch(ev)
            "history_sync_done" -> {
                syncProgress.value = ev.optInt("progress")
                scope.launch { runCatching { mergeLidChats() } }
            }
            "lid_map" -> {
                val lid = ev.optString("lid")
                val pn = ev.optString("pn")
                if (lid.isNotEmpty() && pn.isNotEmpty() && lid != pn) {
                    db.putAlias(lid, pn)
                    if (db.chat(lid) != null) db.mergeChat(lid, pn)
                    refreshChats()
                }
            }
            "offline_done" -> syncProgress.value = 100
            "chat_meta" -> onChatMeta(ev)
            "receipt" -> onReceipt(ev)
            "typing" -> onTyping(ev)
            "presence" -> onPresence(ev)
            "contact" -> onContact(ev)
            "push_name" -> onPushName(ev)
            "about" -> {
                val jid = ev.optString("jid")
                db.contact(jid)?.let { db.upsertContact(it.copy(about = ev.optString("text"))) }
                refreshContacts()
            }
            "picture" -> {
                val jid = ev.optString("jid")
                if (ev.optBoolean("removed")) {
                    db.setChatAvatar(jid, null); db.setContactAvatar(jid, null)
                    refreshAll()
                } else {
                    photoTried.remove(jid)
                    fetchPhoto(jid)
                }
            }
            "chat_pin" -> { db.setChatFlag(ev.optString("chat"), "pinned", if (ev.optBoolean("pinned")) 1 else 0); refreshChats() }
            "chat_mute" -> { db.setChatFlag(ev.optString("chat"), "mutedUntil", ev.optLong("until")); refreshChats() }
            "chat_archive" -> { db.setChatFlag(ev.optString("chat"), "archived", if (ev.optBoolean("archived")) 1 else 0); refreshChats() }
            "chat_read" -> { db.clearUnread(ev.optString("chat")); refreshChats() }
            "chat_delete" -> { db.deleteChat(ev.optString("chat")); refreshChats() }
            "group_info", "group_joined" -> {
                val jid = ev.optString("chat")
                if (jid.isNotEmpty()) refreshGroup(jid)
            }
            "call_offer" -> Notifier.incomingCall(app, ev.optString("from"))
            "undecryptable" -> {
                val chat = canonicalChat(ev.optString("chat"))
                if (chat.endsWith("@lid")) return
                val m = MsgRow(
                    id = ev.optString("id"), chat = chat, ts = ev.optLong("ts"),
                    sender = ev.optString("sender"), fromMe = false, kind = "unsupported",
                    payload = JSONObject().put("evt", "msg").put("kind", "unsupported")
                        .put("text", "Bu mesaj çözülemedi").put("ts", ev.optLong("ts")),
                    mediaPath = null, state = 1, deleted = false, seen = false, reactions = "{}",
                )
                db.insertMessage(m)
                touch(chat, m)
            }
        }
    }

    private suspend fun onMessage(ev: JSONObject) {
        val kind = ev.optString("kind")
        val chat = canonicalChat(ev.optString("chat"))
        ev.put("chat", chat)
        if (kind == "reaction") {
            val r = ev.optJSONObject("reaction") ?: return
            val target = r.optString("target")
            val sender = if (ev.optBoolean("fromMe")) "me" else r.optString("sender")
            db.setReaction(target, sender, r.optString("emoji"))
            reloadOpen()
            return
        }
        if (kind == "revoke") {
            val target = ev.optJSONObject("revoke")?.optString("target").orEmpty()
            if (target.isNotEmpty()) db.markDeleted(target)
            reloadOpen()
            return
        }
        if (kind == "edit") {
            val e = ev.optJSONObject("edit") ?: return
            db.applyEdit(e.optString("target"), e.optString("text"))
            reloadOpen()
            return
        }
        if (chat == "status@broadcast") {
            insertStatus(ev)
            return
        }

        val ts = ev.optLong("ts")
        val fromMe = ev.optBoolean("fromMe")
        val alt = ev.optString("senderAlt")
        val sender = ev.optString("sender")
        if (alt.isNotEmpty()) {
            if (sender.endsWith("@lid")) db.putAlias(sender, alt)
            if (chat.endsWith("@lid")) db.putAlias(chat, alt)
        }
        val row = MsgRow(
            id = ev.optString("id"), chat = chat, ts = ts, sender = ev.optString("sender"),
            fromMe = fromMe, kind = kind, payload = ev, mediaPath = null,
            state = if (fromMe) 1 else 1, deleted = false, seen = false, reactions = "{}",
        )
        val isNew = db.insertMessage(row)
        ensureChat(ev)
        val preview = previewOf(row)
        db.touchChat(chat, ev.optString("chatKind", "dm"), ts, preview, fromMe, !fromMe && openChat != chat)
        if (isNew) {
            onIncoming(row, ev)
            maybeAutoDownload(row)
        }
        refreshChats()
        if (openChat == chat) {
            reloadOpen()
            if (!fromMe) markRead(chat)
        }
    }

    private fun insertStatus(ev: JSONObject) {
        val row = MsgRow(
            id = ev.optString("id"), chat = "status@broadcast", ts = ev.optLong("ts"),
            sender = ev.optString("sender"), fromMe = ev.optBoolean("fromMe"), kind = ev.optString("kind"),
            payload = ev, mediaPath = null, state = 1, deleted = false, seen = false, reactions = "{}",
        )
        db.insertMessage(row)
        refreshStatuses()
    }

    private suspend fun onHistoryBatch(ev: JSONObject) {
        val arr: JSONArray = ev.optJSONArray("messages") ?: return
        val rows = ArrayList<MsgRow>(arr.length())
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (m.optString("chat") == "status@broadcast") {
                insertStatus(m); continue
            }
            // History also carries reactions and protocol traffic. Reactions
            // belong on their target message, and protocol messages are noise
            // that used to surface as "Desteklenmeyen mesaj" bubbles.
            val mk = m.optString("kind")
            if (mk == "reaction") {
                val r = m.optJSONObject("reaction") ?: continue
                val who = if (m.optBoolean("fromMe")) "me" else r.optString("sender")
                db.setReaction(r.optString("target"), who, r.optString("emoji"))
                continue
            }
            if (mk == "system") continue
            rows.add(
                MsgRow(
                    id = m.optString("id"), chat = m.optString("chat"), ts = m.optLong("ts"),
                    sender = m.optString("sender"), fromMe = m.optBoolean("fromMe"),
                    kind = mk, payload = m, mediaPath = null,
                    state = 1, deleted = false, seen = false, reactions = "{}",
                )
            )
        }
        db.insertBatch(rows)
        refreshChats()
        if (openChat != null) reloadOpen()
    }

    private fun onChatMeta(ev: JSONObject) {
        val rawChat = ev.optString("chat")
        val pn = ev.optString("pn")
        val jid = canonicalChat(rawChat, if (pn.isNotBlank() && pn != rawChat) pn else "")
        ev.put("chat", jid)
        if (jid.isEmpty()) return
        val rawTS = ev.optLong("lastTS")
        val lastTS = if (rawTS in 1..9_999_999_999L) rawTS * 1000 else rawTS
        val existing = db.chat(jid)
        db.upsertChat(
            ChatRow(
                jid = jid, kind = ev.optString("chatKind", "dm"),
                name = ev.optString("name").ifBlank { existing?.name ?: "" },
                unread = ev.optInt("unread"), pinned = ev.optBoolean("pinned"),
                archived = ev.optBoolean("archived"), mutedUntil = ev.optLong("mutedUntil"),
                lastTS = lastTS, lastText = existing?.lastText ?: "",
                lastFromMe = existing?.lastFromMe ?: false, ephemeral = ev.optInt("ephemeral"),
                about = existing?.about ?: "", avatarPath = existing?.avatarPath,
            )
        )
        android.util.Log.i(
            "wp",
            "cm ${jid} unread=${ev.optInt("unread")} set=${ev.optBoolean("unreadSet")} type=${ev.optString("syncType")}"
        )
        if (ev.optBoolean("unreadSet")) {
            // The history snapshot is generated by the phone right now, so its
            // counter is authoritative in both directions.
            val newUnread = ev.optInt("unread").coerceAtLeast(0)
            val before = existing?.unread ?: -1
            if (before != newUnread) {
                db.setChatFlag(jid, "unread", newUnread)
                android.util.Log.i("wp", "unread $jid: $before -> $newUnread (${ev.optString("syncType")})")
                refreshChats()
            }
        }
        if (existing == null && ev.optString("chatKind") == "group") refreshGroup(jid)
    }

    private fun onReceipt(ev: JSONObject) {
        val type = ev.optString("type")
        val state = when (type) {
            "", "delivered" -> 2
            "read", "played" -> 3
            else -> 0
        }
        if (state == 0) return
        val ids = ev.optJSONArray("ids") ?: return
        val list = ArrayList<String>(ids.length())
        for (i in 0 until ids.length()) list.add(ids.optString(i))
        db.setStateForIds(list, state)
        // A read receipt coming from our own account means another device (the
        // phone) read this chat: drop the local unread badge too.
        if (type == "read" || type == "played") {
            val sender = ev.optString("sender")
            val own = conn.value.ownJid
            if (sameUser(sender, own)) {
                val chat = ev.optString("chat")
                if (chat.isNotEmpty()) {
                    db.clearUnread(chat)
                    refreshChats()
                    android.util.Log.i("wp", "own-device read: $chat")
                }
            }
        }
        reloadOpen()
    }

    private fun onTyping(ev: JSONObject) {
        val chat = ev.optString("chat")
        val sender = ev.optString("sender")
        val composing = ev.optString("state") == "composing"
        val map = typing.value.toMutableMap()
        if (composing) map[chat] = TypingInfo(sender, System.currentTimeMillis())
        else map.remove(chat)
        typing.value = map
        scope.launch {
            kotlinx.coroutines.delay(8000)
            val cur = typing.value[chat]
            if (cur != null && System.currentTimeMillis() - cur.at >= 8000) {
                typing.value = typing.value - chat
            }
        }
    }

    private fun onPresence(ev: JSONObject) {
        val jid = ev.optString("jid")
        val online = ev.optString("state") == "available"
        db.setContactPresence(jid, online, ev.optLong("lastSeen"))
        refreshContacts()
    }

    private fun onContact(ev: JSONObject) {
        val jid = ev.optString("jid")
        val existing = db.contact(jid)
        db.upsertContact(
            ContactRow(
                jid = jid, phone = existing?.phone ?: jid.substringBefore('@'),
                fullName = if (ev.optBoolean("removed")) "" else ev.optString("fullName"),
                firstName = if (ev.optBoolean("removed")) "" else ev.optString("firstName"),
                pushName = existing?.pushName ?: "", businessName = existing?.businessName ?: "",
                avatarPath = existing?.avatarPath, about = existing?.about ?: "",
                online = existing?.online ?: false, lastSeen = existing?.lastSeen ?: 0,
            )
        )
        refreshContacts()
    }

    private fun onPushName(ev: JSONObject) {
        val jid = ev.optString("jid")
        val existing = db.contact(jid)
        if (existing != null) db.upsertContact(existing.copy(pushName = ev.optString("pushName")))
        if (jid == conn.value.ownJid) {
            conn.value = conn.value.copy(ownName = ev.optString("pushName"))
            db.put("own_name", ev.optString("pushName"))
        }
        refreshContacts()
    }

    private suspend fun onIncoming(row: MsgRow, ev: JSONObject) {
        // Messages sent from our own account (including the phone's copies)
        // must never raise a notification.
        if (row.fromMe) return
        if (openChat == row.chat) return
        // Never notify for our own account: messages sent from the phone arrive
        // as copies and used to show up as "notifications from myself".
        val own = conn.value.ownJid
        if (sameUser(row.sender, own) || sameUser(row.chat, own)) return
        val chat = db.chat(row.chat) ?: return
        if (chat.mutedUntil > System.currentTimeMillis()) return
        if (chat.archived) return
        val name = chatName(chat)
        val body = previewOf(row)
        Notifier.message(app, row.id, row.chat, name, body)
    }

    // ---------------- chat bookkeeping ----------------

    fun openChatWith(jid: String) {
        openChat = jid
        openLoaded = PAGE
        reloadOpen()
        scope.launch {
            // Pull in the media of the page that is about to be shown.
            openMessages.value.takeLast(12).forEach {
                maybeAutoDownload(it)
                kotlinx.coroutines.delay(120)
            }
        }
        db.clearUnread(jid)
        refreshChats()
        markRead(jid)
        subscribePresence(jid)
        fetchPhoto(jid)
    }

    fun closeChat() {
        openChat = null
        openMessages.value = emptyList()
    }

    /** Full-history search inside one conversation. */
    fun searchInChat(chat: String, query: String): List<MsgRow> =
        if (query.isBlank()) emptyList()
        else runCatching { db.searchInChat(chat, query).sortedBy { it.ts } }.getOrDefault(emptyList())

    /** Loads a window around [row] so a search hit outside the page is reachable. */
    fun jumpTo(row: MsgRow) {
        if (openChat != row.chat) return
        val window = runCatching { db.messagesAround(row.chat, row.ts, 25, 25) }.getOrDefault(emptyList())
        if (window.isNotEmpty()) openMessages.value = window
    }

    /** Loads one more page above what is currently on screen. */
    fun loadOlder(): Boolean {
        val jid = openChat ?: return false
        val oldest = openMessages.value.minByOrNull { it.ts }?.ts ?: return false
        val older = db.messages(jid, oldest, PAGE)
        if (older.isEmpty()) return false
        openLoaded += older.size
        openMessages.value = (openMessages.value + older).distinctBy { it.id }.sortedBy { it.ts }
        return older.size == PAGE
    }

    private fun reloadOpen() {
        val jid = openChat ?: return
        val list = db.messages(jid, 0, openLoaded)
        openMessages.value = list.reversed()
    }

    private fun touch(chat: String, row: MsgRow) {
        db.touchChat(chat, "dm", row.ts, previewOf(row), row.fromMe, !row.fromMe)
        refreshChats()
        if (openChat == chat) reloadOpen() else onIncomingAsync(row)
    }

    private fun onIncomingAsync(row: MsgRow) {
        scope.launch { runCatching { onIncoming(row, row.payload) } }
    }

    private fun ensureChat(ev: JSONObject) {
        val jid = ev.optString("chat")
        if (jid.isEmpty()) return
        if (db.chat(jid) != null) return
        val kind = ev.optString("chatKind", "dm")
        val name = when (kind) {
            "group" -> resolveGroupName(jid)
            else -> resolveName(jid)
        }
        db.upsertChat(
            ChatRow(
                jid = jid, kind = kind, name = name, unread = 0, pinned = false, archived = false,
                mutedUntil = 0, lastTS = ev.optLong("ts"), lastText = "", lastFromMe = false,
                ephemeral = 0, about = "", avatarPath = null,
            )
        )
        if (kind == "group") refreshGroup(jid)
    }

    fun chatName(chat: ChatRow): String = when (chat.kind) {
        "group" -> chat.name.ifBlank { resolveGroupName(chat.jid) }
        "status" -> "Durum"
        // Channels are stored with a numeric placeholder when the server has
        // not sent a title yet; never show that placeholder as a phone number.
        "newsletter" -> chat.name.takeUnless { it.isBlank() || it.startsWith("+") } ?: "Kanal"
        "broadcast" -> chat.name.ifBlank { "Yayın listesi" }
        else -> chat.name.ifBlank { resolveName(chat.jid) }
    }

    private fun resolveGroupName(jid: String): String =
        db.group(jid)?.optString("name").orEmpty().ifBlank { "Grup" }

    /** Drops the device suffix: 90512:4@s.whatsapp.net -> 90512@s.whatsapp.net */
    private fun bareUser(j: String): String {
        if (j.isEmpty()) return ""
        val user = j.substringBefore('@').substringBefore(':')
        val server = j.substringAfter('@', "")
        return if (server.isEmpty()) user else "$user@$server"
    }

    /** True when both JIDs point at the same account, ignoring device suffix. */
    private fun sameUser(a: String, b: String): Boolean =
        a.isNotEmpty() && b.isNotEmpty() && bareUser(a) == bareUser(b)

    /** Collapses a LID address onto its phone-number twin when we know it. */
    private fun canonicalChat(jid: String, pn: String = ""): String {
        if (pn.isNotBlank() && jid.endsWith("@lid") && pn != jid) {
            db.putAlias(jid, pn)
            return pn
        }
        if (jid.endsWith("@lid")) return db.aliasFor(jid) ?: jid
        return jid
    }

    fun resolveName(jid: String): String {
        if (sameUser(jid, conn.value.ownJid)) return conn.value.ownName.ifBlank { "Sen" }
        if (jid.endsWith("@g.us")) return resolveGroupName(jid)
        if (jid == "status@broadcast") return "Durum"
        if (jid.endsWith("@broadcast")) return "Yayın listesi"
        if (jid.endsWith("@newsletter")) return "Kanal"
        if (jid.endsWith("@lid")) db.aliasFor(jid)?.let { return resolveName(it) }
        db.contact(jid)?.let { c ->
            val n = c.display
            if (n.isNotBlank() && !n.startsWith("+")) return n
        }
        if (jid.endsWith("@lid")) return "Bilinmeyen kişi"
        val phone = jid.substringBefore('@')
        return if (phone.all { it.isDigit() }) "+$phone" else phone
    }

    fun previewOf(row: MsgRow): String = when (row.kind) {
        "text" -> row.text
        "image" -> row.caption.ifBlank { "Fotoğraf" }
        "video" -> row.caption.ifBlank { "Video" }
        "gif" -> "GIF"
        "voice" -> "Sesli mesaj"
        "audio" -> "Ses"
        "document" -> row.payload.optJSONObject("media")?.optString("filename").orEmpty().ifBlank { "Belge" }
        "sticker" -> "Sticker"
        "location" -> "Konum"
        "contact" -> "Kişi"
        "poll" -> "Anket: ${row.payload.optJSONObject("poll")?.optString("name").orEmpty()}"
        "reaction" -> "Tepki"
        "revoke" -> "Mesaj silindi"
        "edit" -> row.text
        "system" -> "Sistem"
        else -> row.text.ifBlank { "Mesaj" }
    }

    // ---------------- refresh ----------------

    fun refreshAll() {
        refreshChats(); refreshContacts(); refreshGroups(); refreshStatuses(); scanStorage()
    }

    /**
     * Folds conversations stored under a LID into the phone-number conversation.
     * The mapping comes from three places: history-sync mappings, message
     * sender alternatives, and whatsmeow's own LID store.
     */
    private fun mergeLidChats() {
        val known = db.aliases().toMutableMap()
        val b = bridge
        for (jid in db.allChatJids()) {
            if (!jid.endsWith("@lid") || known.containsKey(jid)) continue
            val pn = runCatching { b?.resolveLID(jid) }.getOrNull()
            if (!pn.isNullOrBlank() && pn != jid) {
                db.putAlias(jid, pn)
                known[jid] = pn
            }
        }
        // Still unknown? Ask the server for the LID of each contact; the usync
        // response gives us the reverse mapping in one round trip.
        val unresolved = db.allChatJids().filter { it.endsWith("@lid") && !known.containsKey(it) }
        if (unresolved.isNotEmpty() && b != null) {
            val pns = db.contacts().map { it.jid }
                .filter { it.endsWith("@s.whatsapp.net") }
                .take(400)
                .joinToString(",")
            if (pns.isNotEmpty()) {
                runCatching {
                    val arr = JSONArray(b.lidMapFor(pns))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val pn = o.optString("pn")
                        val lid = o.optString("lid")
                        if (pn.isNotEmpty() && lid.isNotEmpty()) {
                            db.putAlias(lid, pn)
                            known[lid] = pn
                        }
                    }
                }.onFailure { android.util.Log.w("wp", "lidMapFor failed: ${it.message}") }
            }
        }
        var merged = 0
        for ((lid, pn) in known) {
            if (db.chat(lid) != null) {
                db.mergeChat(lid, pn)
                merged++
                android.util.Log.i("wp", "merged $lid -> $pn")
            }
        }
        if (merged > 0) {
            db.putAlias("_merged_count", merged.toString())
            refreshChats()
        }
    }

    /**
     * Asks the primary phone for the newest message of every chat that shows an
     * unread badge. The reply carries the phone's own unread counter, which is
     * the only way read state made on the phone can reach this device.
     */
    private var lastUnreadSync = 0L

    fun syncUnreadWithPhone(limit: Int = 8, force: Boolean = false) {
        // Requests only make sense on a live socket; burning the throttle while
        // the bridge is still connecting would skip the real sync later.
        if (conn.value.phase != Phase.ONLINE) return
        val now = System.currentTimeMillis()
        if (!force && now - lastUnreadSync < 30_000) return
        lastUnreadSync = now
        scope.launch {
            runCatching {
                val b = bridge ?: return@launch
                val all = db.chats(false)
                // Unread chats first (read state from the phone), then the most
                // recent ones so the last page is re-pulled from the phone.
                val unread = all.filter { it.unread > 0 }
                val recent = all.take(5)
                val targets = (unread + recent).distinctBy { it.jid }.take(limit)
                if (targets.isEmpty()) return@launch
                for (c in targets) {
                    val last = db.messages(c.jid, 0, 1).firstOrNull() ?: continue
                    runCatching { b.requestChatHistory(c.jid, last.id, last.fromMe, last.ts, 20) }
                        .onFailure { android.util.Log.w("wp", "hist req ${c.jid}: ${it.message}") }
                    kotlinx.coroutines.delay(900)
                }
                android.util.Log.i("wp", "phone sync requested for ${targets.size} chats")
            }
        }
    }

    private val groupNameAttempts = mutableSetOf<String>()

    /** Fetches info for groups that have no display name yet (once per session). */
    private fun backfillGroupNames() {
        val missing = db.chats(false)
            .filter { it.kind == "group" && it.name.isBlank() && groupNameAttempts.add(it.jid) }
            .take(5)
        for (c in missing) refreshGroup(c.jid)
    }

    fun refreshChats() {
        chats.value = db.chats(false)
        archived.value = db.chats(true)
        android.util.Log.d("wp", "chats=${chats.value.size} archived=${archived.value.size} groups=${db.groups().size}")
        runCatching { backfillGroupNames() }
    }

    private var contactsRefreshing = false

    fun refreshContacts() {
        contacts.value = db.contacts()
    }

    fun refreshGroups() {
        // Stable alphabetical order: the group table is rewritten with
        // INSERT OR REPLACE, which changes row order and made entries look
        // like they had vanished after opening them.
        val list = db.groups().sortedBy { it.optString("name").lowercase() }
        groups.value = list
        android.util.Log.d("wp", "groups=${list.size}")
        refreshContacts()
    }

    fun refreshStatuses() {
        statuses.value = db.statuses()
    }

    fun scanStorage() {
        val files = mediaDir.listFiles()?.filter { it.isFile } ?: emptyList()
        storage.value = StorageInfo(files.sumOf { it.length() }, loadLimit(), files.size)
    }

    fun setQuotaLimit(bytes: Long) {
        db.put("quota", bytes.toString())
        scanStorage()
        enforceQuota()
    }

    /**
     * Keeps the media folder under the configured budget by deleting the oldest
     * attachments first. Database rows keep their metadata; only the local copy
     * goes away, so the user can re-download later.
     */
    fun enforceQuota() {
        val limit = loadLimit()
        val files = mediaDir.listFiles()?.filter { it.isFile && !it.name.startsWith("avatar_") }
            .orEmpty().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        if (total <= limit) return
        for (f in files) {
            if (total <= limit) break
            total -= f.length()
            db.setMediaPathNull(f.absolutePath)
            f.delete()
        }
        scanStorage()
        if (openChat != null) reloadOpen()
    }

    // ---------------- server sync ----------------

    fun syncAll() {
        scope.launch {
            runCatching { syncContacts() }
            runCatching { syncGroups() }
            refreshAll()
            prefetchAvatars()
        }
    }

    private suspend fun syncContacts() {
        val b = bridge ?: return
        val arr = JSONArray(b.contacts())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val jid = canonicalChat(c.optString("jid"))
            val existing = db.contact(jid)
            db.upsertContact(
                ContactRow(
                    jid = jid, phone = c.optString("phone"),
                    fullName = c.optString("fullName"), firstName = c.optString("firstName"),
                    pushName = c.optString("pushName"), businessName = c.optString("businessName"),
                    avatarPath = existing?.avatarPath, about = existing?.about ?: "",
                    online = existing?.online ?: false, lastSeen = existing?.lastSeen ?: 0,
                )
            )
        }
        refreshContacts()
    }

    private suspend fun syncGroups() {
        val b = bridge ?: return
        val arr = JSONArray(b.groupList())
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val jid = g.optString("jid")
            db.putGroup(jid, g.toString())
            db.setChatName(jid, g.optString("name"))
            // The chat row may not exist yet (history hasn't arrived), so make
            // sure groups still show up in the conversation list.
            if (db.chat(jid) == null) {
                db.upsertChat(
                    ChatRow(
                        jid = jid, kind = "group", name = g.optString("name"),
                        unread = 0, pinned = false, archived = false, mutedUntil = 0,
                        lastTS = 0, lastText = "", lastFromMe = false, ephemeral = 0,
                        about = "", avatarPath = null,
                    )
                )
            }
        }
        refreshGroups()
        refreshChats()
    }

    private var prefetchRunning = false

    /**
     * Fetches profile photos for the chats the user actually sees. WhatsApp
     * serves these over plain HTTPS, so we pull them once and cache them on
     * disk; a `picture` event invalidates the cache later.
     */
    fun prefetchAvatars(limit: Int = 40) {
        if (demoMode || prefetchRunning) return
        prefetchRunning = true
        scope.launch {
            try {
                val pending = db.chats(false)
                    .filter { it.avatarPath.isNullOrBlank() || !File(it.avatarPath).exists() }
                    .take(limit)
                for (c in pending) {
                    if (c.jid.endsWith("@broadcast")) continue
                    fetchPhoto(c.jid)
                    kotlinx.coroutines.delay(350)
                }
            } finally {
                prefetchRunning = false
            }
        }
    }

    fun refreshGroup(jid: String) {
        scope.launch {
            runCatching {
                val b = bridge ?: return@runCatching
                val g = JSONObject(b.groupInfo(jid))
                db.putGroup(jid, g.toString())
                db.setChatName(jid, g.optString("name"))
                refreshGroups(); refreshChats()
            }.onFailure {
                android.util.Log.w("wp", "groupInfo($jid) failed: ${it.message}")
            }
        }
    }

    fun fetchPhoto(jid: String) {
        if (jid.isEmpty() || !photoTried.add(jid)) return
        scope.launch {
            runCatching {
                val b = bridge ?: return@runCatching
                val out = File(mediaDir, "avatar_${jid.replace(Regex("[^A-Za-z0-9]"), "_")}.jpg")
                val path = b.fetchPhoto(jid, out.absolutePath)
                if (path.isNotEmpty()) {
                    db.setChatAvatar(jid, path)
                    db.setContactAvatar(jid, path)
                    refreshChats(); refreshContacts()
                }
            }
        }
    }

    fun subscribePresence(jid: String) {
        scope.launch { runCatching { bridge?.subscribePresence(jid) } }
    }

    // ---------------- actions ----------------

    fun sendText(chat: String, text: String, replyTo: String? = null, replySender: String? = null) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        val localId = "p_" + UUID.randomUUID()
        val payload = JSONObject().apply {
            put("evt", "msg"); put("id", localId); put("chat", chat); put("kind", "text")
            put("text", text); put("ts", now); put("fromMe", true)
            put("chatKind", db.chat(chat)?.kind ?: "dm"); put("status", "pending")
        }
        db.insertMessage(
            MsgRow(localId, chat, now, "", true, "text", payload, null, 0, false, true, "{}")
        )
        db.addOutbox(
            OutboxItem(localId, chat, "text", text, "", null, replyTo.orEmpty(), replySender.orEmpty(), 0, now)
        )
        db.touchChat(chat, db.chat(chat)?.kind ?: "dm", now, text, true, false)
        reloadOpen(); refreshChats()
        scope.launch { flushOutbox() }
    }

    /**
     * Drains the outgoing queue in order. Everything the user sends goes through
     * here, so a message typed on a dead connection is delivered as soon as the
     * socket comes back instead of being lost.
     */
    suspend fun flushOutbox() {
        val b = bridge ?: return
        if (!b.isConnected() || flushing) return
        flushing = true
        try {
            var changed = false
            for (item in db.outbox()) {
                if (!b.isConnected()) break
                val sent = runCatching {
                    when (item.kind) {
                        "text" -> b.sendText(item.chat, item.text, item.replyTo, item.replySender)
                        else -> {
                            val mediaFile = item.mediaPath
                                ?: throw IllegalStateException("medya dosyası yok")
                            b.sendMedia(
                                item.chat, mediaFile, item.kind, item.caption,
                                File(mediaFile).name, item.seconds.toLong(),
                                item.replyTo, item.replySender,
                            )
                        }
                    }
                }
                val newId = sent.getOrNull()
                if (newId == null) {
                    db.outboxBump(item.id)
                    if (item.attempts + 1 >= 5) {
                        db.setState(item.id, -1)
                        db.outboxRemove(item.id)
                    }
                    changed = true
                    break
                }
                db.replaceId(item.id, newId)
                item.mediaPath?.let { old ->
                    val finalFile = File(mediaDir, "$newId${extOf(item.kind)}")
                    runCatching { File(old).copyTo(finalFile, overwrite = true); File(old).delete() }
                    db.setMediaPath(newId, finalFile.absolutePath)
                }
                db.outboxRemove(item.id)
                changed = true
            }
            if (changed) {
                enforceQuota()
                reloadOpen()
                refreshChats()
            }
        } finally {
            flushing = false
        }
    }

    fun pendingOutboxCount(): Int = db.outboxCount()

    fun resend(row: MsgRow) {
        if (row.kind == "text") sendText(row.chat, row.text)
        else if (row.mediaPath != null) {
            val media = row.payload.optJSONObject("media") ?: return
            sendMediaPath(row.chat, row.mediaPath, row.kind, row.caption, media)
        }
    }

    fun deleteLocal(row: MsgRow) {
        db.markDeleted(row.id)
        reloadOpen()
    }

    fun revoke(row: MsgRow) {
        scope.launch {
            runCatching { bridge?.revoke(row.chat, row.id, row.sender) }
                .onSuccess { db.markDeleted(row.id) }
            reloadOpen()
        }
    }

    fun react(row: MsgRow, emoji: String) {
        recordUsage(emoji)
        if (demoMode) {
            db.setReaction(row.id, "me", emoji)
            reloadOpen()
            return
        }
        val sender = if (row.fromMe) "" else row.sender
        scope.launch {
            runCatching { bridge?.sendReaction(row.chat, row.id, sender, emoji) }
                .onSuccess {
                    db.setReaction(row.id, if (row.fromMe) "me" else "me", emoji)
                    reloadOpen()
                }
        }
    }

    fun editMessage(row: MsgRow, text: String) {
        scope.launch {
            runCatching { bridge?.edit(row.chat, row.id, text) }
                .onSuccess { db.applyEdit(row.id, text); reloadOpen() }
        }
    }

    fun sendMediaUri(chat: String, uri: Uri, kind: String, caption: String = "", replyTo: String? = null) {
        scope.launch {
            val prepared = runCatching { copyToCache(uri, kind) }.getOrElse {
                Notifier.toast(app, "Dosya okunamadı: ${it.message}")
                return@launch
            }
            sendMediaPath(chat, prepared.path, kind, caption, null, replyTo, prepared.seconds)
        }
    }

    private fun sendMediaPath(
        chat: String, path: String, kind: String, caption: String,
        media: JSONObject?, replyTo: String? = null, seconds: Int = 0,
    ) {
        val localId = "p_" + UUID.randomUUID()
        // Keep the bytes somewhere that survives a cache wipe so the queue can
        // still deliver after a restart.
        val durable = runCatching {
            val ext = File(path).extension.let { if (it.isBlank()) "" else ".$it" }
            val f = File(outboxDir, "ob_${localId.removePrefix("p_")}$ext")
            File(path).copyTo(f, overwrite = true)
            f.absolutePath
        }.getOrDefault(path)
        val payload = JSONObject().apply {
            put("evt", "msg"); put("id", localId); put("chat", chat); put("kind", kind)
            put("caption", caption); put("text", caption)
            put("ts", System.currentTimeMillis()); put("fromMe", true)
            put("chatKind", db.chat(chat)?.kind ?: "dm"); put("status", "pending")
            if (media != null) put("media", media)
        }
        db.insertMessage(
            MsgRow(localId, chat, System.currentTimeMillis(), "", true, kind, payload, durable, 0, false, true, "{}")
        )
        db.touchChat(chat, db.chat(chat)?.kind ?: "dm", System.currentTimeMillis(), previewOfKind(kind), true, false)
        reloadOpen(); refreshChats()

        db.addOutbox(
            OutboxItem(
                localId, chat, kind, "", caption, durable, replyTo.orEmpty(), "",
                seconds, System.currentTimeMillis(),
            )
        )
        scope.launch { flushOutbox() }
    }

    private fun previewOfKind(kind: String) = when (kind) {
        "image" -> "Fotoğraf"; "video" -> "Video"; "gif" -> "GIF"
        "voice" -> "Sesli mesaj"; "audio" -> "Ses"
        "document" -> "Belge"; "sticker" -> "Çıkartma"; else -> "Medya"
    }

    private fun extOf(kind: String) = when (kind) {
        "image" -> ".jpg"; "video", "gif" -> ".mp4"; "voice", "audio" -> ".m4a"
        "sticker" -> ".webp"; else -> ".bin"
    }

    private class Prepared(val path: String, val seconds: Int)

    private fun copyToCache(uri: Uri, kind: String): Prepared {
        val name = queryName(uri) ?: "file_${System.currentTimeMillis()}"
        val ext = name.substringAfterLast('.', "").ifBlank { extOf(kind).removePrefix(".") }
        val out = File(cacheDir, "out_${System.currentTimeMillis()}.$ext")
        app.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { input.copyTo(it) }
        } ?: throw IllegalStateException("stream yok")
        var seconds = 0
        if (kind == "voice" || kind == "audio" || kind == "video") {
            seconds = runCatching {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(out.absolutePath)
                    (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L).div(1000).toInt()
                }
            }.getOrDefault(0)
        }
        val finalPath = if (kind == "image") applyImageQuality(out.absolutePath) else out.absolutePath
        return Prepared(finalPath, seconds)
    }

    /**
     * Mirrors WhatsApp's "photo quality" setting: 0 auto, 1 high, 2 medium,
     * 3 original. Only JPEG/PNG are re-encoded; GIF/stickers pass through.
     */
    private fun applyImageQuality(path: String): String {
        val mode = db.get("media_quality", "0").toIntOrNull() ?: 0
        if (mode == 3) return path
        val (maxSide, jpegQuality) = when (mode) {
            1 -> 2048 to 92
            2 -> 1280 to 70
            else -> 1600 to 82
        }
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return path
            var sample = 1
            while (bounds.outWidth / sample > maxSide * 2) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val src = android.graphics.BitmapFactory.decodeFile(path, opts) ?: return path
            val scale = minOf(maxSide.toFloat() / src.width, maxSide.toFloat() / src.height, 1f)
            val scaled = if (scale < 1f) {
                android.graphics.Bitmap.createScaledBitmap(
                    src, (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1), true,
                )
            } else src
            val outFile = File(cacheDir, "q_${System.currentTimeMillis()}.jpg")
            java.io.FileOutputStream(outFile).use {
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, jpegQuality, it)
            }
            if (scaled !== src) src.recycle()
            outFile.absolutePath
        } catch (t: Throwable) {
            path
        }
    }

    private fun queryName(uri: Uri): String? {
        return runCatching {
            app.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && idx >= 0) c.getString(idx) else null
            }
        }.getOrNull()
    }

    private val downloadQueue = kotlinx.coroutines.channels.Channel<MsgRow>(
        kotlinx.coroutines.channels.Channel.UNLIMITED
    )
    private var downloaderStarted = false
    private val autoDownloadAttempted = mutableSetOf<String>()

    /** Queues a media download; one worker keeps the network busy but ordered. */
    fun download(row: MsgRow) {
        if (row.payload.optJSONObject("media") == null) return
        startDownloader()
        downloadQueue.trySend(row)
    }

    private fun startDownloader() {
        if (downloaderStarted) return
        downloaderStarted = true
        scope.launch {
            for (row in downloadQueue) {
                runCatching { downloadNow(row) }
            }
        }
    }

    private suspend fun downloadNow(row: MsgRow) {
        val media = row.payload.optJSONObject("media") ?: return
        runCatching {
            val b = bridge ?: return@runCatching
            val out = File(mediaDir, "${row.id}${extFor(media)}")
            b.downloadMedia(
                media.optString("directPath"), media.optString("mediaKey"),
                media.optString("fileSha256"), media.optString("fileEncSha256"),
                media.optString("mediaType", "document"), out.absolutePath
            )
            db.setMediaPath(row.id, out.absolutePath)
            out.setLastModified(System.currentTimeMillis())
            enforceQuota()
            reloadOpen()
        }.onFailure {
            autoDownloadAttempted.remove(row.id)
            Notifier.toast(app, "İndirilemedi: ${it.message}")
        }
    }

    /**
     * WhatsApp fetches stickers, photos and voice notes on arrival instead of
     * asking the user to tap each one. Videos and documents stay manual.
     */
    fun maybeAutoDownload(row: MsgRow) {
        if (conn.value.phase != Phase.ONLINE) return
        if (row.mediaPath != null) return
        val media = row.payload.optJSONObject("media") ?: return
        val len = media.optLong("length")
        val allowed = when (row.kind) {
            "sticker" -> len in 1..1_500_000L
            "image" -> len in 1..(5L * 1024 * 1024)
            "voice" -> len in 1..(16L * 1024 * 1024)
            else -> false
        }
        if (!allowed) return
        synchronized(autoDownloadAttempted) {
            if (!autoDownloadAttempted.add(row.id)) return
        }
        download(row)
    }

    private fun extFor(media: JSONObject): String {
        val mt = media.optString("mimetype")
        return when {
            mt.contains("jpeg") -> ".jpg"
            mt.contains("png") -> ".png"
            mt.contains("webp") -> ".webp"
            mt.contains("mp4") -> ".mp4"
            mt.contains("ogg") -> ".ogg"
            mt.contains("mpeg") -> ".mp3"
            mt.contains("pdf") -> ".pdf"
            else -> "." + (media.optString("filename").substringAfterLast('.', "bin"))
        }
    }

    fun block(jid: String) = scope.launch {
        runCatching { bridge?.blockUser(jid, true) }
            .onSuccess { Notifier.toast(app, "Kişi engellendi") }
            .onFailure { Notifier.toast(app, "Engellenemedi: ${it.message}") }
    }

    /** Re-sends a message to other chats (WhatsApp "forward"). */
    fun forward(row: MsgRow, targets: List<String>) {
        for (t in targets) {
            when {
                row.kind == "text" || row.kind == "poll" || row.kind == "location" ->
                    sendText(t, row.text)
                row.mediaPath != null ->
                    sendMediaPath(t, row.mediaPath, row.kind, row.caption, null)
                else -> Notifier.toast(app, "Bu mesaj iletilemiyor")
            }
        }
        Notifier.toast(app, "${targets.size} sohbete iletildi")
    }

    fun markUnread(chat: String) {
        db.setChatFlag(chat, "unread", 1)
        refreshChats()
    }

    fun markRead(chat: String) {
        scope.launch {
            runCatching {
                val unread = db.messages(chat, 0, 200).filter { !it.fromMe && !it.seen }
                if (unread.isEmpty()) return@runCatching
                unread.forEach { db.setSeen(it.id) }
                val bySender = unread.groupBy { it.sender }
                for ((sender, list) in bySender) {
                    val ids = JSONArray(list.map { it.id }).toString()
                    bridge?.markRead(chat, sender, ids)
                }
            }
        }
    }

    fun setTyping(chat: String, on: Boolean) {
        scope.launch { runCatching { bridge?.typing(chat, on) } }
    }

    fun pin(chat: String, on: Boolean) = scope.launch {
        runCatching { bridge?.setChatPinned(chat, on) }
            .onSuccess { db.setChatFlag(chat, "pinned", if (on) 1 else 0); refreshChats() }
    }

    fun mute(chat: String, on: Boolean) = scope.launch {
        val until = if (on) System.currentTimeMillis() + 7L * 24 * 3600 * 1000 else 0L
        runCatching { bridge?.setChatMuted(chat, on, until) }
            .onSuccess { db.setChatFlag(chat, "mutedUntil", until); refreshChats() }
    }

    fun archive(chat: String, on: Boolean) = scope.launch {
        runCatching { bridge?.setChatArchived(chat, on) }
            .onSuccess { db.setChatFlag(chat, "archived", if (on) 1 else 0); refreshChats() }
    }

    fun clearChat(chat: String) = scope.launch {
        db.deleteChat(chat)
        closeChat(); refreshChats()
    }

    fun leaveGroup(jid: String) = scope.launch {
        runCatching { bridge?.groupLeave(jid) }.onSuccess {
            db.deleteChat(jid); refreshChats(); refreshGroups()
            Notifier.toast(app, "Gruptan ayrıldın")
        }
    }

    fun groupInviteLink(jid: String, onResult: (String) -> Unit) = scope.launch {
        runCatching { bridge?.groupInviteLink(jid, false) }
            .onSuccess { link -> withContext(Dispatchers.Main) { onResult(link.orEmpty()) } }
    }

    fun joinGroup(code: String, onResult: (Boolean, String) -> Unit) = scope.launch {
        runCatching { bridge?.groupJoin(code) }
            .onSuccess { jid ->
                db.upsertChat(
                    ChatRow(jid.orEmpty(), "group", db.group(jid.orEmpty())?.optString("name").orEmpty().ifBlank { "Grup" },
                        0, false, false, 0, System.currentTimeMillis(), "", false, 0, "", null)
                )
                refreshChats(); refreshGroups()
                withContext(Dispatchers.Main) { onResult(true, "") }
            }
            .onFailure { withContext(Dispatchers.Main) { onResult(false, it.message.orEmpty()) } }
    }

    fun createGroup(name: String, participantsCsv: String, onResult: (Boolean, String) -> Unit) = scope.launch {
        runCatching { bridge?.groupCreate(name, participantsCsv) }
            .onSuccess { json ->
                val g = runCatching { JSONObject(json.orEmpty()) }.getOrNull()
                val jid = g?.optString("jid").orEmpty()
                if (jid.isNotEmpty()) {
                    db.putGroup(jid, json.orEmpty())
                    db.upsertChat(
                        ChatRow(
                            jid = jid, kind = "group", name = g?.optString("name").orEmpty().ifBlank { name },
                            unread = 0, pinned = false, archived = false, mutedUntil = 0,
                            lastTS = System.currentTimeMillis(), lastText = "", lastFromMe = false,
                            ephemeral = 0, about = "", avatarPath = null,
                        )
                    )
                }
                refreshGroups(); refreshChats()
                withContext(Dispatchers.Main) { onResult(true, jid) }
            }
            .onFailure { withContext(Dispatchers.Main) { onResult(false, it.message.orEmpty()) } }
    }

    fun setGroupName(jid: String, name: String) = scope.launch {
        runCatching { bridge?.groupSetName(jid, name) }
            .onSuccess { db.setChatName(jid, name); refreshGroup(jid) }
    }

    fun setGroupTopic(jid: String, topic: String) = scope.launch {
        runCatching { bridge?.groupSetTopic(jid, topic) }.onSuccess { refreshGroup(jid) }
    }

    fun groupAdd(jid: String, usersCsv: String) = scope.launch {
        runCatching { bridge?.groupAdd(jid, usersCsv) }.onSuccess { refreshGroup(jid) }
    }

    fun groupRemove(jid: String, usersCsv: String) = scope.launch {
        runCatching { bridge?.groupRemove(jid, usersCsv) }.onSuccess { refreshGroup(jid) }
    }

    fun groupPromote(jid: String, usersCsv: String) = scope.launch {
        runCatching { bridge?.groupPromote(jid, usersCsv) }.onSuccess { refreshGroup(jid) }
    }

    fun groupDemote(jid: String, usersCsv: String) = scope.launch {
        runCatching { bridge?.groupDemote(jid, usersCsv) }.onSuccess { refreshGroup(jid) }
    }

    fun sendPoll(chat: String, question: String, optionsCsv: String, multi: Boolean) = scope.launch {
        runCatching { bridge?.sendPoll(chat, question, optionsCsv, multi) }
            .onFailure { Notifier.toast(app, "Anket gönderilemedi: ${it.message}") }
    }

    fun postStatusText(text: String, onResult: (Boolean, String) -> Unit) = scope.launch {
        runCatching { bridge?.sendStatusText(text) }
            .onSuccess { withContext(Dispatchers.Main) { onResult(true, "") } }
            .onFailure { withContext(Dispatchers.Main) { onResult(false, it.message.orEmpty()) } }
    }

    fun postStatusMedia(uri: Uri, kind: String, caption: String, onResult: (Boolean, String) -> Unit) = scope.launch {
        val prepared = runCatching { copyToCache(uri, kind) }
            .getOrElse { withContext(Dispatchers.Main) { onResult(false, it.message.orEmpty()) }; return@launch }
        runCatching { bridge?.sendStatusMedia(prepared.path, kind, caption, prepared.seconds.toLong()) }
            .onSuccess { withContext(Dispatchers.Main) { onResult(true, "") } }
            .onFailure { withContext(Dispatchers.Main) { onResult(false, it.message.orEmpty()) } }
    }

    fun markStatusSeen(id: String) {
        db.setSeen(id)
        refreshStatuses()
    }

    fun setPushName(name: String) = scope.launch {
        runCatching { bridge?.setPushName(name) }
            .onSuccess { conn.value = conn.value.copy(ownName = name); db.put("own_name", name) }
    }

    fun setAbout(text: String) = scope.launch {
        runCatching { bridge?.setStatusText(text) }
    }

    fun checkPhone(phones: List<String>, onResult: (List<String>) -> Unit) = scope.launch {
        val arr = JSONArray(phones).toString()
        val res = runCatching { bridge?.checkPhone(arr) }.getOrNull().orEmpty()
        val jids = buildList {
            runCatching {
                val a = JSONArray(res)
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    if (o.optBoolean("onWhatsApp")) add(o.optString("jid"))
                }
            }
        }
        withContext(Dispatchers.Main) { onResult(jids) }
    }

    // ---------------- app lock ----------------

    fun setLockEnabled(on: Boolean) {
        db.put("app_lock", on.toString())
        lockEnabled.value = on
        if (!on) locked.value = false
    }

    fun setLockDeviceScreen(on: Boolean) {
        db.put("lock_device_screen", on.toString())
        lockDeviceScreen.value = on
    }

    private fun adminComponent() =
        android.content.ComponentName(app, net.wp.client.WpDeviceAdmin::class.java)

    fun deviceAdminActive(): Boolean = runCatching {
        val dpm = app.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        dpm != null && dpm.isAdminActive(adminComponent())
    }.getOrDefault(false)

    fun deviceAdminRequestIntent(): android.content.Intent =
        android.content.Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent())
            putExtra(
                android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "witty, uygulama kilitlendiğinde telefonun kendi ekranını da kilitlemek için bu izni ister. " +
                    "Başka hiçbir yönetici yetkisi kullanılmaz.",
            )
        }

    fun lockNow() {
        if (!lockEnabled.value) return
        locked.value = true
        if (!lockDeviceScreen.value) return
        runCatching {
            val dpm = app.getSystemService(android.app.admin.DevicePolicyManager::class.java)
            if (dpm != null && dpm.isAdminActive(adminComponent())) dpm.lockNow()
        }
    }

    fun unlockNow() {
        locked.value = false
    }

    // ---------------- wallpaper ----------------

    fun chatWallpaper(jid: String): String = db.wallpaper(jid)

    fun mediaQuality(): Int = db.get("media_quality", "0").toIntOrNull() ?: 0

    fun setMediaQuality(value: Int) {
        db.put("media_quality", value.toString())
    }

    fun setChatWallpaper(jid: String, value: String) {
        db.setWallpaper(jid, value)
        wallpaperRev.value++
    }

    fun setChatWallpaperFromUri(jid: String, uri: Uri) = scope.launch {
        val prepared = runCatching { copyToCache(uri, "image") }.getOrNull() ?: return@launch
        val target = File(mediaDir, "wall_${jid.replace(Regex("[^A-Za-z0-9]"), "_")}.jpg")
        runCatching { File(prepared.path).copyTo(target, overwrite = true) }
        db.setWallpaper(jid, "img:${target.absolutePath}")
        wallpaperRev.value++
    }

    // ---------------- privacy ----------------

    fun loadStatusPrivacy() = scope.launch {
        runCatching { bridge?.statusPrivacy() }.onSuccess { raw ->
            val list = buildList {
                runCatching {
                    val arr = JSONArray(raw.orEmpty())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(o.optString("type"))
                    }
                }
            }
            statusPrivacy.value = list
        }
    }

    fun setStatusPrivacy(mode: String) = scope.launch {
        runCatching { bridge?.setStatusPrivacy(mode) }
            .onSuccess { Notifier.toast(app, "Durum gizliliği güncellendi"); loadStatusPrivacy() }
            .onFailure { Notifier.toast(app, "Değiştirilemedi: ${it.message}") }
    }

    fun loadBlocked() = scope.launch {
        runCatching { bridge?.blockedList() }.onSuccess { raw ->
            val list = buildList {
                runCatching {
                    val arr = JSONArray(raw.orEmpty())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(o.optString("jid"))
                    }
                }
            }
            blocked.value = list
        }
    }

    fun unblock(jid: String) = scope.launch {
        runCatching { bridge?.blockUser(jid, false) }
            .onSuccess { loadBlocked() }
            .onFailure { Notifier.toast(app, "Kaldırılamadı: ${it.message}") }
    }

    // ---------------- groups ----------------

    fun setGroupPhoto(jid: String, uri: Uri) = scope.launch {
        val prepared = runCatching { copyToCache(uri, "image") }.getOrNull() ?: return@launch
        runCatching { bridge?.groupSetPhoto(jid, prepared.path) }
            .onSuccess {
                Notifier.toast(app, "Grup fotoğrafı güncellendi")
                photoTried.remove(jid)
                val out = File(mediaDir, "avatar_${jid.replace(Regex("[^A-Za-z0-9]"), "_")}.jpg")
                runCatching { File(prepared.path).copyTo(out, overwrite = true) }
                db.setChatAvatar(jid, out.absolutePath)
                refreshChats(); refreshGroups()
            }
            .onFailure { Notifier.toast(app, "Değiştirilemedi: ${it.message}") }
    }

    fun ownJid(): String = conn.value.ownJid

    /**
     * Debug-only fixture used to exercise the chat UI on an emulator without a
     * paired account. Never runs in release builds.
     */
    private fun demoAvatar(initials: String, color: Int, tag: String): String {
        val size = 256
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.color = android.graphics.Color.argb(60, 255, 255, 255)
        canvas.drawCircle(size * 0.75f, size * 0.2f, size * 0.45f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 118f
        paint.textAlign = android.graphics.Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        canvas.drawText(initials, size / 2f, size * 0.66f, paint)
        val out = File(mediaDir, "avatar_demo_$tag.jpg")
        java.io.FileOutputStream(out).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        return out.absolutePath
    }

    fun seedDemo() {
        if (!net.wp.client.BuildConfig.DEBUG) return
        demoMode = true
        runCatching { bridge?.disconnect() }
        val now = System.currentTimeMillis()
        fun msg(
            id: String, chat: String, sender: String, fromMe: Boolean, ago: Long,
            kind: String, text: String, caption: String = "", extra: JSONObject.() -> Unit = {},
        ) = MsgRow(
            id, chat, now - ago, sender, fromMe, kind,
            JSONObject().apply {
                put("evt", "msg"); put("id", id); put("chat", chat); put("kind", kind)
                put("text", text); put("caption", caption); put("ts", now - ago)
                put("fromMe", fromMe); put("chatKind", if (chat.endsWith("@g.us")) "group" else "dm")
                extra()
            },
            null, 1, false, true, "{}",
        )
        val ayse = "905551112233@s.whatsapp.net"
        val mehmet = "905551112234@s.whatsapp.net"
        val group = "120363001122334455@g.us"
        db.upsertContact(ContactRow(ayse, "905551112233", "Ayşe Yılmaz", "Ayşe", "", "", null, "Selam!", false, 0))
        db.upsertContact(ContactRow(mehmet, "905551112234", "Mehmet Kaya", "Mehmet", "", "", null, "", true, now))
        db.insertBatch(listOf(
            msg("d1", ayse, ayse, false, 5400_000, "text", "Selam, akşam müsait misin?"),
            msg("d2", ayse, "", true, 5300_000, "text", "Müsaitim, 8 gibi uğrarım."),
            msg("d3", ayse, ayse, false, 3600_000, "image", "", "Bak bunu gördün mü?"),
            msg("d4", ayse, "", true, 3000_000, "voice", ""),
            msg("d5", group, mehmet, false, 900_000, "text", "Herkese selam, yarın toplantı var mı?"),
            msg("d6", group, "", true, 800_000, "text", "Var, 10'da başlıyoruz."),
            msg("d7", group, ayse, false, 600_000, "poll", ""),
            msg("d9", ayse, ayse, false, 1_500_000, "image", "", "", {
                put("viewOnce", true)
                put("media", JSONObject().apply {
                    put("mediaType", "image"); put("width", 720); put("height", 960)
                    put("length", 148000); put("mimetype", "image/jpeg")
                })
            }),
            msg("d8", mehmet, mehmet, false, 200_000, "document", "", "", {
                put("media", JSONObject().apply {
                    put("mediaType", "document"); put("filename", "rapor.pdf")
                    put("length", 184320); put("mimetype", "application/pdf")
                })
            }),
        ))
        db.upsertChat(ChatRow(ayse, "dm", "", 2, false, false, 0, now - 3600_000, "Bak bunu gördün mü?", false, 0, "", null))
        db.upsertChat(ChatRow(group, "group", "Aile", 0, true, false, 0, now - 600_000, "Anket: Cumartesi planı", false, 0, "", null))
        db.upsertChat(ChatRow(mehmet, "dm", "", 1, false, false, 0, now - 200_000, "📄 rapor.pdf", false, 0, "", null))
        db.putGroup(group, JSONObject().apply {
            put("jid", group); put("name", "Aile"); put("count", 3); put("topic", "Hafta sonu planları")
            put("participants", org.json.JSONArray().apply {
                put(JSONObject().put("jid", ayse).put("isAdmin", true))
                put(JSONObject().put("jid", mehmet).put("isAdmin", false))
            })
        }.toString())
        db.insertMessage(msg("s1", "status@broadcast", ayse, false, 1200_000, "text", "Günaydın ☀️"))
        val aysePhoto = demoAvatar("AY", 0xFF1E5F8A.toInt(), "ayse")
        db.setChatAvatar(ayse, aysePhoto)
        db.setContactAvatar(ayse, aysePhoto)
        db.setChatAvatar(group, demoAvatar("A", 0xFF7A2F4B.toInt(), "aile"))
        conn.value = ConnState(
            phase = Phase.ONLINE,
            ownJid = "905550000000@s.whatsapp.net",
            ownName = "Ben",
        )
        refreshAll()
    }

    fun bridgeOrNull(): wabridge.Client? = bridge
}

private val DEFAULT_QUICK = listOf("👍", "❤️", "😂", "😮", "🙏")

private val FALLBACK_EMOJI = listOf(
    "😢", "🎉", "🔥", "👏", "🤔", "😍", "😭", "🙌", "💯", "👀",
    "😊", "😁", "🤗", "😅", "🤣", "🥰", "😘", "😎", "🤩", "😇",
)

data class TypingInfo(val sender: String, val at: Long)
