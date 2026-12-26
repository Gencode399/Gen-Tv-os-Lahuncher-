Deneme sürümü. Android TV için Gen TV OS ve dokunmatik telefonlar için Gen TV OS Phone olmak üzere iki APK içerir.

**Yenilikler**
- Telefon companion'ı aynı Gen OS Çekirdeği, Gen Cinema kaynakları ve Media3 oynatıcıyı kullanır.
- Telefon ve TV aynı yerel ağa bağlıyken keşif, Glass Accept/Deny penceresi, TV kumandası ve film açma çalışır.
- Telefon ADB kurulumunu kendi ADB istemcisiyle yapar; TV yalnızca anahtar isteğini onaylar. TV'nin kendi kurulum akışı da korunur.
- Gen Boost'ın ayrı ekranı kaldırıldı; bellek temizliği ve cihaz optimizasyonu Gen OS Çekirdeği içinde çalışır.
- Telefon ekranları dokunma için büyütüldü; ortak Liquid Glass motoru, Inter tipi ve kayan glass dock kullanılır.
- Kitaplık, arama ve bölüm listeleri görünür pencereyle oluşturulur; Android memory-trim sinyali Glass ve görüntü önbelleğini temizler.
- Telefon ve TV oynatıcılarında aynı origin kuralı, daha doğru süre gösterimi ve arka planda oynatıcı kontrolü bulunur.
- Animasyon ve kaydırma sırasında kare zamanlaması izlenir; yavaş donanımlarda Glass maliyeti kademeli olarak azaltılır.

**Kurulum**
1. TV'ye `gen-tv-os-*.apk`, telefona `gen-tv-os-phone-*.apk` dosyasını kurun.
2. İki cihazı aynı yerel ağa bağlayın. Telefonda **Televizyonu bul** seçip TV'deki isteği onaylayın.
3. Alt sekmelerden Gen Cinema içeriklerine göz atabilir, **Video ekle** ile bir film/HLS/DASH adresi yazabilir; TV kumandasını ve ADB kurulumunu **Gen TV** veya **Library** sekmesinden kullanabilirsiniz.

**Bilinmesi gerekenler**
- Bu ön sürüm geçici bir anahtarla imzalıdır. Kararlı sürüme geçmeden önce eski sürümü kaldırmanız gerekebilir.
- Telefonla ADB kurulumunda TV'de ağ ADB'sini (genellikle port 5555) etkinleştirin ve telefonun anahtar isteğini kabul edin. TV'nin kendi kurulumunda televizyonun ADB hizmetini kullanabilirsiniz. TLS kablosuz eşleştirme bu betada desteklenmez.
- Companion'ın başka bir uygulamanın üzerinde açılması için TV'de erişilebilirlik izni gerekir; izin yoksa Gen TV OS'ın kendi penceresine geçer.
- Android TV 9 ve 14 ile Android 14 telefon emülatörlerinde otomatik testler çalıştırılır. Plex gerçek bir hesapla henüz denenmedi; CloudStream depoları ve torrent bağlantıları desteklenmez.
