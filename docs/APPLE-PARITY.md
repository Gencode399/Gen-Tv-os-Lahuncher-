# tvOS özellik eşlemesi — Apple'dakinden Gen'e

tvOS 26 özellikleri tek tek araştırıldı ve Gen TV OS'a kendi markasıyla uyarlandı.
Tablo, her satırın bu depodaki karşılığını gösterir.

| tvOS / Apple TV | Gen TV OS karşılığı | Nerede |
| --- | --- | --- |
| Liquid Glass malzemesi (tvOS 26) | GlassPanel + ShaderLens/MeshLens + Liquid havuzu; gerçek refraction+blur | `glass/` |
| Kontrol Merkezi (TV tuşuna basılı tut) | ControlCenter: dört sekme, cam plakalar, sahne camdan kırılır | `control/ControlCenter.kt` |
| Kullanıcı profilleri, uyandığında profil seçimi | Profiles + ProfilePage + kilitli profil guard'ı | `core/Profiles.kt`, `home/ProfilePage.kt` |
| Aerial ekran koruyucular, klip seçimi | Gen Dream + DogSaver + Backdrop duvar kağıtları | `system/`, `home/DogSaver.kt` |
| App Store / Arcade | Gen Store: imzalı F-Droid kataloğu, çözümleme+installable | `store/` |
| Siri Remote yerine klavye | GenKeyboard IME + uzak ADB kurulumu | `keyboard/` |
| Altyazı/erişilebilirlik | Captions, canlı altyazı ayarları | `cinema/Captions.kt` |
| Up Next / Continue Watching | History + Continue Watching rafı (TV+telefon) | `cinema/History.kt` |
| Top 10 listeleri (numaralı) | TV raf'ları + telefon `MobileTopRow`/`MobileRankCard` | `phone/MobileViews.kt` |
| Channels & Apps | Eklenti kaynakları Kanallar plakaları (telefon) | `PhoneActivity.addChannelsSection` |
| Apple TV app portre poster tasarımı | Telefon poster/kart ölçüleri referans görsellerden | `phone/MobileViews.kt` |
| iPhone'u mikrofon/uzaktan yapma | Telefon: QR eşleme, uzaktan kumanda, TV'de aç, ADB | `phone/PhoneLink.kt`, `phone/PhoneActivity.kt` |
| AirPlay — telefon → TV | **Gen Cast**: telefonda oynatılan film tek dokunuşla TV'nin sinemasında oynar (`/gen/play`, token-pair kanalı) | `phone/GenCast.kt`, `system/CompanionService.kt` |

## tvOS 27 (2026) eşlemesi

| tvOS 27 | Gen TV OS karşılığı |
| --- | --- |
| Daha hızlı uygulama açılışı (%30'a dek) | Exact-solution spring saati + `Boost` bellek profili |
| Daha hızlı AirPlay bağlantısı | **Gen Cast** — zaten eşlenmiş token kanalı, tek istek |
| Daha akıcı animasyonlar | Tek Rust animasyon çekirdeği (kare düşse yol bozulmaz) |
| Dynamic Type ile daha büyük metin | Ayarlar'daki metin boyutu (`Ui.text`) zaten sistem çapında |
| Oto-transkript altyazı (EN) | `cinema/Captions.kt` canlı altyazı yolunu sürüyor |
| Smart downloads / Hi-Res Lossless | Store kurulumları; ExoPlayer ses yolu (sıradaki adımlar) |


## Bu turda eklenen hareket tasarımı

- TV: basit push/pop artık yönlü — sayfa geldiği yönden kayar, altındaki sayfa
  geriye çekilip gölgelenir; dikdörtgen-morph `pour` aynen korundu.
- Telefon: her sayfa yönüyle gelir (ileri sağdan, geri soldan, sekmeler yerinde);
  dok, Top 10, kartlar ve basılı-tutma menüsü referans görsellerin ölçüleriyle.
- Tümü tek spring saatinde (Rust exact-solution) — bir kare düşse yol bozulmaz.

## 0.2.4 — Ekosistem turu: Continuity modeli + Renk Dengesi

### Apple'ın cihazlar-arası bağlantı modeli, Gen'deki karşılığı

Araştırma kaynağı: Apple destek dokümanları (AirPlay/Continuity/Handoff güvenlik
sayfaları) ve USENIX/PoPETs akademi incelemeleri. Apple üç hamleyle bağlar; Gen
aynı hamleleri Android'de kurar:

| Apple hamlesi | Ne yapar | Gen karşılığı | Nerede |
| --- | --- | --- | --- |
| Yakınlık duyurusu (BLE advertisement / Bonjour) | Cihaz birbirini görür | UDP keşif paketi (port 47637) | `PhoneLink.discover`, `CompanionService.listen` |
| Sahiplik onayı (iCloud + prompt) | Sahibinden izin | TV ekranındaki onay penceresi + token | `CompanionService.accept/deny` |
| Taşıma (AWDL/TLS) | Yükler gider | Token-korumalı yerel HTTP | `PhoneLink.request`, `CompanionService.serve` |
| **Anlık itme (Handoff)** | Eylem diğer cihaza aynı saniyede düşer | **Olay kanalı: uzun yoklama `/gen/events`** | `core/Ecosystem.kt` |

`core/Ecosystem.kt` tek altyapıdır: her paylaşılan özellik bir **event** basar ve
bir **state** okur; ikinci bir kanal açmaz. Telefon, uygulama yaşarken tek bir
uzun yoklamayı açık tutar (28 s), TV bir şey yaptığında aynı saniyede olay
telefona düşer — Handoff'un kulak modeli.

### Renk Dengesi (tvOS 14.5 Color Balance) — birebir port

| Adım (Apple) | Adım (Gen) |
| --- | --- |
| Ayarlar › Video ve Ses › Renk Dengesi | Ayarlar › Video ve Ses › **Renk Dengesi** (`CalibrationPage`) |
| iPhone'da bildirim çıkar, dokun | TV sayfası olayı basar; telefon **kendiliğinden** kalibrasyon ekranını açar |
| Telefonu ekranın önünde tut (ön kamera ekrana bakar) | `PhoneColorView`: ön kamera, ekran ölçer |
| Parlayan mavi alan içinde renk yamaları | `PatchView`: parlayan alan + 9 yama (beyaz/gri ×2/RGB/CMY) |
| Ölçüm Wi-Fi ile TV'ye döner | `POST /gen/calibrate/sample` (token'lı kanal) |
| Apple TV standartlara göre düzeltir | En küçük kareler (4×4 normal matrisi, Gauss): 3×3 kazanç + offset |
| Sahne karşılaştırması: Use Balanced / Use Original | Kumsal sahnesi soldan sağa ikiye bölünür; sağ yarı düzeltilmiş matrisle |
| Sadece Apple TV çıktısı düzelir, TV ayarları dokunulmaz | `Ecosystem.apply`: yalnız Gen'in kendi Stage'i donanım katmanı + ColorMatrix |

Kamera tarafı: ölçüm öncesi **AE/AWB kilidi** (`PhoneCameraCore.lockMeters`) —
ölçen cihaz ekranı ölçer,metreyi değil. Kararsız okuma (varyans eşiği) ölçüm
sayılmaz, yeniden denenir; karanlık ekranda "yaklaştırın" ipucu.

### Tek kamera çekirdeği

`phone/PhoneCameraCore.kt`: QR okuyucu, avatar kamerası ve renk ölçer artık tek
sınıfı kullanır — açma, yönlendirme, önizleme boyutu, kare teslimi, metering
kilidi, still çekim bir yerde. **İki `start` sırasızdır**: sayfa start() çağırsa
da çağırmasa da yüzey hazır olduğunda görüş açılır — siyah vizör hat sınıfı
kökten kapanır (0.2.3'teki siyah ekranın kökü: `start()` hiç çağrılmıyordu).

### Diğer bu turda

- **Dock kaydırılabilir (TV):** dock artık tüm uygulamaların üzerinde bir
  pencere — parmakla yatay sayfa, oklarla da; alt ızgara pencereyi izler.
  Sıralama taşımaya başlarken dock birinci sayfaya döner (sıra matematiği korunur).
- **Telefon dock'u (sekme çubuğu) kaydırılabilir:** taşan sekmeler yatay kayar,
  seçili sekme ortaya gelür.
- **Demolar kaldırıldı:** telefon boş-kitaplık sahte hero kartı ve klavye
  "deneme" sayfasına ait sahte içerik kaldırıldı; boş durumlar artık dürüst.
  (Not: `TryPage` turun bildiği bir klavye aracıdır, demo değildir — geri yüklendi.)

## 0.2.5 — Gen Cast yeri + telefonun tam tvOS aynası

### Gen Cast artık bir yer
Cast daha önce yalnız uzun-bas menüsünün ve oynatıcıdaki TV düğmesinin arkasında
gizliydi. Artık dock'ta kendi sekmesi var (`phone/GenCast.kt` + `showCast()`):
eşli TV durumu, **Now Playing** (TV'nin ne oynattığı), Oynat/Duraklat-Durdur
taşıması, adresle veya "Devam Et"ten cast, son cast'ler ("Tekrar Cast").
Çekirdek tarafı: `Ecosystem.nowPlaying/nowPlayingState/castStop` tek durum;
`CompanionService` `/gen/status`'a bunu ekler, `/gen/play` onu yazar,
yeni `POST /gen/cast/stop` TV'yi ana ekrana döndürür ve durumu her iki cihazda
aynı saniyede temizler. TV'nin kendi "film" rotası da Now Playing'i günceller.

### CompanionService Core'a katıldı
Keşif/eşleme/cast hattı artık `Os.parts()` içinde kayıtlı bir Core servisidir
(TV lezzeti): bind hatası yutulmaz, Core 5/20/80 sn arayla yeniden başlatır;
dinleyici ölürse soket yeniden bağlanır. Önceden `GenApp`'taki 2 sn'lik
`postDelayed` başlatması ilk bind hatasında bağlantıyı kalıcı öldürüyordu.

### Telefona gelen tvOS ayarları (aynı Prefs, aynı çekirdek)
TV sekmesinde "Bu Telefon": **Profilller** (geçiş + PIN'li profilde PIN ekranı
+ yeni profil), **Görünüm** (tema koyu/açık/otomatik, metin boyutu, hareket
stili, hareketi azalt), **Dil** (TV'nin 80+ dillik menüsünün aynısı, tek kayıt),
**Sürüm/güncelleme** (`Updater` artık lezzete göre doğru APK'yı seçer — telefon
TV APK'sını indirip reddedemez). Telefon açılışı da düzeltildi: çekirdek
hazır değilse ölü hata ekranı yerine "başlatılıyor" durumu + beklemeye devam.

### Doğrulama
`tools/phone.sh` artık Gen Cast sekmesini de gezer (yer + eşleme eylemi);
öncekiler (kişi, kütüphane, doğrudan oynatıcı, arama) aynen korunur.

### Tasarım düzeltmeleri (emülatör görüntülerinden)
İlk koşudaki ekran görüntülerinden iki kusur doğrulandı ve giderildi:
telefon gövdesindeki RecyclerView tutucu kökü WRAP_CONTENT ölçülüyordu —
tam genişlik isteyen buton/kartlar içeriği kadar görünüyordu (`PhoneBody`
kökü artık MATCH_PARENT). Sekme çubuğu hapı da aynı kökten, wrap ölçülmüş
satırı post-layout düzeltme umuduyla sıkışık kalıyordu; satır genişliği
artık yapım anında ekran ölçüsünden deterministik: en az hap genişliği, sekme başına en az
76dp (dar ekranda sıkışma yerine kaydırma), seçili sekme ortaya kayar.

## 0.2.6 — Widgets + AI Studio (Apple özelleştirmesinin tamamı tek çekirdekte)

Apple'ın kişiselleştirme sistemi Gen TV OS'a taşındı: ana ekranda gerçek widget'lar,
telefondan bağlanan herhangi bir AI sağlayıcısı ve kullanıcının kendi görseliyle
widget üretimi.

### Widgets (TV + telefon, aynı kart)
Ana ekrana dock ile ızgara arasına widget rafı geldi (`home.WidgetView`): aynı kart
telefonda ızgara döşemesi, TV'de raf kartı olarak, boyutundan tip çıkararak ölçeklenir.
Türler: **Saat** (yerel saat + tarih, saniyede bir), **Hava Durumu** (Open-Meteo, şehir
adı koordinata çevrilir; ° ve durum sözcüğü 15 dk'da bir yenilenir), **İzlemeye Devam
Et** (geçmişteki film + kapak), **Fotoğraflar** (kullanıcının adresleri arasında 8 sn'de
bir geçiş), **Haberler** (RSS/Atom başlıkları), **Sistem** (çalışan servisler + bellek)
ve **AI kartları**. Rafta kart yoksa raf hiç yer kaplamaz; ızgara kayması (sabit 238)
sadece widget varken uygulanır ve `homeLook()` hash'ine widget durumu dahil olduğundan
sayfa doğru yenilenir. TV'de Ayarlar › Widgets: aç/kapa, mevcutları silme, hazır türleri
ekleme (şehir / görsel adresi / akış adresi sorarak).

### AI: herhangi bir OpenAI-uyumlu sağlayıcı
Ayarlar › Artificial Intelligence ve telefondaki **AI Studio** sekmesi aynı kaydı paylaşır
(`ai.Ai`): API adresi + model + anahtar. Anahtar Android Keystore ile AES/GCM mühürlenerek
cihazda saklanır (`system.Secrets`), ekranda asla değeri gösterilmez; yazılmazsa kayıtlı
anahtar korunur. Hazır ayarlar: OpenAI, OpenRouter, Groq, Ollama (yerel). Bağlantı testi
`GET {base}/models` ile yapılır.

### Widget üretimi: cümle + kullanıcının görseli
Kullanıcı bir cümle yazar ve isterse telefonundan bir fotoğraf seçer. İstek sağlayıcıya
`chat/completions` ile gider; görsel varsa vision modeli görür (cihazda ≤1024px JPEG'e
küçültülür, örneklemeli çözümleme ile bellek güvenli). Modelden yalnızca tek JSON nesnesi
istenir: başlık, alt satır, vurgu rengi, görsel adresi ve — canlı veri gerekiyorsa —
gerçek bir herkese açık JSON API adresi + noktalı yol bağları. Sistem istemi ücretsiz
anahtarsız API'leri (Open-Meteo, CoinGecko, OpenLibrary, Wikipedia, RSS) tercih ettirir;
kullanıcının görseli eklenmişse görsel adresi boş bırakılır ve resim widget'ın kendisine
yerel dosyada saklanır. Sonuç aynı `WidgetSpec` verisidir; yerleşik kartlarla aynı kod
render eder. Telefonda AI Studio'da önizleme gösterilir; "Bu telefona ekle" yerel rafa,
"TV'ye gönder" eşleşmiş TV'ye gönderir (Companion HTTP: `GET /gen/widgets`,
`POST /gen/widgets/add|remove|image` — görsel baytları da taşınır). TV'den de Ayarlar ›
Widgets › AI ile cümleyle üretim yapılabilir.

### Doğrulama
`tools/phone.sh` artık AI Studio sekmesini de gezer (sağlayıcı bölümü + alanlar).
