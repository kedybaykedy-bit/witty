# witty — a lightweight WhatsApp client (Android)

A WhatsApp client with its own UI, roughly six times smaller than the official
app. Messages go through your phone's WhatsApp as a **linked device**; the
protocol engine runs entirely on the device and talks to no third-party server.

The name is **w**hatsmeow + **kitty** = **witty**.

| | |
|---|---|
| APK size | **18 MB** (arm64, release build) |
| Minimum Android | **8.0 (API 26)** |
| UI | Kotlin + Jetpack Compose (Material 3, light/dark) |
| Engine | [whatsmeow](https://github.com/tulir/whatsmeow) (Go) — bound as an AAR with `gomobile` |
| Storage | SQLite (message/contact/group cache) + a 200 MB default media quota |

## Features

**Chats**
- Text, photo, video, GIF, audio, voice notes (PTT), documents, stickers, location, contacts, polls
- Quoted replies, reactions (5 quick slots + full emoji screen), editing, "delete for everyone" / "delete for me"
- Delivery/read ticks, "typing…", online / last seen
- Day separators, unread counters, pin, mute, archive
- In-chat search across the whole history, paged loading of older messages, draft protection
- **Offline queue**: messages written while disconnected are queued and sent in order once connected
- **Chat wallpapers** (8 colours or a photo from the gallery), 4 themes including **AMOLED**
- View-once media keeps its content and shows a "view once" badge instead of disappearing
- Media download + full-screen viewer (zoom), voice note recording/playback

**Groups**
- Group list, member list (admin/owner marks), subject, invite link
- Add/remove members, edit group name and subject, leave, create groups

**Status**
- Post status (text / photo), view contacts' statuses

**Other**
- Pairing by QR code or **phone number code**
- Foreground service for background message delivery + notifications
- Profile name, about, theme selection, log out
- **App lock**: fingerprint / face / device credential (biometric with device-credential fallback);
  optionally locks the phone's own screen too (requires the device-admin grant)
- **Privacy screen**: status privacy (everyone/contacts/except/nobody) + blocked list
- **Photo quality**: auto / high / medium / original (recompression)
- Group photo change, member picker from contacts
- LID ↔ phone-number mapping (WhatsApp's newer addressing format)

## Out of scope

- **Voice/video calls** — the whatsmeow protocol does not support calls
- Broadcast list messages (not available on WhatsApp Web either)
- Status reading works partially; posting is experimental (a whatsmeow limitation)

## Screenshots

`docs/screenshots/` — pairing, chat list, chat, status, group info, contact info,
settings, long-press menu, forward dialog.

![overview 1](docs/screenshots/overview-1.png)
![overview 2](docs/screenshots/overview-2.png)
![overview 3](docs/screenshots/overview-3.png)

## Build

```bash
./gradlew :app:assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

The APK is signed with the debug key; install it with `adb install -r ...`.
To sign with your own key, change the `signingConfig` line in
`app/build.gradle.kts`.

### Rebuilding the engine

When the Go side changes, refresh the AAR:

```bash
export ANDROID_HOME=$HOME/Android/Sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
export PATH=$PATH:$(go env GOPATH)/bin

gomobile bind -target=android/arm64 -androidapi 26 \
  -ldflags="-s -w" -o app/libs/wabridge.aar ./wabridge

./gradlew :app:assembleRelease
```

A single ABI (`arm64-v8a`) is targeted; `x86_64` is kept only in the debug AAR
for emulator testing. `build.sh` does both steps in one go.

## Architecture

```
wabridge/                 Go protocol bridge (bound to .aar via gomobile)
  client.go               session, pairing, event queue
  events.go               WhatsApp protobuf -> JSON normalisation
  send.go                 text/media/status sending, downloads, chat settings
  queries.go              contacts, groups, profile picture
  store.go                SQLite (mattn/go-sqlite3 — Android 14+ seccomp friendly)
  normalize_test.go       normalisation unit tests

app/src/main/java/net/wp/client/
  core/Core.kt            single source of truth: bridge lifecycle, event
                          handling, sending, quota management, StateFlows
  core/Db.kt              SQLite schema and queries
  service/WaService.kt    foreground service + event loop
  ui/                     Compose screens (pairing, chats, chat, status,
                          groups, settings, search, media viewer)
```

The bridge surface is deliberately narrow: only `String/Int/Long/Boolean`
crosses JNI, and events are JSON read from a single queue. This keeps the
Kotlin side from breaking as whatsmeow's Go types change.

## Storage quota

Default **200 MB**. When exceeded, the oldest media files are deleted (the
database row and metadata stay; media can be downloaded again). The limit is
adjustable between 100 MB and 2 GB under Settings > Storage and is enforced
after every download/upload and at app start.

## Android 8 compatibility (important)

- Device SQLite might be **3.19**: `UPSERT` and `json_set` are not used; every
  write is `INSERT OR IGNORE` + `UPDATE`.
- `SQLiteDatabase` is never closed with `use {}` (that closes the shared
  connection pool and crashes concurrent readers).
- Cursor reads are NULL-safe and broken rows are cleaned up at startup.
- Connection gating uses `Store.ID`, not `IsLoggedIn()`: the latter returns
  `false` until connected and used to force the QR channel on a valid session,
  leaving the app permanently "offline".

## Install note

`adb install -r` **keeps the session**; `pm clear` should only be used when the
user wants to log out. Rebuilding and reinstalling does not break pairing.

## Tests

```bash
go test ./wabridge/ -v       # 11 normalisation tests
./gradlew :app:assembleDebug # build check
```

To try the UI without data on an emulator (debug builds only):

```bash
adb shell am start -n net.wp.client/.MainActivity --ez demo true
```

## Disclaimer

This client is not the official WhatsApp app and is against WhatsApp's terms of
service. It runs as a linked device, so the app on your phone is not affected,
but the risk of an account restriction is real — try it on a number you can
afford to lose first.

## License

MIT — see [LICENSE](LICENSE).
