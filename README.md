# Klinik Kanıt (TIP-CLAUDE)

Hekimler için Android uygulaması: klinik soruyu PubMed'de arar; kılavuz, meta-analiz ve RCT'leri kaynak gösterilen, yapılandırılmış alıntılarla özetler. Kotlin, Jetpack Compose, Material 3; karanlık mod sistem ayarını izler. Android 8.0 ve üzeri.

> Literatür tarama aracıdır, tıbbi cihaz değildir. Doz ve tedavi kararından önce özgün kaynağı ve güncel KÜB'ü doğrulayın.

## APK'yı telefona indirme

1. Tarayıcıda GitHub'a **giriş yapın** (artifact indirmek için gerekir).
2. [Actions](../../actions/workflows/android-build.yml) sayfasında en üstteki yeşil ✓ çalıştırmayı açın.
3. En alttaki **Artifacts** bölümünden `app-debug.apk` dosyasına dokunun.
4. İndirilen dosyayı açın, istenirse "bu kaynaktan yüklemeye izin ver" seçeneğini onaylayın.

Yeni sürüm eskisinin üzerine kurulur. Artifact'ler 90 gün saklanır; süresi dolarsa aynı sayfadan **Run workflow** ile yeniden derleyin.

## Nasıl çalışır

| Kaynak | Kullanım |
|---|---|
| PubMed E-utilities | Arama ve makale kayıtları; yayın tipi, güncelleme, düzeltme ve geri çekme bildirimleri |
| PubMed Central | Yayıncının izin verdiği ilk 6 kılavuzun tam metni |
| Crossref | DOI'nin gerçekten o makaleye ait olduğunun doğrulanması, geri çekme denetimi |
| OpenAlex (isteğe bağlı) | Atıf sayısı ve ikinci geri çekme denetimi; ücretsiz anahtar ister |

**Uydurma önleme:** Uygulamada metin üreten yapay zekâ yoktur. Cümleler kaynaktan birebir seçilir; n, p, güven aralığı, NNT ve GRADE yalnızca metinde açıkça yazıyorsa gösterilir. Veri yoksa "doğrulanmış güncel veri bulunamadı" yazılır. Geri çekilmiş yayınlar özete alınmaz.

**Çapraz doğrulama:** Aynı ilaç ve birim için dozlar, aynı ilaç ve sonlanım için etki yönü karşılaştırılır. "Mutabakat" en az 3 bağımsız kaynak gerektirir; ortak ilk/son yazarlı veya aynı kurumlu yayınlar tek kaynak sayılır. Başka bir ilaçla karşılaştıran veya birleşik sonlanım bildiren cümlelerden etki yönü çıkarılmaz.

### Bilinen sınırlar

- Alıntılar kaynağın dilindedir (çoğunlukla İngilizce); dozlarda çeviri hatası riski alınmamıştır.
- UpToDate, Sağlık Bakanlığı ve kurum sitelerinin ücretsiz resmî API'si yoktur: uygulama bunları okumaz, yalnızca bağlantı verir. Kılavuzlar PubMed'de dizinlendikleri ölçüde bulunur.
- Sınıflama ve karşılaştırma kural tabanlıdır; endikasyon ve popülasyon farkını değerlendirmez. Bir meta-analiz ile içerdiği RCT bağımsız sayılabilir.
- Türkçe terimler [sözlükle](app/src/main/java/com/klinikkanit/app/domain/ClinicalDictionary.kt) çevrilir; sözlükte olmayan sözcük ekranda bildirilir.

## API anahtarları (isteğe bağlı)

En güvenlisi, uygulamadaki **Ayarlar** bölümüne girmektir; anahtar yalnızca cihazda kalır.

Derlemeye gömmek için `NCBI_API_KEY` ve `OPENALEX_API_KEY` adlarıyla **Settings → Secrets and variables → Actions** altına ekleyin. Bu depo herkese açık olduğundan APK'yı indiren biri gömülü anahtarı çıkarabilir.

## Geliştirme

```
./gradlew testDebugUnitTest assembleDebug
```

- `domain/` sorgu, metin çıkarımı, çapraz doğrulama (saf Kotlin) · `data/` servisler ve XML · `ui/` ekranlar
- `android-build.yml` her push'ta test eder ve APK üretir. `device-test.yml` elle çalıştırılır; emülatörde canlı PubMed araması yapar.
- `app/debug.keystore` standart parolalı debug anahtarıdır; güncellemeler aynı imzayla kurulsun diye depodadır. Mağaza yayını için kullanılmamalıdır.
