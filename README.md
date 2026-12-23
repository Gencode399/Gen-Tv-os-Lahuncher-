# Gen TV OS

Android TV (Android 9 ve üstü) için tvOS 27 tarzında bir ana ekran: Sıvı Cam arayüz, akışkan animasyonlar, Denetim Merkezi, klasörler, uygulama değiştirici, profiller, telefonla kurulum ve **Gen Sinema**.

## Yapı

| Bölüm | Dil | Yer |
| --- | --- | --- |
| Arayüz, ayarlar, kurulum, sinema | Kotlin | `app/src/main/java/tv/gen/os` |
| Erişilebilirlik hizmeti, eşleştirme sunucusu, PIN ve hesap şifreleme | Java | `.../os/system` |
| QR kodu, renk çıkarma, yazım hatalarını hoş gören arama | Rust | `native/rust` |
| Android 9-12 için cam çizimi | C++ | `native/cpp` |
| Android 13 ve üstü için cam çizimi | AGSL | `.../os/glass/ShaderLens.kt` |
| Simge, ses ve dil üretimi | Python | `tools` |

Arayüz Compose veya hazır bir cam kütüphanesi kullanmaz. Tek dış bağımlılık, video için AndroidX Media3'tür.

## Derleme

Gerekenler: JDK 21, Android SDK 36, NDK 29.0.14206865, CMake ve Rust.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Her gönderimde GitHub Actions testleri çalıştırır, APK'yi derler ve Android TV 9 ile 14 emülatörlerinde kumandayla, Android 14 telefon emülatöründe parmakla ekranları gezip görüntülerini kaydeder. APK, çalışmanın **Artifacts** bölümündedir (`gen-tv-os-debug`).

## Özelleştirme

| Yer | Seçenekler |
| --- | --- |
| Görünüm | Açık, koyu veya otomatik tema; yazı boyutu; hareket tarzı (sakin, akışkan, oyuncu) |
| Sıvı Cam | Opaklık, buzlanma, kırılma, kenar ışığı, kalite |
| Simgeler | Renkli, koyu, saydam, tek renk; köşe yuvarlaklığı, adlar, odak efekti ve boyutu |
| Duvar kâğıdı | 12 manzara; saatlik, günlük veya günün ışığına göre değişim; bulanıklık, karartma |
| Ana Ekran | Klasörler, sütun sayısı, Dock camı, saat, gizli uygulamalar |
| Ekran koruyucu | Manzara seçimi, karışık sıra, saat ve yer adı |

En sık kullanılanlar Denetim Merkezi'nin **Görünüm** sekmesindedir. Ana Ekran tuşuna iki kez basmak uygulama değiştiriciyi açar. Android, uygulamaların ekran görüntüsünü ana ekranlara vermediği için kartlarda uygulamanın kendi görseli kullanılır.

## Duvar kâğıtları

Resimler bu proje için yapay zekâ ile üretildi, sonra Real-ESRGAN ile 7680 x 4320'ye büyütüldü (`tools/upscale.py`, `wallpapers.yml`). Ana ekran 4K kopyayı kullanır. Ekran koruyucu, arayüzü 4K çizen cihazlarda 8K resmin içine doğru uçar. Kaynaklar `design/wallpapers`, sonuçlar `app/src/main/assets/wallpapers` klasöründedir.

## Dokunmatik ekran

Kumanda ve parmak aynı anda desteklenir; son kullanılana göre odak vurgusu görünür veya gizlenir.

| Hareket | İşlev |
| --- | --- |
| Dokun | Aç |
| Basılı tut | Uygulama menüsü (taşı, gizle, bilgi) |
| Yukarı veya yana kaydır | Uygulamalar, ayarlar, afişler |
| Üst kenardan aşağı kaydır | Denetim Merkezi |
| Yan kenardan içeri kaydır veya cam geri düğmesi | Geri |
| Oynatıcıda bir kez dokun | Denetimler; çubuktan süre seçilir |
| Oynatıcıda sağa, sola veya ortaya çift dokun | 10 saniye ileri, geri veya duraklat |

Arayüz hep yataydır ve 16:9 dışındaki ekranlarda ortalanır. Ölçüler televizyon için çizildiğinden telefonlarda düğmeler küçük kalır; tablet ve dokunmatik televizyonlar daha uygundur.

## Sürüm yayınlama

Uygulama içi güncelleme, her sürümün aynı anahtarla imzalanmasını ister. Anahtar bir kez oluşturulur ve depoya **konmaz**:

```sh
keytool -genkeypair -keystore gen.jks -alias gentv -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 gen.jks
```

1. GitHub'da **Settings > Secrets and variables > Actions** altında `GEN_KEYSTORE_BASE64` (yukarıdaki çıktı) ve `GEN_KEYSTORE_PASSWORD` ekle.
2. `gen.jks` dosyasını yedekle. Kaybolursa kurulu uygulamalar bir daha güncellenemez.
3. `git tag v0.1.0 && git push origin v0.1.0` imzalı APK'yi yayınlar.

Adında `-` olan etiketler (`v0.1.0-beta.1`) anahtar istemeden, geçici anahtarla imzalı bir **ön sürüm** yayınlar. Uygulama içi güncelleme ön sürümleri görmez; yenisini kurmadan önce eskisi kaldırılmalıdır.

## Diller

81 dil seçilebilir. İngilizce ve Türkçe tamdır. Almanca, Arapça, Çince, Fransızca, İspanyolca, İtalyanca, Japonca, Korece, Portekizce ve Rusçada menüler çevrilidir, bazı uzun açıklamalar İngilizcedir. Öbür dillerde yalnızca Android'in kendi çevirilerinden alınan terimler vardır, kalanı İngilizce görünür. Eklemek için `tools/strings.<dil>.tsv` dosyasını düzenleyip `tools/i18n.py` çalıştır.

Arapça, Farsça, İbranice ve Urducada düzen sağdan sola aynalanır. Ekran klavyesi Latin, Kiril, Yunan, Arap ve İbrani harflerini içerir; öbür yazılar için telefon ya da gerçek klavye kullanılır.

## Android'in sınırları

- Denetim Merkezi'nin başka uygulamaların üzerinde açılması için erişilebilirlik izni gerekir. Bazı televizyonlar Ana Ekran tuşunu uygulamalara iletmez; bu durumda ayarlardan Geri tuşu seçilebilir.
- Wi-Fi, ekran ve Bluetooth ayarları televizyonun kendi ekranını açar. Android bunları normal uygulamalara kapatır.
- Çoğu televizyonda fabrika ana ekranının önceliği daha yüksektir ve Gen TV OS seçilse bile Ana Ekran tuşu onu açar. Gen TV OS bunu fark eder; erişilebilirlik izni verilmişse tuşu kendisine yönlendirir (**Ayarlar > Genel**).

## Gen Sinema

Kendi hesapların ve eklentilerin için bir oynatıcıdır, video kaynağı içermez. Stremio hesabı QR ile Stremio'nun kendi sayfasından bağlanır. Stremio protokolünü konuşan eklentiler adresle eklenir. Yalnızca doğrudan bağlantılar oynatılır, torrent desteklenmez. Plex, Emby ve Jellyfin henüz yoktur.

## Teşekkür

Inter (SIL OFL 1.1), Phosphor Icons (MIT), Android Open Source Project çevirileri, LineageOS üzerinden (Apache 2.0), AndroidX Media3 (Apache 2.0). Duvar kâğıtlarını büyütmek için Real-ESRGAN (BSD 3-Clause) ve ncnn (BSD 3-Clause) kullanıldı. Lisans metinleri: `third_party`.

Apple ile bağlantılı değildir. tvOS, Apple Inc. şirketinin ticari markasıdır.
