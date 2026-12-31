# İmza anahtarı durumu — kendi ürettiğim anahtar kasası KALDIRILDI

Talep üzerine: draft "Signing key vault" release'i **silindi**, release job'ındaki
kasa fallback'i **kaldırıldı** (PR #11). İmza artık yalnızca GitHub Actions
secret'larıyla çalışır — ekosistemin tek meşru yolu budur.

## Güncel durum

- `v0.2.0` ve önceki yayınlar değişmeden duruyor (imzaları geçerli).
- Sonraki **sabit** etiket (`v0.2.1`+), iki secret set edilmeden bilinçli olarak
  FAIL olur: `GEN_KEYSTORE_BASE64 is not set` — bu zayıflatılmış bir kontrol değil,
  README'deki tasarımın kendisi.
- Beta etiketleri ve debug/test APK'ları etkilenmez (geçici anahtar/derleme anahtarı).

## Yayın ekosistemini çalıştırmak için (2 dakika, yalnız siz yapabilirsiniz)

1. <https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/settings/secrets/actions>
2. `GEN_KEYSTORE_BASE64` → bu klasördeki **`gen-jks-base64.txt`** içeriği
3. `GEN_KEYSTORE_PASSWORD` → **`.release-key-password`** içeriği
4. Buraya "ekledim" yazın → ben `v0.2.1` etiketini koyup imzalı yayınlandığını
   izlerim (release job'ı artık anahtar+şifreyi Gradle'dan ÖNCE openssl ile doğrular).

## Dosyalar (bu klasörde, repoya ASLA eklenmez — .gitignore kapsıyor)

| Dosya | İçerik |
| --- | --- |
| `gen.jks` | RSA-4096 imza anahtarı (alias `gentv`, 10000 gün) — v0.1.0/v0.2.0'ı imzalayan anahtar |
| `.release-key-password` | Keystore şifresi |
| `gen-jks-base64.txt` | Secret'a yapıştırılacak base64 |

`gen.jks` **tek kopyadır**: kaybedilirse kurulu uygulamalar güncelleme kabul etmez.
Secret'lar eklendikten sonra bile bu dosyaları güvenli bir yere yedekleyin.
