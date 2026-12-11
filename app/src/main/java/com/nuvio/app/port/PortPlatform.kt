package com.nuvio.app.port

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The few platform pieces HTPC's Live TV code needs, written once for Android and the JVM.
 * Call [PortPlatform.init] at app start (Android: context.filesDir).
 */
object PortPlatform {
    @Volatile private var dir: File? = null

    fun init(root: File) {
        dir = File(root, "livetv").apply { mkdirs() }
    }

    val root: File get() = dir ?: System.getProperty("nuvio.port.root")?.let { File(it).apply { mkdirs() } }
        ?: error("PortPlatform.init was not called")

    /** Set by the app: a soft notification sound for score pop-ups. */
    @Volatile var chime: (favourite: Boolean) -> Unit = {}

    /** Set by the app: a short on-screen note. */
    @Volatile var toast: (message: String) -> Unit = {}
}

/** The subset of Kermit's Logger the ported code uses; routed to the platform log. */
class Logger private constructor(private val tag: String) {
    fun i(message: () -> String) = sink(3, tag, message(), null)
    fun w(message: () -> String) = sink(4, tag, message(), null)
    fun w(error: Throwable?, message: () -> String) = sink(4, tag, message(), error)
    fun e(message: () -> String) = sink(5, tag, message(), null)
    fun e(error: Throwable?, message: () -> String) = sink(5, tag, message(), error)
    fun d(message: () -> String) = sink(2, tag, message(), null)

    companion object {
        fun withTag(tag: String) = Logger(tag)

        /** Replace on Android with android.util.Log. Never pass playlist URLs to it: they carry credentials. */
        @Volatile var sink: (level: Int, tag: String, message: String, error: Throwable?) -> Unit = { _, _, _, _ -> }
    }
}

data class RawHttpResponse(
    val status: Int,
    val statusText: String,
    val url: String,
    val body: String,
    val headers: Map<String, String>,
    val bodyBytes: ByteArray? = null,
)

private const val MAX_RAW_BODY = 8 * 1024 * 1024
private const val LARGE_RAW_BODY = 64 * 1024 * 1024

internal val portHttpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

suspend fun httpRequestRaw(
    method: String,
    url: String,
    headers: Map<String, String>,
    body: String,
    followRedirects: Boolean = true,
    allowLargeResponse: Boolean = false,
    callTimeoutMs: Long = 0,
): RawHttpResponse = withContext(Dispatchers.IO) {
    val client = portHttpClient.newBuilder().apply {
        followRedirects(followRedirects)
        followSslRedirects(followRedirects)
        if (callTimeoutMs > 0) callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
    }.build()
    val requestBody = if (method.equals("GET", true) || method.equals("HEAD", true)) null
    else body.toRequestBody((headers["Content-Type"] ?: "application/json").toMediaTypeOrNull())
    val request = Request.Builder().url(url).method(method.uppercase(), requestBody)
        .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    client.newCall(request).execute().use { response ->
        val cap = if (allowLargeResponse) LARGE_RAW_BODY else MAX_RAW_BODY
        val source = response.body?.source()
        val bytes = if (source == null) ByteArray(0) else {
            source.request(cap.toLong() + 1)
            val n = minOf(source.buffer.size, cap.toLong())
            source.buffer.readByteArray(n)
        }
        val truncated = source != null && !source.exhausted()
        val text = response.body?.contentType()?.charset(Charsets.UTF_8).let { String(bytes, it ?: Charsets.UTF_8) }
        RawHttpResponse(
            status = response.code,
            statusText = response.message,
            url = response.request.url.toString(),
            body = if (truncated) text + "...[truncated]" else text,
            headers = response.headers.toMultimap().mapValues { it.value.joinToString(",") },
        )
    }
}

/** Small key/value files under [PortPlatform.root]; values are written atomically. */
object PortKeyValue {
    private fun file(store: String, key: String) =
        File(File(PortPlatform.root, store), key.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' } + ".txt")

    @Synchronized fun get(store: String, key: String): String? = file(store, key).takeIf { it.exists() }?.readText()

    @Synchronized fun put(store: String, key: String, value: String) {
        val f = file(store, key)
        f.parentFile.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(value)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw IOException("Could not save ${f.name}") }
    }
}
