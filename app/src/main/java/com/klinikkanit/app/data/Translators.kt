package com.klinikkanit.app.data

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.klinikkanit.app.domain.MachineTranslation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** İngilizce → Türkçe çeviri motoru. */
interface TranslationEngine {
    /** Çevirinin altında gösterilen ad. */
    val name: String

    /** Bir seferde [translate]'e verilecek en fazla cümle. */
    val batchSize: Int

    /** Genel amaçlı motor: doz içeren veya sayı karşılaştıran cümlelerde özgün metin her zaman açık gösterilir. */
    val rough: Boolean get() = false

    /** İlk kullanımda gereken hazırlık (model indirme). */
    suspend fun prepare() {}

    /** Girdiyle aynı sırada ve uzunlukta; çevrilemeyen öge null. */
    suspend fun translate(texts: List<String>): List<String?>
}

/** Google ML Kit: çeviri cihazda yapılır, metin dışarı gönderilmez. Dil modeli (yaklaşık 30 MB) bir kez iner. */
class OnDeviceTranslation : TranslationEngine {
    override val name = "Google Çeviri (cihazda)"
    override val batchSize = 1
    override val rough = true

    private val translator: Translator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.TURKISH).build(),
        )
    }

    override suspend fun prepare() {
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        } catch (e: MlKitException) {
            throw ServiceException("Türkçe çeviri modeli indirilemedi. İnternet bağlantınızı ve boş alanı (yaklaşık 60 MB) kontrol edin.", e)
        }
    }

    override suspend fun translate(texts: List<String>): List<String?> = texts.map { text ->
        try {
            MachineTranslation.translate(text) { translator.translate(it).await() }.takeIf { it.isNotBlank() }
        } catch (_: MlKitException) {
            null
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
}
