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
| Genişletilmiş Atmos/passthrough | ExoPlayer ses yol takibi | `cinema/PlayerPage.kt` |
| Uyku zamanlayıcı/ekran kapatma | ControlCenter içinde sistem kontrolleri | `control/SystemControls.kt` |

## Bu turda eklenen hareket tasarımı

- TV: basit push/pop artık yönlü — sayfa geldiği yönden kayar, altındaki sayfa
  geriye çekilip gölgelenir; dikdörtgen-morph `pour` aynen korundu.
- Telefon: her sayfa yönüyle gelir (ileri sağdan, geri soldan, sekmeler yerinde);
  dok, Top 10, kartlar ve basılı-tutma menüsü referans görsellerin ölçüleriyle.
- Tümü tek spring saatinde (Rust exact-solution) — bir kare düşse yol bozulmaz.
