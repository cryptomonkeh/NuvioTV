package com.nuvio.tv.data.livetv

import com.nuvio.livetv.core.CharSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Downloads playlist and guide files to a private cache and opens them as text, unwrapping gzip
 * by its magic bytes (providers serve .xml.gz under any name). Errors never contain the URL,
 * because IPTV links usually carry the account's user name and password.
 */
class LiveTvSourceLoader(
    private val client: OkHttpClient,
    private val cacheDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Mode { CACHE_ONLY, PREFER_CACHE, NETWORK }

    data class Fetched(val file: File, val fetchedAtMs: Long, val fromCache: Boolean, val error: String? = null)

    class LoadException(message: String) : IOException(message)

    /**
     * [Mode.CACHE_ONLY] returns the cached copy or null. [Mode.PREFER_CACHE] uses the cache while it is
     * younger than [maxAgeMs]. [Mode.NETWORK] always downloads. When a download fails and a cached copy
     * exists, that copy comes back with [Fetched.error] set; with no copy the call throws [LoadException].
     */
    fun fetch(url: String, maxAgeMs: Long, mode: Mode): Fetched? {
        val cached = cacheFile(url)
        val cachedAt = if (cached.isFile && cached.length() > 0) cached.lastModified() else null
        if (mode == Mode.CACHE_ONLY) return cachedAt?.let { Fetched(cached, it, fromCache = true) }
        if (mode == Mode.PREFER_CACHE && cachedAt != null && clock() - cachedAt < maxAgeMs) {
            return Fetched(cached, cachedAt, fromCache = true)
        }
        return try {
            download(url, cached)
            val now = clock()
            cached.setLastModified(now)
            Fetched(cached, now, fromCache = false)
        } catch (e: IOException) {
            val reason = (e as? LoadException)?.message ?: "Couldn't reach the server"
            if (cachedAt != null) Fetched(cached, cachedAt, fromCache = true, error = reason) else throw LoadException(reason)
        }
    }

    private fun download(url: String, target: File) {
        val httpUrl = url.trim()
        if (!httpUrl.startsWith("http://", true) && !httpUrl.startsWith("https://", true)) {
            throw LoadException("Only http and https links are supported")
        }
        val request = try {
            Request.Builder().url(httpUrl).build()
        } catch (e: IllegalArgumentException) {
            throw LoadException("That link isn't a valid web address")
        }
        cacheDir.mkdirs()
        val tmp = File(cacheDir, target.name + ".part")
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw LoadException("The server answered ${response.code}")
            val body = response.body ?: throw LoadException("The server sent nothing")
            val declared = body.contentLength()
            if (declared > MAX_BYTES) throw LoadException("The file is too large")
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw LoadException("The file is too large")
                        out.write(buf, 0, n)
                    }
                    if (total == 0L) throw LoadException("The server sent an empty file")
                }
            }
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw LoadException("Couldn't save the file")
        }
    }

    fun cacheFile(url: String): File = File(cacheDir, cacheKey(url) + ".dat")

    fun clear() { cacheDir.listFiles()?.forEach { it.delete() } }

    companion object {
        const val MAX_BYTES = 300L * 1024 * 1024

        fun cacheKey(url: String): String =
            MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        /** Opens [file] as UTF-8 text, gunzipping when the first two bytes are the gzip magic. */
        fun openText(file: File): Reader {
            val stream = BufferedInputStream(file.inputStream(), 64 * 1024)
            return InputStreamReader(maybeGunzip(stream), Charsets.UTF_8)
        }

        fun maybeGunzip(stream: BufferedInputStream): InputStream {
            stream.mark(2)
            val b0 = stream.read()
            val b1 = stream.read()
            stream.reset()
            return if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(stream, 64 * 1024) else stream
        }

        fun charSource(reader: Reader): CharSource = CharSource { buf, off, len -> reader.read(buf, off, len) }

        fun readString(file: File): String = openText(file).use { it.readText() }
    }
}
