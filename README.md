# witty — hafif WhatsApp istemcisi (Android)

Kendi arayüzü olan, resmî uygulamanın ~6 katı küçük bir WhatsApp istemcisi.
Mesajlar telefonundaki WhatsApp'a **bağlı cihaz** olarak gider; protokol motoru
cihazın içinde çalışır, hiçbir sunucuya bağlanmaz.

Adı, motorun adı **w**hatsmeow ile **kitty**'nin birleşimi: **witty**.

English: [README.en.md](README.en.md)

| | |
|---|---|
| APK boyutu | **18 MB** (arm64, sürüm derlemesi) |
| Asgari Android | **8.0 (API 26)** |
| Arayüz | Kotlin + Jetpack Compose (Material 3, açık/koyu) |
| Motor | [whatsmeow](https://github.com/tulir/whatsmeow) (Go) — `gomobile` ile AAR |
| Depolama | SQLite (mesaj/kişi/grup önbelleği) + 200 MB varsayılan medya kotası |

## Özellikler

**Sohbet**
- Metin, fotoğraf, video, GIF, ses, sesli mesaj (PTT), belge, sticker, konum, kişi, anket
- Alıntılı yanıt, tepki (5 sık kullanılan + tüm emoji ekranı), düzenleme, "herkes için sil" / "bende sil"
- Teslim/okundu tikleri, "yazıyor…", çevrimiçi / son görülme
- Gün günayırıcıları, okunmamış sayacı, sabitleme, sessize alma, arşiv
- Sohbet içi arama, eski mesajları yükleme, taslak koruma
- **Çevrimdışı kuyruk**: bağlantı yokken yazılan mesajlar kuyruğa girer, bağlanınca sırayla gider
- **Sohbet duvar kağıdı** (8 renk veya galeriden fotoğraf), **AMOLED** dahil 4 tema
- Tek gösterimlik medya: içerik silinmez, üzerinde "tek gösterimlik" rozeti görünür
- Medya indirme + tam ekran görüntüleyici (yakınlaştırma), sesli mesaj kayıt/oynatma

**Gruplar**
- Grup listesi, üye listesi (yönetici/kurucu işaretleri), konu, davet linki
- Üye ekleme/çıkarma, grup adı ve konu düzenleme, gruptan ayrılma, grup kurma

**Durum (Status)**
- Durum yayınlama (metin / fotoğraf), kişilerin durumlarını görüntüleme

**Diğer**
- QR kod veya **telefon numarası kodu** ile eşleştirme
- Ön plan servisi ile arka planda mesaj alma + bildirimler
- Profil adı, hakkımda, tema seçimi, oturum kapatma
- **Uygulama kilidi**: parmak izi / yüz / ekran kilidi (biometric + cihaz kimliği yedeği);
  istenirse kilitlenince telefonun kendi ekranını da kilitler (cihaz yöneticisi izniyle)
- **Gizlilik ekranı**: durum gizliliği (herkes/kişiler/hariç tutulanlar/kimse) + engellenenler listesi
- **Fotoğraf kalitesi**: otomatik / yüksek / orta / orijinal (yeniden sıkıştırma)
- Grup fotoğrafı değiştirme, üye eklemeyi kişi listesinden seçme
- LID ↔ telefon numarası eşlemesi (yeni WhatsApp adresleme biçimi)

## Kapsam dışı

- **Sesli/görüntülü arama** — whatsmeow protokolü aramaları desteklemiyor
- Yayın listesi mesajları (WhatsApp Web'de de yok)
- Durum okuma kısmen çalışır, gönderim deneyseldir (whatsmeow'un kısıtı)

## Ekran görüntüleri

`docs/screenshots/` — eşleştirme, sohbet listesi, sohbet, durum, grup bilgisi,
kişi bilgisi, ayarlar, uzun-bas menüsü, iletme diyaloğu.

![genel bakış 1](docs/screenshots/overview-1.png)
![genel bakış 2](docs/screenshots/overview-2.png)
![genel bakış 3](docs/screenshots/overview-3.png)

## Kurulum

```bash
./gradlew :app:assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

APK, debug anahtarıyla imzalanır; cihaza `adb install -r ...` ile kurulabilir.
Kendi anahtarınla imzalamak için `app/build.gradle.kts` içindeki
`signingConfig` satırını değiştir.

### Motoru yeniden derlemek

Go tarafı değiştiğinde AAR'ı yenile:

```bash
export ANDROID_HOME=$HOME/Android/Sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
export PATH=$PATH:$(go env GOPATH)/bin

gomobile bind -target=android/arm64 -androidapi 26 \
  -ldflags="-s -w" -o app/libs/wabridge.aar ./wabridge

./gradlew :app:assembleRelease
```

Tek ABI (`arm64-v8a`) hedefleniyor; `x86_64` yalnızca emülatör testleri için
debug AAR'ında tutulur.

## Mimari

```
wabridge/                 Go protokol köprüsü (gomobile ile .aar)
  client.go               oturum, eşleştirme, olay kuyruğu
  events.go               WhatsApp protobuf -> JSON normalizasyonu
  send.go                 metin/medya/durum gönderimi, indirme, sohbet ayarları
  queries.go              kişiler, gruplar, profil fotoğrafı
  store.go                SQLite (mattn/go-sqlite3 — Android 14+ seccomp uyumlu)
  normalize_test.go       normalizasyon birim testleri

app/src/main/java/net/wp/client/
  core/Core.kt            tek doğruluk kaynağı: köprü yaşam döngüsü, olay işleme,
                          gönderme, kota yönetimi, StateFlow'lar
  core/Db.kt              SQLite şeması ve sorgular
  service/WaService.kt    ön plan servisi + olay döngüsü
  ui/                     Compose ekranları (eşleştirme, sohbetler, sohbet,
                          durum, gruplar, ayarlar, arama, medya görüntüleyici)
```

Köprü yüzeyi bilinçli olarak dar: JNI'den yalnızca `String/Int/Long/Boolean`
geçer, olaylar JSON olarak tek bir kuyruktan okunur. Bu, whatsmeow'un Go
tipleri değiştikçe Kotlin tarafının kırılmasını engeller.

## Depolama kotası

Varsayılan **200 MB**. Aşıldığında en eski medya dosyaları silinir (veritabanı
kaydı ve meta veri kalır, medya yeniden indirilebilir). Sınır Ayarlar > Depolama
bölümünden 100 MB – 2 GB arasında değiştirilebilir; her indirme/gönderim
sonrasında ve uygulama açılışında uygulanır.

## Android 8 uyumluluğu (önemli)

- Cihaz SQLite'ı **3.19** olabilir: `UPSERT` ve `json_set` kullanılmaz; tüm
  yazmalar `INSERT OR IGNORE` + `UPDATE` ile yapılır.
- `SQLiteDatabase` asla `use {}` ile kapatılmaz (paylaşılan bağlantı havuzunu
  kapatır ve eşzamanlı okuyucuları çökertir).
- Cursor okumaları NULL'a dayanıklıdır; bozuk satırlar açılışta temizlenir.
- Bağlantı kurulumu `Store.ID` üzerinden yapılır, `IsLoggedIn()` üzerinden
  değil: ikincisi bağlantı kurulana kadar `false` döner ve geçerli oturumda
  bile QR kanalı açmaya çalışıp kalıcı "bağlantı yok" durumuna yol açar.

## Kurulum notu

`adb install -r` **oturumu korur**; `pm clear` yalnızca kullanıcı çıkış yapmak
istediğinde çalıştırılmalıdır. Yeniden derleyip kurmak eşleştirmeyi bozmaz.

## Testler

```bash
go test ./wabridge/ -v       # 11 normalizasyon testi
./gradlew :app:assembleDebug # derleme doğrulaması
```

Emülatörde arayüzü veri olmadan denemek için (yalnızca debug derlemesi):

```bash
adb shell am start -n net.wp.client/.MainActivity --ez demo true
```

## Uyarı

Bu istemci resmî WhatsApp uygulaması değildir ve WhatsApp kullanım şartlarına
aykırıdır. Bağlı cihaz olarak çalıştığı için ana telefonundaki uygulama
etkilenmez, ancak hesap kısıtlaması riski gerçekçidir — ilk denemeleri kritik
olmayan bir numarada yap.

## Lisans

MIT — bkz. [LICENSE](LICENSE).
