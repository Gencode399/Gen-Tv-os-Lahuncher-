# Gen TV OS

Android TV (Android 9 ve üstü) için tvOS 27 tarzında bir ana ekran: Sıvı Cam arayüz, akışkan animasyonlar, Denetim Merkezi, klasörler, uygulama değiştirici, profiller, telefonla kurulum ve **Gen Sinema**.

## Tanıtım filmi

[![Gen TV OS tanıtım filminden kareler](design/film/preview.webp)](https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/releases/tag/film-1)

60 saniye, 4K, saniyede 60 kare. **[İzle ve indir](https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/releases/tag/film-1)**

Ekranlardaki her görüntü çalışan uygulamadan kare kare alındı. Modeller Sculta ile, ışık ve cam kendi işleyicimizle (`film/render`), müzik Python ile yapıldı. Ekrandaki filmler Blender Foundation'ın açık filmleridir (CC BY); listesi sürüm sayfasındadır.

## Yapı

| Bölüm | Dil | Yer |
| --- | --- | --- |
| Arayüz, ayarlar, kurulum, sinema | Kotlin | `app/src/main/java/tv/gen/os` |
| Erişilebilirlik hizmeti, eşleştirme sunucusu, PIN ve hesap şifreleme | Java | `.../os/system` |
| QR kodu, renk çıkarma, yazım hatalarını hoş gören arama | Rust | `native/rust` |
| Cam çizimi (aşağıda) | C++, Kotlin, AGSL | `native/cpp`, `.../os/glass` |
| Nuvio kaynak eklentileri için kapalı JavaScript odası | C++ (QuickJS-ng) | `native/cpp/script.cpp` |
| Simge, ses ve dil üretimi | Python | `tools` |

Arayüz Compose veya hazır bir cam kütüphanesi kullanmaz. Tek dış bağımlılık, video için AndroidX Media3'tür.

## Sıvı Cam motoru

Kalite yalnızca görünümü belirler ve her televizyonda dördü de seçilebilir. Camı kimin hesapladığı ayrı bir karardır:

| Motor | Nasıl | Nerede |
| --- | --- | --- |
| Gölgelendirici | Her piksel, her karede (AGSL) | Android 13 ve üstü, grafik yongası yetişiyorsa |
| Ağ | Küçük bir görüntü üzerinde bükülen noktalar | Android 10 ve üstü, zayıf yongalar |
| İşlemci | Aynı optik, C++ | Android 9 |

Kareler sürekli gecikirse önce daha hafif motora geçilir; seçtiğin görünüm değişmez. Yalnızca **Otomatik** kalitede, bu da yetmezse görünüm bir basamak sadeleşir.

## İzinler tek seferde

TV'nin kendi **Ayarlar > İzinler** akışı, televizyonun ADB hizmetine `127.0.0.1:5555` üzerinden bağlanır. Telefon companion'ı ise aynı korumalı ayarları TV'nin ağ ADB hizmetine kendi istemcisiyle bağlanarak uygulayabilir; TV yalnızca telefonun anahtar isteğini onaylar. Korumalı ayarlar, varsayılan ana ekran, erişilebilirlik hizmeti, klavye, Rahatsız Etmeyin, ekran koruyucu ve güncelleme kurma bu yollarla ayarlanır. Hata ayıklamayı yalnızca kabloyla veya TLS eşleştirmeyle sunan televizyonlarda telefonun ağ ADB yolu kullanılamaz; TV'deki elle yapılan adımlar kullanılabilir. TLS kablosuz eşleştirme desteklenmez.

## Telefon companion'ı

Aynı Gen OS Çekirdeği, Gen Cinema kaynakları ve Media3 oynatıcı iki APK'da da vardır: `app-tv-*.apk` televizyon için, `app-phone-*.apk` telefon için. Telefon ve TV aynı yerel ağa bağlıyken telefonda **Televizyonu bul** seçilir; TV'deki Glass onay penceresi kabul edilir. Keşif ve komutlar yerel ağda kalır, hesap parolaları companion'a gönderilmez.

Telefon, Gen Sinema'yı açabilir, doğrudan HLS/DASH veya film adresi oynatabilir, TV kumandasını kullanabilir ve ADB kurulumunu telefonun kendi bağlantısıyla yapabilir. TV'deki onay penceresi erişilebilirlik hizmetiyle başka bir uygulamanın üzerinde de açılır; hizmet kapalıysa Gen TV OS'ın kendi penceresine geçer. Ağ ADB'si ve TV'nin anahtar onayı gerekir; TLS kablosuz eşleştirme bu betada desteklenmez.

## Klavye

Gen Klavye, bütün uygulamalarda kullanılabilen sıvı cam bir ekran klavyesidir (**Ayarlar > Genel > Klavye**). Yazılanları saklamaz.

## Derleme

Gerekenler: JDK 21, Android SDK 36, NDK 29.0.14206865, CMake ve Rust.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
./gradlew :app:assembleTvDebug :app:assemblePhoneDebug
adb install app/build/outputs/apk/tv/debug/app-tv-debug.apk
adb install app/build/outputs/apk/phone/debug/app-phone-debug.apk
```

Her gönderimde GitHub Actions testleri çalıştırır, TV ve telefon APK'larını derler; Android TV 9 ile 14 emülatörlerinde kumandayla, Android 14 telefon emülatöründe parmakla ve phone companion smoke testiyle ekranları gezip görüntülerini kaydeder. APK'lar çalışmanın **Artifacts** bölümündedir (`gen-tv-os-debug`, `gen-tv-os-phone-debug`).

## Özelleştirme

| Yer | Seçenekler |
| --- | --- |
| Görünüm | Açık, koyu veya otomatik tema; yazı boyutu; hareket tarzı (sakin, akışkan, oyuncu) |
| Sıvı Cam | Opaklık, buğu, kırılma, kenar ışığı, kalite |
| Altyazılar | Dört hazır stil; yazı tipi, boyut, renk, arka plan |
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

TV arayüzü hep yataydır ve 16:9 dışındaki ekranlarda ortalanır. Telefon companion'ı ise dokunma için ayrı, daha büyük düğmeler ve kaydırılabilir kartlar kullanır; TV APK'sını telefona kurmak companion'ın yerine geçmez.

## Sürüm yayınlama

Uygulama içi güncelleme, her sürümün aynı anahtarla imzalanmasını ister. Anahtar bir kez oluşturulur ve depoya **konmaz**:

```sh
keytool -genkeypair -keystore gen.jks -alias gentv -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 gen.jks
```

1. GitHub'da **Settings > Secrets and variables > Actions** altında `GEN_KEYSTORE_BASE64` (yukarıdaki çıktı) ve `GEN_KEYSTORE_PASSWORD` ekle.
2. `gen.jks` dosyasını yedekle. Kaybolursa kurulu uygulamalar bir daha güncellenemez.
3. `git tag v0.1.0 && git push origin v0.1.0` imzalı TV ve telefon APK'larını yayınlar.

Adında `-` olan etiketler (`v0.1.0-beta.1`) anahtar istemeden, geçici anahtarla imzalı bir **ön sürüm** yayınlar. Uygulama içi güncelleme ön sürümleri görmez; yenisini kurmadan önce eskisi kaldırılmalıdır. Ön sürümde TV ve telefon için ayrı dosyalar bulunur.

## Diller

81 dil seçilebilir. İngilizce ve Türkçe tamdır; telefon companion'ında da bu iki dil tamdır. Almanca, Arapça, Çince, Fransızca, İspanyolca, İtalyanca, Japonca, Korece, Portekizce ve Rusçada menüler çevrilidir, bazı uzun açıklamalar İngilizcedir. Öbür dillerde yalnızca Android'in kendi çevirilerinden alınan terimler vardır, yeni companion metinleri dahil kalanı İngilizce görünür. Eklemek için `tools/strings.<dil>.tsv` dosyasını düzenleyip `tools/i18n.py` çalıştır.

Arapça, Farsça, İbranice ve Urducada düzen sağdan sola aynalanır. Ekran klavyesi Latin, Kiril, Yunan, Arap ve İbrani harflerini içerir; öbür yazılar için telefon ya da gerçek klavye kullanılır.

## Android'in sınırları

- Denetim Merkezi'nin başka uygulamaların üzerinde açılması için erişilebilirlik izni gerekir. Bazı televizyonlar Ana Ekran tuşunu uygulamalara iletmez; bu durumda ayarlardan Geri tuşu seçilebilir.
- Wi-Fi, ekran ve Bluetooth ayarları televizyonun kendi ekranını açar. Android bunları normal uygulamalara kapatır.
- Çoğu televizyonda fabrika ana ekranının önceliği daha yüksektir ve Gen TV OS seçilse bile Ana Ekran tuşu onu açar. Gen TV OS bunu fark eder; erişilebilirlik izni verilmişse tuşu kendisine yönlendirir (**Ayarlar > Genel**).

## Gen Sinema

Kendi hesapların ve eklentilerin için bir oynatıcıdır, video kaynağı içermez. Stremio hesabı QR ile Stremio'nun kendi sayfasından bağlanır. Stremio protokolünü konuşan eklentiler adresle eklenir. Yalnızca doğrudan bağlantılar oynatılır, torrent desteklenmez.

`cinema/Stream.kt` oynatmadan önce adresin arkasında ne olduğuna bakar (HLS, DASH, dosya), çünkü birçok sunucu listesini uzantısız adreslerin arkasına koyar. Eklentinin verdiği başlıklar, tarayıcı kimliği ve sunucunun çerezleri oynatıcıya aktarılır. Bir kaynak başlamazsa aynı yerden sıradaki denenir. Oynatıcı (`PlayerPage.kt`, `PlayerParts.kt`) tvOS 27'nin yerleşimini izler; filmin üzerindeki cam, görüntünün küçük kopyalarına bakar.

**Nuvio** hesabı QR ile Nuvio'nun kendi sayfasından bağlanır; resmî sunucunun açık protokolü kullanılır, kod kopyalanmamıştır. Hesaptaki profil seçilince eklentiler, kaynak eklentileri, kitaplık ve kalınan yerler gelir; burada izlenenler hesaba geri yazılır. Kaynak eklentileri (JavaScript) dosya sistemi ve sistem erişimi olmayan bir odada çalışır, ev ağındaki adreslere ulaşamaz. CloudStream (`.cs3`) depoları desteklenmez.

**Plex, Jellyfin ve Emby** kendi sunucundaki filmleri, dizileri ve kaldığın yerleri getirir. Plex, Plex'in kendi sayfasında onaylanır. Jellyfin ev ağında kendiliğinden bulunur ve Hızlı Bağlan koduyla bağlanır; Emby adres, ad ve parola ister. Form televizyondan yerel ağda, şifresiz HTTP ile sunulur; televizyon parolayı saklamaz, yalnızca sunucunun verdiği anahtarı şifreli tutar. Bir filmin sayfasında sunucular, eklentiler ve kaynak eklentileri birlikte görünür.

## Gen OS Çekirdeği

`core/Core.kt` sistemin bütün parçalarını (cam ve hareket, ayarlar, profiller, ses, uygulamalar, izinler, ağ, görseller, hesaplar) birer hizmet olarak tanır. Sırayı Rust çıkarır (`native/rust/src/kernel.rs`); ilk görüntü için gerekenler hemen, kalanlar arka planda başlar. Duran hizmet yeniden denenir, bellek azalınca hepsinden geri istenir. Durumu **Ayarlar > Genel > Gen OS Çekirdeği** gösterir.

Animasyonları Rust yürütür (`motion.rs`): Kotlin, hareket eden her şeyi her karede tek çağrıyla ortak bellekten verir. Hafif cam motorunun ağını C++ hesaplar (`native/cpp/net.cpp`).

### Bellek ve optimizasyon

`core/Boost.kt`, ayrı bir **Gen Boost** ekranı olmadan çekirdeğin bellek ve hız parçasıdır. Temizlik ve cihaz ayarı otomatik olarak Gen OS Çekirdeği içinde çalışır; görünüm ve animasyonlar Rust/C++ tarafında paylaşılır.

- Bellek azaldığında Gen'in önbelleği temizlenir ve kullanılmayan arka plan uygulamaları Android'in izin verdiği ölçüde durdurulur. Ekrandaki uygulama, çalan müzik, klavyeler, VPN'ler, erişilebilirlik hizmetleri ve "Asla kapatma" listesi korunur.
- Cihazın işlemci ve bellek sınıfına göre otomatik kalite ve optimizasyon uygulanır. Android 14 ve sonrasında başkalarını kapatma izni yoksa çekirdek yalnızca kendi belleğini temizler.
- Ayrı bir Boost menüsü yoktur; durum **Ayarlar > Genel > Gen OS Çekirdeği** içinde izlenir.

## Kısıtlamalar

İlk profil cihazın sahibidir. PIN'i varsa öbür profillerde uygulama engelleyebilir ve bir profili çocuk profili yapabilir: orada Gen Sinema yoktur, Ayarlar PIN ister. Kısıtlamalar Gen TV OS içinde geçerlidir; başka bir uygulama engellenen uygulamayı yine açabilir.

## Teşekkür

Inter (SIL OFL 1.1), Phosphor Icons (MIT), QuickJS-ng (MIT), cheerio (MIT), crypto-js (MIT), Android Open Source Project çevirileri, LineageOS üzerinden (Apache 2.0), AndroidX Media3 (Apache 2.0). Duvar kâğıtlarını büyütmek için Real-ESRGAN (BSD 3-Clause) ve ncnn (BSD 3-Clause) kullanıldı. Lisans metinleri: `third_party`.

Apple ile bağlantılı değildir. tvOS, Apple Inc. şirketinin ticari markasıdır.
