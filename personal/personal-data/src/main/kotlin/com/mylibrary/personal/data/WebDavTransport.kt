package com.mylibrary.personal.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * The result of a conditional WebDAV GET. On a `304 Not Modified`, [notModified] is true and
 * [body] is null — the caller's cached copy is still current, which is the whole point of
 * sending `If-None-Match` and saving the round-trip.
 */
data class WebDavGetResult(
    val status: Int,
    val body: ByteArray?,
    val eTag: String?,
    val notModified: Boolean,
) {
    // ByteArray breaks generated equals/hashCode; compare contents so results behave sanely
    // in tests and caches.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebDavGetResult) return false
        if (status != other.status || eTag != other.eTag || notModified != other.notModified) return false
        return body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + (body?.contentHashCode() ?: 0)
        result = 31 * result + (eTag?.hashCode() ?: 0)
        result = 31 * result + notModified.hashCode()
        return result
    }
}

/** A WebDAV request was refused. [status] is the HTTP status; `412` means a stale ETag. */
class WebDavException(val status: Int, message: String) : Exception(message)

/**
 * Byte-level WebDAV transport with ETag-based optimistic concurrency (RFC 4918).
 *
 * The transport moves opaque bytes only. Payload encryption (age, or whatever seals a sync
 * file before it leaves the device) is a layer *above* this one: encrypt-then-PUT,
 * GET-then-decrypt. Keeping encryption out of here means the concurrency rules — `If-Match`
 * on write, `If-None-Match` on read — stay testable independently of any crypto.
 */
interface WebDavTransport {
    /** GETs [url], sending `If-None-Match: [ifNoneMatchETag]` when an ETag is supplied. */
    suspend fun get(url: String, ifNoneMatchETag: String? = null): WebDavGetResult

    /**
     * PUTs [body] to [url]. When [ifMatchETag] is given it is sent as `If-Match`, so the write
     * fails with `412 Precondition Failed` if another client changed the file first — the
     * classic lost-update guard; `null` means an unconditional overwrite. Returns the new ETag
     * the server assigned, if it sent one. Throws [WebDavException] on any status ≥ 400.
     */
    suspend fun put(url: String, body: ByteArray, ifMatchETag: String? = null): String?

    /** HEADs [url] and returns its current ETag, or null when the server sent none / it is gone. */
    suspend fun head(url: String): String?
}

/**
 * [HttpWebDavTransport] over [HttpURLConnection] — again, the same code on JVM and Android with
 * no extra HTTP stack. [basicAuthHeader], when given, is sent verbatim as the `Authorization`
 * header on every request; build it with [WebDavHeaders.basicAuthHeader] so the encoding lives
 * in exactly one place.
 */
class HttpWebDavTransport(
    private val basicAuthHeader: String? = null,
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : WebDavTransport {

    override suspend fun get(url: String, ifNoneMatchETag: String?): WebDavGetResult =
        withContext(Dispatchers.IO) {
            val connection = open(url, "GET")
            try {
                WebDavHeaders.ifNoneMatch(ifNoneMatchETag)?.let {
                    connection.setRequestProperty("If-None-Match", it)
                }
                val status = connection.responseCode
                val eTag = connection.getHeaderField("ETag")
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    WebDavGetResult(status = status, body = null, eTag = eTag, notModified = true)
                } else {
                    val body = if (status in 200..299) {
                        connection.inputStream.use { it.readBytes() }
                    } else {
                        connection.errorStream?.use { it.readBytes() }
                    }
                    WebDavGetResult(status = status, body = body, eTag = eTag, notModified = false)
                }
            } finally {
                connection.disconnect()
            }
        }

    override suspend fun put(url: String, body: ByteArray, ifMatchETag: String?): String? =
        withContext(Dispatchers.IO) {
            val connection = open(url, "PUT")
            try {
                WebDavHeaders.ifMatch(ifMatchETag)?.let {
                    connection.setRequestProperty("If-Match", it)
                }
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                if (status >= 400) {
                    throw WebDavException(status, "PUT $url failed with HTTP $status")
                }
                connection.inputStream?.use { it.readBytes() }
                connection.getHeaderField("ETag")
            } finally {
                connection.disconnect()
            }
        }

    override suspend fun head(url: String): String? = withContext(Dispatchers.IO) {
        val connection = open(url, "HEAD")
        try {
            connection.responseCode // forces the request out; the header is what we came for
            connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            basicAuthHeader?.let { setRequestProperty("Authorization", it) }
        }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 15_000
    }
}

/**
 * Stateless helpers for the headers this transport trades in. They exist as a separate object
 * so the exact wire values (auth encoding, ETag pass-through) are unit-testable without a
 * server.
 */
object WebDavHeaders {

    /** `Basic base64(user:pass)` — the [Authorization] header value for HTTP Basic auth. */
    fun basicAuthHeader(user: String, pass: String): String {
        val credentials = "$user:$pass".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(credentials)
    }

    /**
     * The `If-None-Match` value for [eTag], or null when no ETag is held (header omitted).
     * ETags are returned by servers already quoted (`"abc123"` / `W/"abc123"`); they are passed
     * through untouched — re-quoting a quoted ETag would make it never match.
     */
    fun ifNoneMatch(eTag: String?): String? = eTag?.trim()?.takeIf { it.isNotEmpty() }

    /** The `If-Match` value for [eTag]; see [ifNoneMatch] for the pass-through rule. */
    fun ifMatch(eTag: String?): String? = eTag?.trim()?.takeIf { it.isNotEmpty() }
}
