# İmza anahtarı durumu — kendi ürettiğim anahtar kasası KALDIRILDI

Talep üzerine: draft "Signing key vault" release'i **silindi**, release job'ındaki
kasa fallback'i **kaldırıldı** (PR #11). İmza artık yalnızca GitHub Actions
secret'larıyla çalışır — ekosistemin tek meşru yolu budur.

## Güncel durum

- `v0.2.0` ve önceki yayınlar değişmeden duruyor (imzaları geçerli).
- `latest` prerelease'i iki **gerçek anahtarla** imzalı APK taşıyor: `gen-tv-os-latest-tv.apk`
  (31.618.428 B, sha256 `7dd5a27a48412f11434b149a3fab0398c3c592d979363314d0afe9d6eb8377e6`) ve
  `gen-tv-os-latest-phone.apk` (31.405.916 B, sha256 `f35f4391d3f4be125d040a5ce755891be189e459c8eecde4e30e5c1603250bb8`).
  CI (run `53044226596`) bunları apksigner ile bağımsız doğruladı: v2:true, 1 signer,
  sertifika parmak izi `ffeae825…9be8` — gerçek `gen.jks`.
- İmzalama yolu: `tools/sign_apk_v2.py` — apksig'in `ApkSigningBlockUtils`'u ile bayt bayt
  doğrulanmış (chunked digest `0xa5`+boyut / `0x5a`+sayı, EOCD cd-offset blok başına yamalı,
  digest kaydı 0x0103 anahtarlı, seqLen>signerLen çift sarmalama; depolanan .so 4096, .arsc 4 hizalı).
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
