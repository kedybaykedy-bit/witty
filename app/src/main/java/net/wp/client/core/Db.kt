package net.wp.client.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/**
 * Small hand-rolled SQLite layer. Message bodies are stored as the JSON payload
 * produced by the Go bridge, so new message fields never need a schema change.
 */
/**
 * Never close the database returned by [readableDatabase]/[writableDatabase]:
 * `SQLiteDatabase.use {}` closes the shared connection pool, which makes
 * concurrent readers explode with "connection pool has been closed".
 */
class Db(context: Context) : SQLiteOpenHelper(context, "wp.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE chats(
                jid TEXT PRIMARY KEY, kind TEXT, name TEXT, unread INTEGER DEFAULT 0,
                pinned INTEGER DEFAULT 0, archived INTEGER DEFAULT 0, mutedUntil INTEGER DEFAULT 0,
                lastTS INTEGER DEFAULT 0, lastText TEXT DEFAULT '', lastFromMe INTEGER DEFAULT 0,
                ephemeral INTEGER DEFAULT 0, about TEXT DEFAULT '', avatarPath TEXT, draft TEXT DEFAULT '',
                wallpaper TEXT DEFAULT ''
            )"""
        )
        db.execSQL(
            """CREATE TABLE messages(
                id TEXT PRIMARY KEY, chat TEXT, ts INTEGER, sender TEXT, fromMe INTEGER,
                kind TEXT, payload TEXT, mediaPath TEXT, state INTEGER DEFAULT 1,
                deleted INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, reactions TEXT DEFAULT '{}'
            )"""
        )
        db.execSQL("CREATE INDEX idx_msg_chat_ts ON messages(chat, ts)")
        db.execSQL("CREATE INDEX idx_msg_sender ON messages(sender)")
        db.execSQL(
            """CREATE TABLE contacts(
                jid TEXT PRIMARY KEY, phone TEXT, fullName TEXT, firstName TEXT, pushName TEXT,
                businessName TEXT, avatarPath TEXT, about TEXT DEFAULT '', online INTEGER DEFAULT 0,
                lastSeen INTEGER DEFAULT 0
            )"""
        )
        db.execSQL("CREATE TABLE groups(jid TEXT PRIMARY KEY, json TEXT)")
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT)")
        db.execSQL("CREATE TABLE aliases(lid TEXT PRIMARY KEY, pn TEXT)")
        db.execSQL(
            """CREATE TABLE outbox(
                id TEXT PRIMARY KEY, chat TEXT, kind TEXT, text TEXT, caption TEXT,
                mediaPath TEXT, replyTo TEXT, replySender TEXT, seconds INTEGER,
                ts INTEGER, attempts INTEGER DEFAULT 0
            )"""
        )
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // Rows created by an interrupted upsert can carry NULLs in columns the
        // Kotlin model treats as non-null. Drop those shells and repair names.
        runCatching { db.execSQL("DELETE FROM chats WHERE kind IS NULL") }
        runCatching {
            db.execSQL(
                """UPDATE chats SET
                     name=COALESCE(name,''), lastText=COALESCE(lastText,''),
                     about=COALESCE(about,''), kind=COALESCE(kind,'dm'),
                     wallpaper=COALESCE(wallpaper,'')
                   WHERE name IS NULL OR lastText IS NULL OR about IS NULL"""
            )
        }
        // Older builds stored some groups as plain conversations, which made
        // them render as a phone number (120363…@g.us).
        runCatching {
            db.execSQL("UPDATE chats SET kind='group' WHERE jid LIKE '%@g.us' AND kind<>'group'")
        }
        runCatching {
            db.execSQL("UPDATE chats SET kind='broadcast' WHERE jid LIKE '%@broadcast' AND jid<>'status@broadcast' AND kind<>'broadcast'")
        }
        runCatching {
            db.execSQL(
                "UPDATE contacts SET fullName=COALESCE(fullName,''), pushName=COALESCE(pushName,'') WHERE fullName IS NULL OR pushName IS NULL"
            )
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE chats ADD COLUMN wallpaper TEXT DEFAULT ''") }
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS outbox(
                    id TEXT PRIMARY KEY, chat TEXT, kind TEXT, text TEXT, caption TEXT,
                    mediaPath TEXT, replyTo TEXT, replySender TEXT, seconds INTEGER,
                    ts INTEGER, attempts INTEGER DEFAULT 0
                )"""
            )
        }
    }

    // ---------- kv ----------
    fun put(k: String, v: String) = writableDatabase.let { db ->
        db.execSQL("INSERT OR REPLACE INTO kv(k,v) VALUES(?,?)", arrayOf(k, v))
    }

    fun get(k: String, def: String = ""): String = readableDatabase.let { db ->
        db.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { c ->
            if (c.moveToFirst()) c.getString(0) else def
        }
    }

    // ---------- chats ----------
    fun upsertChat(row: ChatRow) = writableDatabase.let { db ->
        // Android 8 ships SQLite 3.19, which predates UPSERT (3.24). Use the
        // portable insert-then-update dance instead of ON CONFLICT DO UPDATE.
        db.execSQL(
            "INSERT OR IGNORE INTO chats(jid,kind,name,lastText,about,wallpaper) VALUES(?,?,?,?,'','')",
            arrayOf<Any?>(row.jid, row.kind, row.name, row.lastText)
        )
        db.execSQL(
            """UPDATE chats SET
                 kind=?,
                 name=CASE WHEN ?<>'' THEN ? ELSE name END,
                 unread=MAX(unread, ?),
                 pinned=?, archived=?, mutedUntil=?,
                 lastTS=MAX(lastTS, ?),
                 lastText=?, lastFromMe=?,
                 ephemeral=?,
                 avatarPath=COALESCE(?, avatarPath)
               WHERE jid=?""",
            arrayOf<Any?>(
                row.kind, row.name, row.name, row.unread,
                if (row.pinned) 1 else 0, if (row.archived) 1 else 0, row.mutedUntil,
                row.lastTS, row.lastText, if (row.lastFromMe) 1 else 0,
                row.ephemeral, row.avatarPath, row.jid,
            )
        )
    }

    fun touchChat(jid: String, kind: String, ts: Long, preview: String, fromMe: Boolean, incUnread: Boolean) =
        writableDatabase.let { db ->
            db.execSQL(
                "INSERT OR IGNORE INTO chats(jid,kind,name,lastText,about,wallpaper) VALUES(?,?,?,'','','')",
                arrayOf<Any?>(jid, kind, "")
            )
            db.execSQL(
                """UPDATE chats SET
                     kind=?,
                     lastTS=MAX(lastTS, ?),
                     lastText=?,
                     lastFromMe=?,
                     unread=unread + ?
                   WHERE jid=?""",
                arrayOf<Any?>(
                    kind, ts, preview, if (fromMe) 1 else 0,
                    if (incUnread) 1 else 0, jid,
                )
            )
        }

    fun setChatFlag(jid: String, column: String, value: Any?) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET $column=? WHERE jid=?", arrayOf<Any?>(value, jid))
    }

    /**
     * Removes protocol noise that older builds stored as "system message"
     * bubbles in the conversation with our own account. Junk-only self chats
     * disappear entirely.
     */
    fun purgeSelfChatNoise(ownJid: String): Int = writableDatabase.let { db ->
        val n = db.delete("messages", "chat=? AND kind IN ('system','unsupported')", arrayOf(ownJid))
        val kinds = db.rawQuery(
            "SELECT kind, COUNT(*) FROM messages WHERE chat=? GROUP BY kind", arrayOf(ownJid)
        ).use { c -> buildList { while (c.moveToNext()) add("${c.getString(0)}:${c.getInt(1)}") } }
        android.util.Log.i("wp", "self chat kinds after purge: $kinds")
        if (kinds.isEmpty()) db.delete("chats", "jid=?", arrayOf(ownJid))
        n
    }

    /**
     * Removes rows that must never be shown as messages: reaction records and
     * empty protocol placeholders written by older builds (they appeared as
     * "Desteklenmeyen mesaj").
     */
    fun cleanupNoiseMessages(): Int = writableDatabase.let { db ->
        var n = db.delete("messages", "kind='reaction'", null)
        val ids = ArrayList<String>()
        db.rawQuery("SELECT id,payload FROM messages WHERE kind IN ('unsupported','system')", null).use { c ->
            while (c.moveToNext()) {
                val p = runCatching { org.json.JSONObject(c.getString(1)) }.getOrNull()
                val text = p?.optString("text").orEmpty()
                val hasMedia = p?.optJSONObject("media") != null
                if (text.isBlank() && !hasMedia) ids.add(c.getString(0))
            }
        }
        for (id in ids) n += db.delete("messages", "id=?", arrayOf(id))
        n
    }

    fun clearUnread(jid: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET unread=0 WHERE jid=?", arrayOf(jid))
    }

    fun setChatName(jid: String, name: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET name=? WHERE jid=?", arrayOf<Any?>(name, jid))
    }

    fun setChatAvatar(jid: String, path: String?) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET avatarPath=? WHERE jid=?", arrayOf<Any?>(path, jid))
    }

    fun draft(jid: String): String = readableDatabase.let { db ->
        db.rawQuery("SELECT draft FROM chats WHERE jid=?", arrayOf(jid)).use {
            if (it.moveToFirst()) it.getString(0).orEmpty() else ""
        }
    }

    fun setDraft(jid: String, draft: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET draft=? WHERE jid=?", arrayOf<Any?>(draft, jid))
    }

    fun chats(archived: Boolean): List<ChatRow> = readableDatabase.let { db ->
        db.rawQuery(
            """SELECT jid,kind,name,unread,pinned,archived,mutedUntil,lastTS,lastText,lastFromMe,ephemeral,about,avatarPath
               FROM chats WHERE archived=?
               ORDER BY pinned DESC,
                 MAX(lastTS, COALESCE((SELECT MAX(ts) FROM messages WHERE messages.chat=chats.jid),0)) DESC""",
            arrayOf((if (archived) 1 else 0).toString())
        ).use { c -> buildList { while (c.moveToNext()) add(readChat(c)) } }
    }

    fun allChatJids(): List<String> = readableDatabase.let { db ->
        db.rawQuery("SELECT jid FROM chats", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
    }

    fun chat(jid: String): ChatRow? = readableDatabase.let { db ->
        db.rawQuery(
            """SELECT jid,kind,name,unread,pinned,archived,mutedUntil,lastTS,lastText,lastFromMe,ephemeral,about,avatarPath
               FROM chats WHERE jid=?""", arrayOf(jid)
        ).use { c -> if (c.moveToFirst()) readChat(c) else null }
    }

    private fun readChat(c: android.database.Cursor) = ChatRow(
        jid = c.getString(0) ?: "",
        kind = c.getString(1) ?: "dm",
        name = c.getString(2) ?: "",
        unread = c.getInt(3),
        pinned = c.getInt(4) == 1, archived = c.getInt(5) == 1, mutedUntil = c.getLong(6),
        lastTS = c.getLong(7), lastText = c.getString(8) ?: "", lastFromMe = c.getInt(9) == 1,
        ephemeral = c.getInt(10), about = c.getString(11) ?: "", avatarPath = c.getString(12),
    )

    fun deleteChat(jid: String) = writableDatabase.let { db ->
        db.delete("chats", "jid=?", arrayOf(jid))
        db.delete("messages", "chat=?", arrayOf(jid))
    }

    // ---------- messages ----------
    fun insertMessage(m: MsgRow): Boolean = writableDatabase.let { db ->
        db.insertWithOnConflict("messages", null, msgValues(m), SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun insertBatch(list: List<MsgRow>): Int = writableDatabase.let { db ->
        db.beginTransaction()
        var n = 0
        try {
            for (m in list) {
                if (db.insertWithOnConflict("messages", null, msgValues(m), SQLiteDatabase.CONFLICT_IGNORE) != -1L) n++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        n
    }

    private fun msgValues(m: MsgRow) = ContentValues().apply {
        put("id", m.id); put("chat", m.chat); put("ts", m.ts); put("sender", m.sender)
        put("fromMe", if (m.fromMe) 1 else 0); put("kind", m.kind); put("payload", m.payload.toString())
        put("mediaPath", m.mediaPath); put("state", m.state)
        put("deleted", if (m.deleted) 1 else 0); put("seen", if (m.seen) 1 else 0)
        put("reactions", m.reactions)
    }

    fun replaceId(oldId: String, newId: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET id=?, state=1 WHERE id=?", arrayOf(newId, oldId))
    }

    fun setState(id: String, state: Int) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET state=? WHERE id=?", arrayOf<Any?>(state, id))
    }

    fun setStateForIds(ids: List<String>, state: Int) = writableDatabase.let { db ->
        if (ids.isEmpty()) return@let
        val marks = ids.joinToString(",") { "?" }
        db.execSQL("UPDATE messages SET state=? WHERE id IN ($marks)", arrayOf<Any?>(state, *ids.toTypedArray()))
    }

    fun setMediaPath(id: String, path: String?) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET mediaPath=? WHERE id=?", arrayOf(path, id))
    }

    fun markDeleted(id: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET deleted=1 WHERE id=?", arrayOf<Any?>(id))
        rewritePayload(db, id) { obj ->
            obj.put("text", "")
            obj.put("caption", "")
        }
    }

    fun applyEdit(id: String, text: String) = writableDatabase.let { db ->
        rewritePayload(db, id) { obj ->
            obj.put("text", text)
            obj.put("edited", true)
        }
    }

    /** Read-modify-write helper so we never need the JSON1 extension. */
    private fun rewritePayload(
        db: SQLiteDatabase,
        id: String,
        mutate: (JSONObject) -> Unit,
    ) {
        val raw = db.rawQuery("SELECT payload FROM messages WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        mutate(obj)
        db.execSQL("UPDATE messages SET payload=? WHERE id=?", arrayOf<Any?>(obj.toString(), id))
    }

    fun setReaction(id: String, sender: String, emoji: String) = writableDatabase.let { db ->
        db.rawQuery("SELECT reactions FROM messages WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return@let
            val obj = runCatching { JSONObject(c.getString(0)) }.getOrElse { JSONObject() }
            if (emoji.isEmpty()) obj.remove(sender) else obj.put(sender, emoji)
            db.execSQL("UPDATE messages SET reactions=? WHERE id=?", arrayOf(obj.toString(), id))
        }
    }

    fun setSeen(id: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET seen=1 WHERE id=?", arrayOf(id))
    }

    fun setMediaPathNull(path: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE messages SET mediaPath=NULL WHERE mediaPath=?", arrayOf(path))
    }

    fun messages(chat: String, beforeTS: Long, limit: Int): List<MsgRow> = readableDatabase.let { db ->
        val sql = if (beforeTS <= 0)
            "SELECT * FROM messages WHERE chat=? ORDER BY ts DESC LIMIT ?"
        else
            "SELECT * FROM messages WHERE chat=? AND ts<? ORDER BY ts DESC LIMIT ?"
        val args = if (beforeTS <= 0) arrayOf(chat, limit.toString()) else arrayOf(chat, beforeTS.toString(), limit.toString())
        db.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }
    }

    fun messageById(id: String): MsgRow? = readableDatabase.let { db ->
        db.rawQuery("SELECT * FROM messages WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) readMsg(c) else null
        }
    }

    fun lastMessage(chat: String): MsgRow? = readableDatabase.let { db ->
        db.rawQuery("SELECT * FROM messages WHERE chat=? ORDER BY ts DESC LIMIT 1", arrayOf(chat)).use { c ->
            if (c.moveToFirst()) readMsg(c) else null
        }
    }

    fun search(query: String, limit: Int = 100): List<MsgRow> = readableDatabase.let { db ->
        db.rawQuery(
            "SELECT * FROM messages WHERE payload LIKE ? ORDER BY ts DESC LIMIT ?",
            arrayOf("%$query%", limit.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }
    }

    /** Searches the whole conversation history, not only the loaded page. */
    fun searchInChat(chat: String, query: String, limit: Int = 300): List<MsgRow> =
        readableDatabase.let { db ->
            db.rawQuery(
                "SELECT * FROM messages WHERE chat=? AND kind='text' AND payload LIKE ? ORDER BY ts DESC LIMIT ?",
                arrayOf(chat, "%$query%", limit.toString())
            ).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }
        }

    /** A window of messages centred on [ts], used to jump to a search hit. */
    fun messagesAround(chat: String, ts: Long, before: Int, after: Int): List<MsgRow> =
        readableDatabase.let { db ->
            val older = db.rawQuery(
                "SELECT * FROM messages WHERE chat=? AND ts<=? ORDER BY ts DESC LIMIT ?",
                arrayOf(chat, ts.toString(), before.toString())
            ).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }.reversed()
            val newer = db.rawQuery(
                "SELECT * FROM messages WHERE chat=? AND ts>? ORDER BY ts ASC LIMIT ?",
                arrayOf(chat, ts.toString(), after.toString())
            ).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }
            older + newer
        }

    fun statuses(): List<MsgRow> = readableDatabase.let { db ->
        db.rawQuery(
            "SELECT * FROM messages WHERE chat='status@broadcast' ORDER BY ts DESC LIMIT 200", null
        ).use { c -> buildList { while (c.moveToNext()) add(readMsg(c)) } }
    }

    fun messagesWithMedia(): List<MsgRow> = readableDatabase.let { db ->
        db.rawQuery("SELECT * FROM messages WHERE mediaPath IS NOT NULL", null).use { c ->
            buildList { while (c.moveToNext()) add(readMsg(c)) }
        }
    }

    private fun readMsg(c: android.database.Cursor): MsgRow {
        val payload = runCatching { JSONObject(c.getString(c.getColumnIndexOrThrow("payload")) ?: "{}") }
            .getOrElse { JSONObject() }
        return MsgRow(
            id = c.getString(c.getColumnIndexOrThrow("id")) ?: "",
            chat = c.getString(c.getColumnIndexOrThrow("chat")) ?: "",
            ts = c.getLong(c.getColumnIndexOrThrow("ts")),
            sender = c.getString(c.getColumnIndexOrThrow("sender")) ?: "",
            fromMe = c.getInt(c.getColumnIndexOrThrow("fromMe")) == 1,
            kind = c.getString(c.getColumnIndexOrThrow("kind")) ?: "text",
            payload = payload,
            mediaPath = c.getString(c.getColumnIndexOrThrow("mediaPath")),
            state = c.getInt(c.getColumnIndexOrThrow("state")),
            deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) == 1,
            seen = c.getInt(c.getColumnIndexOrThrow("seen")) == 1,
            reactions = c.getString(c.getColumnIndexOrThrow("reactions")) ?: "{}",
        )
    }

    // ---------- contacts ----------
    fun upsertContact(c: ContactRow) = writableDatabase.let { db ->
        db.execSQL(
            "INSERT OR IGNORE INTO contacts(jid,phone,fullName,firstName,pushName,businessName,about) VALUES(?,?,?,?,?,?,'')",
            arrayOf<Any?>(c.jid, c.phone, c.fullName, c.firstName, c.pushName, c.businessName)
        )
        db.execSQL(
            """UPDATE contacts SET
                 phone=CASE WHEN ?<>'' THEN ? ELSE phone END,
                 fullName=CASE WHEN ?<>'' THEN ? ELSE fullName END,
                 firstName=CASE WHEN ?<>'' THEN ? ELSE firstName END,
                 pushName=CASE WHEN ?<>'' THEN ? ELSE pushName END,
                 businessName=CASE WHEN ?<>'' THEN ? ELSE businessName END,
                 about=CASE WHEN ?<>'' THEN ? ELSE about END,
                 avatarPath=COALESCE(?, avatarPath),
                 online=?, lastSeen=?
               WHERE jid=?""",
            arrayOf<Any?>(
                c.phone, c.phone, c.fullName, c.fullName, c.firstName, c.firstName,
                c.pushName, c.pushName, c.businessName, c.businessName, c.about, c.about,
                c.avatarPath, if (c.online) 1 else 0, c.lastSeen, c.jid,
            )
        )
    }

    fun setContactPresence(jid: String, online: Boolean, lastSeen: Long) = writableDatabase.let { db ->
        db.execSQL("UPDATE contacts SET online=?, lastSeen=? WHERE jid=?", arrayOf<Any?>(if (online) 1 else 0, lastSeen, jid))
    }

    fun setContactAvatar(jid: String, path: String?) = writableDatabase.let { db ->
        db.execSQL("UPDATE contacts SET avatarPath=? WHERE jid=?", arrayOf<Any?>(path, jid))
    }

    fun contacts(): List<ContactRow> = readableDatabase.let { db ->
        db.rawQuery(
            "SELECT jid,phone,fullName,firstName,pushName,businessName,avatarPath,about,online,lastSeen FROM contacts",
            null
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    ContactRow(
                        c.getString(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "",
                        c.getString(4) ?: "", c.getString(5) ?: "", c.getString(6), c.getString(7) ?: "",
                        c.getInt(8) == 1, c.getLong(9)
                    )
                )
            }
        }
    }

    fun contact(jid: String): ContactRow? = readableDatabase.let { db ->
        db.rawQuery(
            "SELECT jid,phone,fullName,firstName,pushName,businessName,avatarPath,about,online,lastSeen FROM contacts WHERE jid=?",
            arrayOf(jid)
        ).use { c ->
            if (c.moveToFirst()) ContactRow(
                c.getString(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "",
                c.getString(4) ?: "", c.getString(5) ?: "", c.getString(6), c.getString(7) ?: "",
                c.getInt(8) == 1, c.getLong(9)
            ) else null
        }
    }

    // ---------- outbox (offline send queue) ----------
    fun addOutbox(item: OutboxItem) = writableDatabase.let { db ->
        db.execSQL(
            """INSERT OR REPLACE INTO outbox(id,chat,kind,text,caption,mediaPath,replyTo,replySender,seconds,ts,attempts)
               VALUES(?,?,?,?,?,?,?,?,?,?,?)""",
            arrayOf<Any?>(
                item.id, item.chat, item.kind, item.text, item.caption, item.mediaPath,
                item.replyTo, item.replySender, item.seconds, item.ts, item.attempts
            )
        )
    }

    fun outbox(): List<OutboxItem> = readableDatabase.let { db ->
        db.rawQuery("SELECT * FROM outbox ORDER BY ts ASC", null).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    OutboxItem(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        chat = c.getString(c.getColumnIndexOrThrow("chat")),
                        kind = c.getString(c.getColumnIndexOrThrow("kind")),
                        text = c.getString(c.getColumnIndexOrThrow("text")) ?: "",
                        caption = c.getString(c.getColumnIndexOrThrow("caption")) ?: "",
                        mediaPath = c.getString(c.getColumnIndexOrThrow("mediaPath")),
                        replyTo = c.getString(c.getColumnIndexOrThrow("replyTo")) ?: "",
                        replySender = c.getString(c.getColumnIndexOrThrow("replySender")) ?: "",
                        seconds = c.getInt(c.getColumnIndexOrThrow("seconds")),
                        ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                        attempts = c.getInt(c.getColumnIndexOrThrow("attempts")),
                    )
                )
            }
        }
    }

    fun outboxRemove(id: String) = writableDatabase.let { db ->
        db.delete("outbox", "id=?", arrayOf(id))
    }

    fun outboxBump(id: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE outbox SET attempts=attempts+1 WHERE id=?", arrayOf<Any?>(id))
    }

    fun outboxCount(): Int = readableDatabase.let { db ->
        db.rawQuery("SELECT COUNT(*) FROM outbox", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    // ---------- wallpaper ----------
    fun setWallpaper(jid: String, value: String) = writableDatabase.let { db ->
        db.execSQL("UPDATE chats SET wallpaper=? WHERE jid=?", arrayOf<Any?>(value, jid))
    }

    fun wallpaper(jid: String): String = readableDatabase.let { db ->
        db.rawQuery("SELECT wallpaper FROM chats WHERE jid=?", arrayOf(jid)).use { c ->
            if (c.moveToFirst()) c.getString(0) ?: "" else ""
        }
    }

    fun countMedia(chat: String): Int = readableDatabase.let { db ->
        db.rawQuery("SELECT COUNT(*) FROM messages WHERE chat=? AND mediaPath IS NOT NULL", arrayOf(chat)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun mediaBytes(chat: String): Long = readableDatabase.let { db ->
        db.rawQuery("SELECT payload FROM messages WHERE chat=? AND mediaPath IS NOT NULL", arrayOf(chat)).use { c ->
            var total = 0L
            while (c.moveToNext()) {
                val p = runCatching { JSONObject(c.getString(0)) }.getOrNull()
                total += p?.optJSONObject("media")?.optLong("length") ?: 0L
            }
            total
        }
    }

    // ---------- aliases (LID -> phone number) ----------
    fun putAlias(lid: String, pn: String) = writableDatabase.let { db ->
        if (lid.isBlank() || pn.isBlank()) return@let
        db.execSQL("INSERT OR REPLACE INTO aliases(lid,pn) VALUES(?,?)", arrayOf(lid, pn))
    }

    fun aliases(): Map<String, String> = readableDatabase.let { db ->
        db.rawQuery("SELECT lid,pn FROM aliases", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }
    }

    /** Folds a LID conversation into its phone-number conversation. */
    fun mergeChat(from: String, to: String) = writableDatabase.let { db ->
        if (from == to) return@let
        db.execSQL("UPDATE OR IGNORE messages SET chat=? WHERE chat=?", arrayOf<Any?>(to, from))
        val src = chat(from) ?: return@let
        val dst = chat(to)
        if (dst == null) {
            db.execSQL("UPDATE chats SET jid=? WHERE jid=?", arrayOf<Any?>(to, from))
            return@let
        }
        val newer = if (src.lastTS >= dst.lastTS) src else dst
        val name = when {
            dst.name.isNotBlank() -> dst.name
            src.name.isNotBlank() -> src.name
            else -> ""
        }
        db.execSQL(
            """UPDATE chats SET lastTS=?, lastText=?, lastFromMe=?, unread=?, pinned=?,
                 archived=?, mutedUntil=?, name=? WHERE jid=?""",
            arrayOf<Any?>(
                newer.lastTS, newer.lastText, if (newer.lastFromMe) 1 else 0,
                maxOf(src.unread, dst.unread),
                if (src.pinned || dst.pinned) 1 else 0,
                if (src.archived || dst.archived) 1 else 0,
                maxOf(src.mutedUntil, dst.mutedUntil), name, to,
            )
        )
        db.execSQL("DELETE FROM chats WHERE jid=?", arrayOf<Any?>(from))
    }

    fun aliasFor(lid: String): String? = readableDatabase.let { db ->
        db.rawQuery("SELECT pn FROM aliases WHERE lid=?", arrayOf(lid)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    // ---------- groups ----------
    fun putGroup(jid: String, json: String) = writableDatabase.let { db ->
        db.execSQL("INSERT OR REPLACE INTO groups(jid,json) VALUES(?,?)", arrayOf(jid, json))
    }

    fun groups(): List<JSONObject> = readableDatabase.let { db ->
        db.rawQuery("SELECT json FROM groups", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    runCatching { JSONObject(c.getString(0)) }.getOrNull()?.let { add(it) }
                }
            }
        }
    }

    fun group(jid: String): JSONObject? = readableDatabase.let { db ->
        db.rawQuery("SELECT json FROM groups WHERE jid=?", arrayOf(jid)).use { c ->
            if (c.moveToFirst()) runCatching { JSONObject(c.getString(0)) }.getOrNull() else null
        }
    }

    fun dropAll() = writableDatabase.let { db ->
        for (t in listOf("chats", "messages", "contacts", "groups", "kv")) db.delete(t, null, null)
    }
}
