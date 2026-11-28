package org.jeudego.pairgoth.web

import com.republicate.kson.Json
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The website a tournament publishes to: its own (url + secret, stored in the tournament), else the
 * instance's (`webhook.url` + `webhook.secret`). The consumer's `/health` answer says which webhook
 * endpoints it implements (`capabilities`; absent = all of them, consumers predating the field).
 * Probed once per url; a consumer unreachable then is probed again from the next tournament page,
 * at most once a minute, and treated as complete meanwhile.
 *
 * A tournament's own website is typed by any user of the instance: calls to it go through a client
 * that only reaches public https addresses (no loopback, private, link-local, docker networks...),
 * follows no redirect, and the browser only ever gets back a status and a message.
 */
object Webhook {
    val ALL = listOf("players", "presences", "pairings", "standings")

    class Target(val url: String, val secret: String, val own: Boolean)

    /** the instance's website, if configured */
    val default: Target? by lazy {
        WebappManager.properties.getProperty("webhook.url")?.trim()?.takeIf { it.isNotBlank() }?.let {
            Target(it.removeSuffix("/"), WebappManager.properties.getProperty("webhook.secret").orEmpty(), false)
        }
    }

    /** where a tournament (the api json, which carries its own `webhook` for whoever may read it) publishes */
    fun target(tour: Json.Object?): Target? =
        tour?.getObject("webhook")?.let { own ->
            val url = own.getString("url") ?: return@let null
            Target(url.removeSuffix("/"), own.getString("secret").orEmpty(), true)
        } ?: default

    fun target(url: String?, secret: String?): Target? =
        url?.trim()?.takeIf { it.isNotEmpty() }?.let { Target(it.removeSuffix("/"), secret.orEmpty(), true) } ?: default

    private class Probe {
        @Volatile var known: Set<String>? = null
        @Volatile var nextProbe = 0L
    }
    private val probes = ConcurrentHashMap<String, Probe>()

    /** capability → implemented, for the templates (all false without a website) */
    fun capabilities(target: Target?): Map<String, Boolean> {
        if (target == null) return ALL.associateWith { false }
        val state = probes.computeIfAbsent(target.url) { Probe() }
        val set = state.known
            ?: (if (System.currentTimeMillis() >= state.nextProbe) probe(target, state) else null)
            ?: ALL.toSet()
        // the roster pull needs the consumer's answer body, which an own website never sends back
        val offered = if (target.own) set - "players" else set
        return ALL.associateWith { it in offered }
    }

    /** startup probe of the instance's website */
    fun probe() = default?.let { probe(it, probes.computeIfAbsent(it.url) { Probe() }) }

    private fun probe(target: Target, state: Probe): Set<String>? =
        health(target).let { resp ->
            if (resp.getBoolean("status") == true) {
                resp.getArray("capabilities")!!.map { it.toString() }.toSet().also { state.known = it }
            } else {
                state.nextProbe = System.currentTimeMillis() + RETRY_MS
                null
            }
        }

    /** one `/health` round trip, logged: `{status, message?, name?, capabilities?}` */
    fun health(target: Target): Json.Object {
        val base = target.url
        return try {
            call(target, "GET", "/health").use { response ->
                val json = response.body?.string()?.let { runCatching { Json.parse(it) as? Json.Object }.getOrNull() }
                if (response.isSuccessful && json?.getBoolean("status") == true) {
                    val caps = json.getArray("capabilities")?.map { it.toString() }?.filter { it in ALL }?.toSet() ?: ALL.toSet()
                    val name = json.getString("name") ?: "(unnamed)"
                    logger.info("webhook at $base healthy: $name — capabilities: ${caps.joinToString(", ")}")
                    Json.Object("status" to true, "name" to name, "capabilities" to Json.Array(caps.toList()))
                } else {
                    val message = json?.getString("message") ?: "HTTP ${response.code}"
                    logger.warn("webhook at $base reachable but unhealthy: $message")
                    Json.Object("status" to false, "message" to message)
                }
            }
        } catch (e: Exception) {
            logger.warn("webhook at $base not reachable (${e.message}); assuming every capability until it answers")
            Json.Object("status" to false, "message" to (e.message ?: "not reachable"))
        }
    }

    /** a call to the target's `subPath`; an own website is only reached on a public https address */
    fun call(target: Target, method: String, subPath: String, contentType: String? = null, body: ByteArray? = null): okhttp3.Response {
        val url = "${target.url}$subPath"
        val client = if (target.own) {
            val parsed = url.toHttpUrlOrNull() ?: throw IllegalArgumentException("invalid url: ${target.url}")
            if (!parsed.isHttps) throw IllegalArgumentException("only https websites are allowed")
            // ip literals never reach the Dns hook: check them here (hostnames are checked again there, at connection)
            PublicDns.lookup(parsed.host)
            guardedClient
        } else plainClient
        val request = Request.Builder().url(url)
            .header("X-Pairgoth-Secret", target.secret)
            .header("Accept", "application/json")
            .method(method, body?.toRequestBody(contentType?.toMediaTypeOrNull()))
            .build()
        return client.newCall(request).execute()
    }

    /** refuses any hostname resolving to a non-public address (checked at connection: no dns rebinding) */
    private object PublicDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            addresses.firstOrNull { !isPublic(it) }?.let {
                throw UnknownHostException("$hostname resolves to a non-public address (${it.hostAddress})")
            }
            return addresses
        }
    }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> !(
                b[0] == 0 ||                                // "this" network
                b[0] >= 240 ||                              // reserved, broadcast
                b[0] == 100 && b[1] in 64..127 ||           // carrier-grade NAT
                b[0] == 192 && b[1] == 0 && b[2] == 0 ||    // IETF protocol assignments
                b[0] == 198 && b[1] in 18..19               // benchmarking
            )
            is Inet6Address -> !(
                (b[0] and 0xfe) == 0xfc ||                                  // unique local
                b.take(10).all { it == 0 } ||                               // ::/80: unspecified, loopback, v4-compatible, v4-mapped
                b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b || // NAT64
                b[0] == 0x20 && b[1] == 0x02 ||                             // 6to4
                b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0      // Teredo
            )
            else -> false
        }
    }

    private const val RETRY_MS = 60_000L
    private const val TIMEOUT_S = 30L
    private val plainClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .build()
    private val guardedClient = plainClient.newBuilder()
        .proxy(Proxy.NO_PROXY) // a proxy would resolve the host itself, past the Dns hook
        .dns(PublicDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val logger = LoggerFactory.getLogger("webhook")
}
