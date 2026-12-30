package com.klinikkanit.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Kullanıcıya olduğu gibi gösterilebilecek hata. */
class ServiceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Tek bir servise yapılan istekleri sıraya koyar, istekler arasında en az [minIntervalMs] bırakır ve geçici
 * hatalarda (429/5xx/bağlantı) artan aralıkla yeniden dener.
 */
class ServiceClient(
    private val http: OkHttpClient,
    private val serviceName: String,
    private val minIntervalMs: () -> Long,
    private val retryDelayMs: Long = 1_500,
    /** Servisin hata gövdesinden kullanıcıya gösterilecek açıklama; null ise genel ileti kullanılır. */
    private val explain: (code: Int, body: String) -> String? = { _, _ -> null },
) {
    private val gate = Mutex()
    private var lastRequestAt = 0L

    suspend fun get(url: HttpUrl): String = execute(Request.Builder().url(url).build())

    /** Uzun sorgular ve API anahtarı URL'de görünmesin diye form gövdesiyle gönderilir. */
    suspend fun post(url: HttpUrl, form: Map<String, String>): String {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        return execute(Request.Builder().url(url).post(body).build())
    }

    suspend fun postJson(url: HttpUrl, json: String, headers: Map<String, String>): String {
        val body = json.toRequestBody("application/json".toMediaType())
        return execute(Request.Builder().url(url).headers(headers.toHeaders()).post(body).build())
    }

    private suspend fun execute(request: Request): String {
        var lastError: Exception? = null
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(retryDelayMs * attempt)
            waitTurn()
            try {
                val (code, body) = runInterruptible(Dispatchers.IO) {
                    http.newCall(request).execute().use { it.code to it.body.string() }
                }
                when {
                    code in 200..299 -> return body
                    code == 429 || code >= 500 -> lastError = ServiceException(explain(code, body) ?: "$serviceName şu anda yanıt vermiyor (HTTP $code).")
                    else -> throw ServiceException(explain(code, body) ?: "$serviceName isteği reddetti (HTTP $code).")
                }
            } catch (e: IOException) {
                lastError = ServiceException("$serviceName servisine ulaşılamadı. İnternet bağlantınızı kontrol edin.", e)
            }
        }
        throw lastError!!
    }

    private suspend fun waitTurn() = gate.withLock {
        val wait = lastRequestAt + minIntervalMs() - now()
        if (wait > 0) delay(wait)
        lastRequestAt = now()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val ATTEMPTS = 3

        fun okHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "KlinikKanit/1.0 (Android)").build())
            }
            .build()
    }
}
