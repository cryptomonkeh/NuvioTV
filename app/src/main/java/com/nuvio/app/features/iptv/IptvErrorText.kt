package com.nuvio.app.features.iptv


/** What went wrong loading a playlist, in words that say what to fix. */
internal fun iptvErrorText(error: IptvSourceException): String {
    val proxied = IptvRepository.settings.value.proxy.enabled
    return when (error.kind) {
        IptvSourceException.Kind.NoUrl -> "The address is missing."
        IptvSourceException.Kind.BadUrl -> "That address doesn't look right. Check it starts with http:// or https://."
        IptvSourceException.Kind.BadLogin -> "The provider rejected the username or password."
        IptvSourceException.Kind.BadMac -> "The portal rejected this MAC. Check that it is registered with your provider."
        IptvSourceException.Kind.Inactive -> "The provider says this account is ${error.status.orEmpty()}."
        IptvSourceException.Kind.Http -> when {
            error.httpCode == 407 -> "The proxy rejected its username or password."
            else -> "The provider answered with error ${error.httpCode ?: 0}."
        }
        IptvSourceException.Kind.BadResponse -> "The provider sent something that isn't a playlist. Check the address."
        IptvSourceException.Kind.Network -> when {
            proxied && error.isProxyFailure() -> "Couldn't connect through the proxy. Check its address, port and type, or turn it off."
            error.isUnreachable() -> "The provider's server isn't answering. It may be down, or your internet provider may be blocking it. Check the address and port, or try a VPN or the proxy setting."
            error.isConnectionCut() -> "The connection to the provider was cut off. That's usually your internet provider blocking the site. Try a VPN or the proxy setting."
            else -> "Couldn't reach the provider: ${error.message.orEmpty()}"
        }
    }
}

/**
 * Through a proxy, a connect failure or a SOCKS refusal is most likely the proxy itself (wrong
 * address, port or type, or rejected credentials) rather than the provider behind it.
 */
private fun IptvSourceException.isProxyFailure(): Boolean =
    isUnreachable() || generateSequence<Throwable>(this) { current -> current.cause?.takeIf { it !== current } }.take(4).any {
        it.message?.contains("SOCKS", ignoreCase = true) == true || it.message?.contains("proxy", ignoreCase = true) == true
    }

/**
 * The server never accepted a connection (timed out or refused), as opposed to a failure partway
 * through. In practice that means it is down, or the user's network blocks it: UK ISPs block many
 * IPTV servers' addresses, which shows up as exactly this silent connect timeout.
 */
internal fun IptvSourceException.isUnreachable(): Boolean =
    generateSequence<Throwable>(this) { current -> current.cause?.takeIf { it !== current } }.take(4).any {
        it is java.net.ConnectException ||
            it is java.net.NoRouteToHostException ||
            (it is java.net.SocketTimeoutException && it.message?.contains("connect", ignoreCase = true) == true)
    }

/**
 * The connection opened and was then reset. ISPs that block by site name (SNI filtering, used for
 * iptv-org's github.io playlists among others) let the connection through and reset it during the
 * TLS handshake, so this is how a name block looks, where an address block looks [isUnreachable].
 */
internal fun IptvSourceException.isConnectionCut(): Boolean =
    generateSequence<Throwable>(this) { current -> current.cause?.takeIf { it !== current } }.take(4).any {
        it is java.net.SocketException && it.message?.contains("reset", ignoreCase = true) == true
    }

/** Any failure as an [IptvSourceException], so the UI has one thing to describe. */
internal fun Throwable.asIptvError(): IptvSourceException =
    this as? IptvSourceException
        ?: IptvSourceException(
            IptvSourceException.Kind.Network,
            redactIptvCredentials(message ?: this::class.simpleName.orEmpty()),
            cause = this,
        )

/** One log line for a failure: kind, HTTP status and the cause chain, credentials masked. */
internal fun describeIptvFailure(error: Throwable): String {
    val source = error as? IptvSourceException
    val chain = generateSequence(error) { current -> current.cause?.takeIf { it !== current } }
        .take(4)
        .joinToString(" <- ") { "${it::class.qualifiedName ?: it::class.simpleName}: ${it.message}" }
    return redactIptvCredentials("kind=${source?.kind} http=${source?.httpCode} $chain")
}

private val CredentialQuery = Regex("((?:username|password)=)[^&\\s\"']*", RegexOption.IGNORE_CASE)
private val CredentialPath = Regex("(/(?:live|movie|series|timeshift)/)[^/\\s]+/[^/\\s]+/")
private val StalkerQuery = Regex(
    "((?:^|[?&;\\s])(?:mac|sn|device_id2?|signature|hw_version(?:_2)?|metrics|token|play_token)=)[^&;\\s\"']*",
    RegexOption.IGNORE_CASE,
)
private val MacAddress = Regex("\\b[0-9A-F]{2}(?:(?::|-|%3A)[0-9A-F]{2}){5}\\b", RegexOption.IGNORE_CASE)

/**
 * Xtream puts the login in both query strings and stream paths, and Stalker its MAC, device
 * identity and token in query strings and stream links; none of them may reach a log, nor may the
 * address of a Stalker portal.
 */
internal fun redactIptvCredentials(text: String): String {
    val credentials = CredentialPath.replace(CredentialQuery.replace(text, "$1***"), "$1***/***/")
    val identity = MacAddress.replace(StalkerQuery.replace(credentials, "$1***"), "***")
    return StalkerUrls.portalHosts.fold(identity) { masked, host ->
        // The whole URL, not only its host: a direct link can carry the login in its path.
        Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]*://${Regex.escape(host)}[^\s"'<>]*""", RegexOption.IGNORE_CASE)
            .replace(masked, "***")
            .replace(host, "***", ignoreCase = true)
    }
}
