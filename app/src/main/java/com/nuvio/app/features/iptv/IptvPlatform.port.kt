package com.nuvio.app.features.iptv

import com.nuvio.app.port.PortKeyValue
import com.nuvio.app.port.PortPlatform
import com.nuvio.app.port.portHttpClient
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

/** Android/JVM stand-ins for HTPC's desktop actuals. Credentials stay in the app's private files. */
internal object IptvStorage {
    fun loadPayload(): String? = PortKeyValue.get("iptv", "settings")
    fun savePayload(payload: String) = PortKeyValue.put("iptv", "settings", payload)
}

internal object IptvCacheStorage {
    private val root: File get() = File(PortPlatform.root, "iptv-cache")
    private fun file(name: String) = File(root, name.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' })

    fun openRead(name: String): InputStream? = file(name).takeIf { it.exists() }?.inputStream()

    fun write(name: String, block: (OutputStream) -> Unit) {
        val target = file(name)
        target.parentFile.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use(block)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("Could not save $name")
        }
    }

    fun delete(name: String) { file(name).delete() }

    fun clearAll() { root.deleteRecursively() }
}

/** No ffmpeg on TV or phone: the picture wall shows logos instead of stills. */
internal object IptvStillGrabber {
    val available: Boolean get() = false
    fun grab(url: String, headers: Map<String, String>): ByteArray? = null
}

private val iptvHttpClient: OkHttpClient = portHttpClient.newBuilder()
    .readTimeout(90, TimeUnit.SECONDS)
    .build()

internal object IptvProxiedClients {
    private var cachedFor: IptvProxy? = null
    private var cached: OkHttpClient = iptvHttpClient

    @Synchronized
    fun clientFor(proxy: IptvProxy): OkHttpClient {
        if (!proxy.enabled) return iptvHttpClient
        if (proxy == cachedFor) return cached
        val builder = iptvHttpClient.newBuilder()
        when (proxy.type) {
            IptvProxyType.Http -> {
                builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
                if (proxy.username.isNotEmpty()) {
                    val credential = Credentials.basic(proxy.username, proxy.password)
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder().header("Proxy-Authorization", credential).build()
                    }
                }
            }
            IptvProxyType.Socks -> {
                builder.proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
                SocksCredentials.set(proxy)
            }
            IptvProxyType.Off -> Unit
        }
        cached = builder.build()
        cachedFor = proxy
        return cached
    }
}

private object SocksCredentials : Authenticator() {
    @Volatile private var proxy: IptvProxy? = null
    private var installed = false

    @Synchronized
    fun set(value: IptvProxy) {
        proxy = value.takeIf { it.username.isNotEmpty() }
        if (!installed && proxy != null) {
            Authenticator.setDefault(this)
            installed = true
        }
    }

    override fun getPasswordAuthentication(): PasswordAuthentication? {
        val current = proxy ?: return null
        return if (requestingHost.equals(current.host, ignoreCase = true) && requestingPort == current.port) {
            PasswordAuthentication(current.username, current.password.toCharArray())
        } else null
    }
}

internal object IptvHttp {
    suspend fun <T> get(url: String, headers: Map<String, String>, read: (InputStream) -> T): T {
        val request = try {
            Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        } catch (e: IllegalArgumentException) {
            throw IptvSourceException(IptvSourceException.Kind.BadUrl, "Bad URL", cause = e)
        }
        val client = IptvProxiedClients.clientFor(IptvRepository.settings.value.proxy)
        val job = currentCoroutineContext()[Job]
        return withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            val cancelHandle = job?.invokeOnCompletion { if (job.isCancelled) call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IptvSourceException(IptvSourceException.Kind.Http, "HTTP ${response.code}", httpCode = response.code)
                    }
                    read(response.body!!.byteStream())
                }
            } catch (e: IptvSourceException) {
                throw e
            } catch (e: IOException) {
                if (job?.isCancelled == true) throw CancellationException("IPTV request cancelled").apply { initCause(e) }
                throw IptvSourceException(IptvSourceException.Kind.Network, e.message ?: "Network error", cause = e)
            } finally {
                cancelHandle?.dispose()
            }
        }
    }
}
