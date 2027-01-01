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
