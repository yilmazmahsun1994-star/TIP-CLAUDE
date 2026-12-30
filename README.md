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

**Uydurma önleme:** Özet ve karşılaştırma ekranlarındaki cümleler kaynaktan seçilir; n, p, güven aralığı, NNT ve GRADE yalnızca metinde açıkça yazıyorsa gösterilir. Veri yoksa "doğrulanmış güncel veri bulunamadı" yazılır. Geri çekilmiş yayınlar özete alınmaz.

**Türkçe çeviri:** Google ML Kit ile cihazda, ücretsiz yapılır; ilk aramada yaklaşık 30 MB'lık dil modeli iner. Etki büyüklüğü ve kanıt düzeyi kalıpları sabit tabloyla çevrilir. Her çeviri özgün cümleyle karşılaştırılır: sayı veya birim değişmişse, olumsuzluk kaybolmuşsa ya da artış/azalış yönü dönmüşse uyarı çıkar ve özgün cümle açık gösterilir. Doz veren veya iki grubun sayılarını karşılaştıran cümlede özgün metin uyarı olmasa da açıktır. Bu denetim anlam hatalarının hepsini yakalamaz. Özgün cümle her kartta tek dokunuşla açılır; sağ üstteki düğme tüm ekranı İngilizceye çevirir.

**Klinik Asistan** (sağ alttaki düğme):

- Yanıt numaralı başlıklar, maddeler ve numaralı "Kaynaklar" listesiyle verilir. "?" düğmesi çalışma biçimini açıklar.
- Tanım, neden, tanı ve tedavi düzeni konunun StatPearls bölümünden alınır (NCBI Bookshelf, CC BY-NC-ND 4.0, Europe PMC API). İkincil kaynaktır; çapraz doğrulamada sayılmaz.
- Konunun bölümü yoksa yalnızca PubMed yayınları kullanılır.

| | Anahtarsız | Claude API anahtarıyla |
|---|---|---|
| Yanıt | Soruyla ilgili kaynak cümleleri ve çevirileri | Aynı kaynaklardan derlenmiş Türkçe ifadeler |
| Ücret | Yok | Anthropic hesabından, kullanım kadar |
| Dışarı giden | Yalnızca PubMed araması | Soru ve kaynak cümleleri Anthropic'e gider |

Claude'a yalnızca bulunan cümleler verilir. Kaynak numarası olmayan ya da atıf verdiği cümlede geçmeyen bir sayı veya birim içeren ifade gösterilmeden atılır. İfadenin anlamı otomatik denetlenemez; altındaki kaynak cümleyi okuyun.

**Çapraz doğrulama:** Aynı ilaç ve birim için dozlar, aynı ilaç ve sonlanım için etki yönü karşılaştırılır. "Mutabakat" en az 3 bağımsız kaynak gerektirir; ortak ilk/son yazarlı veya aynı kurumlu yayınlar tek kaynak sayılır. Başka bir ilaçla karşılaştıran veya birleşik sonlanım bildiren cümlelerden etki yönü çıkarılmaz.

### Bilinen sınırlar

- Cihazdaki çeviri genel amaçlıdır; tıbbi terimlerde hatalı veya kaba olabilir. Ayarlar'dan çeviriler Claude'a verilebilir (ücretli).
- UpToDate, Sağlık Bakanlığı ve kurum sitelerinin ücretsiz resmî API'si yoktur: uygulama bunları okumaz, yalnızca bağlantı verir. Kılavuzlar PubMed'de dizinlendikleri ölçüde bulunur.
- Sınıflama ve karşılaştırma kural tabanlıdır; endikasyon ve popülasyon farkını değerlendirmez. Bir meta-analiz ile içerdiği RCT bağımsız sayılabilir.
- Türkçe terimler [sözlükle](app/src/main/java/com/klinikkanit/app/domain/ClinicalDictionary.kt) çevrilir; sözlükte olmayan sözcük ekranda bildirilir.

## API anahtarları (isteğe bağlı)

En güvenlisi, uygulamadaki **Ayarlar** bölümüne girmektir; anahtar yalnızca cihazda kalır. Claude anahtarı yalnızca oradan girilir, derlemeye gömülemez.

Derlemeye gömmek için `NCBI_API_KEY` ve `OPENALEX_API_KEY` adlarıyla **Settings → Secrets and variables → Actions** altına ekleyin. Bu depo herkese açık olduğundan APK'yı indiren biri gömülü anahtarı çıkarabilir.

## Geliştirme

```
./gradlew testDebugUnitTest assembleDebug
```

- `domain/` sorgu, metin çıkarımı, çapraz doğrulama (saf Kotlin) · `data/` servisler ve XML · `ui/` ekranlar
- `android-build.yml` her push'ta test eder ve APK üretir. `device-test.yml` elle çalıştırılır; emülatörde canlı PubMed araması yapar.
- `app/debug.keystore` standart parolalı debug anahtarıdır; güncellemeler aynı imzayla kurulsun diye depodadır. Mağaza yayını için kullanılmamalıdır.
