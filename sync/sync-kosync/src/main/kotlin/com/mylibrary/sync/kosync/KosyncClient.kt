package com.mylibrary.sync.kosync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * KOReader kosync client (protocol per pid1/kosync-conformance SPEC.md,
 * verified live 2026-12-13).
 *
 * Essentials reproduced here:
 * - Every request carries `Accept: application/vnd.koreader.v1+json`.
 * - Authenticated requests carry `x-auth-user: <username>` and
 *   `x-auth-key: <lowercase hex MD5 of the plaintext password>`.
 * - `POST /users/create` -> 201 success; 402 with code 2002 (taken) /
 *   2005 (disabled); 403 with code 2003 (invalid).
 * - `GET /users/auth` -> 200 `{"authorized":"OK"}`; 401 code 2001 invalid.
 * - `PUT /syncs/progress` -> 200 with a server-generated `timestamp`
 *   (epoch seconds), which is what [KosyncClient.pushProgress] returns.
 * - `GET /syncs/progress/:document` -> 200 with whichever fields were
 *   stored; an unknown document is `200 {}`, **not** 404.
 *
 * The transport is injectable so tests (and future callers) can substitute a
 * fake; the default [HttpKosyncTransport] uses plain [HttpURLConnection],
 * which works unchanged on JVM and Android.
 */

/** Minimal transport seam: one HTTP request in, status + raw body out. */
interface KosyncTransport {
    suspend fun request(
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String?,
    ): KosyncHttpResponse
}

/** Raw HTTP result. [body] is the decoded response body ("" when empty). */
data class KosyncHttpResponse(val status: Int, val body: String)

/**
 * [HttpURLConnection]-backed transport. 15s connect/read timeouts; blocking
 * IO runs on [Dispatchers.IO]. Error bodies are returned (not thrown) so the
 * client can parse kosync `code`/`message` fields from them.
 */
class HttpKosyncTransport(private val baseUrl: String) : KosyncTransport {

    override suspend fun request(
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String?,
    ): KosyncHttpResponse = withContext(Dispatchers.IO) {
        val url = URL(baseUrl.trimEnd('/') + "/" + path.trimStart('/'))
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = method.uppercase()
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            KosyncHttpResponse(status, text)
        } catch (e: IOException) {
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000
    }
}

/**
 * Any non-success kosync response (or a malformed success body).
 * [status] is the HTTP status when known, [code] the kosync application code
 * parsed from the error JSON (`code` field) when the server sent one.
 */
class KosyncException(
    val status: Int?,
    val code: Int?,
    message: String,
) : Exception(message)

/**
 * A stored progress record as returned by `GET /syncs/progress/:document`.
 * The server only includes fields that were stored, so absent fields fall
 * back to `0.0` / `""` / `null` / `0` here; [document] falls back to the
 * requested id. A fully empty `{}` response is mapped to `null` by
 * [KosyncClient.fetchProgress] instead of a record of defaults.
 */
data class KosyncProgress(
    val document: String,
    val percentage: Double,
    val progress: String,
    val device: String,
    val deviceId: String?,
    val timestampEpochSeconds: Long,
)

/** Outcome of `POST /users/create`. Mapped from status + kosync `code`. */
sealed interface KosyncRegisterResult {

    /** 201: account created. */
    data class Success(val username: String) : KosyncRegisterResult

    /** 402, code 2002: username already taken. */
    data class UsernameTaken(val code: Int?) : KosyncRegisterResult

    /** 402, code 2005: registration disabled on this server. */
    data class RegistrationDisabled(val code: Int?) : KosyncRegisterResult

    /** 403, code 2003: username/password invalid per server rules. */
    data class Invalid(val code: Int?) : KosyncRegisterResult

    /** Anything else; [message] is the server's message or the raw body. */
    data class Failure(val status: Int, val code: Int?, val message: String) : KosyncRegisterResult
}

/**
 * kosync client for one account on one server.
 *
 * @param baseUrl server base URL, e.g. `https://sync.example.com`
 *   (trailing slash tolerated). Only used to build the default transport;
 *   ignored when a custom [transport] is supplied.
 * @param username kosync username (`x-auth-user`).
 * @param passwordPlaintext plaintext password. Never stored: only
 *   [userKey] (its lowercase MD5 hex) is kept.
 * @param deviceName sent as `device` on progress pushes.
 * @param deviceId sent as `device_id` on progress pushes; when null a random
 *   UUID is generated once per client instance (see [resolvedDeviceId]).
 */
class KosyncClient(
    baseUrl: String,
    private val username: String,
    passwordPlaintext: String,
    private val transport: KosyncTransport = HttpKosyncTransport(baseUrl),
    private val deviceName: String = "AlMaktaba",
    deviceId: String? = null,
) {

    /** Lowercase hex MD5 of the plaintext password — the kosync auth key. */
    val userKey: String = KosyncPartialMd5.md5Hex(passwordPlaintext.toByteArray(Charsets.UTF_8))

    /** The `device_id` actually sent on pushes: [deviceId] or a generated UUID. */
    val resolvedDeviceId: String = deviceId ?: UUID.randomUUID().toString()

    /**
     * `GET /users/auth`. True iff the server answers 200; any non-200
     * (401 code 2001 for bad credentials, …) is false.
     */
    suspend fun authorize(): Boolean {
        val response = transport.request("GET", "/users/auth", authHeaders(), body = null)
        return response.status == 200
    }

    /**
     * `POST /users/create` with `{"username":…,"password":"<md5hex>"}`.
     * Never throws for server-side refusals; see [KosyncRegisterResult].
     * Transport-level IO failures still propagate.
     */
    suspend fun register(): KosyncRegisterResult {
        val body = buildString {
            append('{')
            append("\"username\":").append(KosyncJson.quote(username)).append(',')
            append("\"password\":").append(KosyncJson.quote(userKey))
            append('}')
        }
        val response = transport.request(
            method = "POST",
            path = "/users/create",
            headers = authHeaders(contentTypeJson = true),
            body = body,
        )
        val code = KosyncJson.extractInt(response.body, "code")
        val message = KosyncJson.extractString(response.body, "message")
            ?: KosyncJson.extractString(response.body, "error")
            ?: response.body
        return when (response.status) {
            201 -> KosyncRegisterResult.Success(
                KosyncJson.extractString(response.body, "username") ?: username,
            )
            402 -> when (code) {
                2002 -> KosyncRegisterResult.UsernameTaken(code)
                2005 -> KosyncRegisterResult.RegistrationDisabled(code)
                else -> KosyncRegisterResult.Failure(response.status, code, message)
            }
            403 -> if (code == 2003 || code == null) {
                KosyncRegisterResult.Invalid(code)
            } else {
                KosyncRegisterResult.Failure(response.status, code, message)
            }
            else -> KosyncRegisterResult.Failure(response.status, code, message)
        }
    }

    /**
     * `PUT /syncs/progress`. Returns the server-generated `timestamp`
     * (epoch seconds) from the 200 response.
     *
     * @param document partial-MD5 hex id, must match `[A-Za-z0-9_]+`.
     * @param percentage reading position, `0.0..1.0`.
     * @param progress opaque KOReader-style locator string; see
     *   [KosyncProgressCodec].
     * @param metadata optional free-form string map stored verbatim.
     * @throws KosyncException on any non-200 response (code/message parsed
     *   from the error JSON when present), or if a 200 body carries no
     *   `timestamp`.
     */
    suspend fun pushProgress(
        document: String,
        percentage: Double,
        progress: String,
        metadata: Map<String, String> = emptyMap(),
    ): Long {
        requireDocument(document)
        require(percentage.isFinite() && percentage in 0.0..1.0) {
            "percentage must be in 0.0..1.0, was $percentage"
        }
        val body = buildString {
            append('{')
            append("\"document\":").append(KosyncJson.quote(document)).append(',')
            append("\"progress\":").append(KosyncJson.quote(progress)).append(',')
            // Double.toString() is locale-independent (always '.'), so
            // 0.4213 serializes as 0.4213 and 1.0 as 1.0 — valid JSON numbers.
            append("\"percentage\":").append(percentage.toString()).append(',')
            append("\"device\":").append(KosyncJson.quote(deviceName)).append(',')
            append("\"device_id\":").append(KosyncJson.quote(resolvedDeviceId))
            if (metadata.isNotEmpty()) {
                append(",\"metadata\":{")
                var first = true
                for ((key, value) in metadata) {
                    if (!first) append(',')
                    first = false
                    append(KosyncJson.quote(key)).append(':').append(KosyncJson.quote(value))
                }
                append('}')
            }
            append('}')
        }
        val response = transport.request(
            method = "PUT",
            path = "/syncs/progress",
            headers = authHeaders(contentTypeJson = true),
            body = body,
        )
        if (response.status != 200) throw errorOf(response)
        return KosyncJson.extractLong(response.body, "timestamp")
            ?: throw KosyncException(
                status = response.status,
                code = KosyncJson.extractInt(response.body, "code"),
                message = "pushProgress: 200 response without timestamp: ${response.body}",
            )
    }

    /**
     * `GET /syncs/progress/:document`. Returns null when the server stored
     * nothing for this document (200 `{}` — kosync does **not** 404 here).
     *
     * @throws KosyncException on any non-200 response.
     */
    suspend fun fetchProgress(document: String): KosyncProgress? {
        requireDocument(document)
        val response = transport.request(
            method = "GET",
            path = "/syncs/progress/$document",
            headers = authHeaders(),
            body = null,
        )
        if (response.status != 200) throw errorOf(response)

        val parsedDocument = KosyncJson.extractString(response.body, "document")
        val percentage = KosyncJson.extractDouble(response.body, "percentage")
        val progress = KosyncJson.extractString(response.body, "progress")
        val device = KosyncJson.extractString(response.body, "device")
        val deviceId = KosyncJson.extractString(response.body, "device_id")
        val timestamp = KosyncJson.extractLong(response.body, "timestamp")
        if (parsedDocument == null && percentage == null && progress == null &&
            device == null && deviceId == null && timestamp == null
        ) {
            return null // "{}" — nothing stored for this document.
        }
        return KosyncProgress(
            document = parsedDocument ?: document,
            percentage = percentage ?: 0.0,
            progress = progress ?: "",
            device = device ?: "",
            deviceId = deviceId,
            timestampEpochSeconds = timestamp ?: 0L,
        )
    }

    private fun requireDocument(document: String) {
        require(DOCUMENT_ID.matches(document)) {
            "document id must match [A-Za-z0-9_]+, was '$document'"
        }
    }

    private fun authHeaders(contentTypeJson: Boolean = false): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/vnd.koreader.v1+json"
        headers["x-auth-user"] = username
        headers["x-auth-key"] = userKey
        if (contentTypeJson) headers["Content-Type"] = "application/json"
        return headers
    }

    private fun errorOf(response: KosyncHttpResponse): KosyncException {
        val code = KosyncJson.extractInt(response.body, "code")
        val message = KosyncJson.extractString(response.body, "message")
            ?: KosyncJson.extractString(response.body, "error")
            ?: response.body.ifBlank { "kosync HTTP ${response.status}" }
        return KosyncException(status = response.status, code = code, message = message)
    }

    private companion object {
        val DOCUMENT_ID = Regex("[A-Za-z0-9_]+")
    }
}

/**
 * Hand-rolled JSON helpers for the flat objects kosync exchanges.
 *
 * Writing: [quote] escapes `"`, `\` and control characters.
 * Reading: [extractString] / [extractInt] / [extractLong] / [extractDouble]
 * parse the top-level object in one pass that skips nested structures and
 * unknown fields correctly regardless of field order, decoding the standard
 * escapes (`\\`, `\"`, `\/`, `\n`, `\r`, `\t`, `\b`, `\f`, `\uXXXX`). This is
 * deliberately not a general JSON parser — kosync payloads are flat.
 */
internal object KosyncJson {

    /** Returns [value] as a quoted, escaped JSON string literal. */
    fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (c in value) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c.code < 0x20) {
                    out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
        return out.toString()
    }

    fun extractString(json: String, field: String): String? =
        parseFlat(json)[field] as? String

    /** Number field rendered as JSON number token, parsed via [toLongOrNull]. */
    fun extractLong(json: String, field: String): Long? {
        val raw = parseFlat(json)[field] as? String ?: return null
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
    }

    fun extractInt(json: String, field: String): Int? {
        val raw = parseFlat(json)[field] as? String ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    fun extractDouble(json: String, field: String): Double? {
        val raw = parseFlat(json)[field] as? String ?: return null
        return raw.toDoubleOrNull()
    }

    /**
     * Parses the top-level object into `field -> value`, where string values
     * are decoded Strings, number/bool tokens are their raw text, and nested
     * objects/arrays are stored as null (present, but not extracted further).
     */
    private fun parseFlat(json: String): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        var i = json.indexOf('{')
        if (i < 0) return result
        i++
        while (i < json.length) {
            i = skipWhitespace(json, i)
            if (i >= json.length) break
            when (json[i]) {
                '}' -> return result
                ',' -> i++
                '"' -> {
                    val (key, afterKey) = parseString(json, i)
                    var j = skipWhitespace(json, afterKey)
                    if (j >= json.length || json[j] != ':') {
                        i = afterKey // malformed; keep scanning after the string
                        continue
                    }
                    j = skipWhitespace(json, j + 1)
                    if (j >= json.length) return result
                    when (json[j]) {
                        '"' -> {
                            val (value, afterValue) = parseString(json, j)
                            result[key] = value
                            i = afterValue
                        }
                        '{', '[' -> {
                            result[key] = null
                            i = skipBalanced(json, j)
                        }
                        else -> {
                            var end = j
                            while (end < json.length && json[end] != ',' && json[end] != '}') end++
                            result[key] = json.substring(j, end).trim()
                            i = end
                        }
                    }
                }
                else -> i++
            }
        }
        return result
    }

    /** Parses the JSON string starting at [start] (a `"`); returns decoded value + index past the closing quote. */
    private fun parseString(json: String, start: Int): Pair<String, Int> {
        val out = StringBuilder()
        var i = start + 1
        while (i < json.length) {
            val c = json[i]
            when (c) {
                '"' -> return out.toString() to (i + 1)
                '\\' -> {
                    if (i + 1 >= json.length) return out.toString() to json.length
                    when (val esc = json[i + 1]) {
                        '"' -> { out.append('"'); i += 2 }
                        '\\' -> { out.append('\\'); i += 2 }
                        '/' -> { out.append('/'); i += 2 }
                        'n' -> { out.append('\n'); i += 2 }
                        'r' -> { out.append('\r'); i += 2 }
                        't' -> { out.append('\t'); i += 2 }
                        'b' -> { out.append('\b'); i += 2 }
                        'f' -> { out.append('\u000C'); i += 2 }
                        'u' -> {
                            val hexEnd = minOf(json.length, i + 6)
                            val code = json.substring(i + 2, hexEnd).toIntOrNull(16)
                            if (code != null) out.append(code.toChar())
                            i = hexEnd
                        }
                        else -> { out.append(esc); i += 2 }
                    }
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString() to i
    }

    /** Index just past the balanced `{…}`/`[…]` starting at [start], respecting strings. */
    private fun skipBalanced(json: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < json.length) {
            when (json[i]) {
                '"' -> i = parseString(json, i).second
                '{', '[' -> { depth++; i++ }
                '}', ']' -> {
                    depth--
                    i++
                    if (depth == 0) return i
                }
                else -> i++
            }
        }
        return i
    }

    private fun skipWhitespace(json: String, from: Int): Int {
        var i = from
        while (i < json.length && json[i].isWhitespace()) i++
        return i
    }
}

/**
 * KOReader-style `progress` strings.
 *
 * - PDF: `/page<1-based page>`, e.g. `/page12`.
 * - EPUB: XPointer-ish `/body/DocFragment[<spineIdx+1>]/body/div/p[1]/text().<charOffset>`
 *   (best-effort; KOReader falls back to `percentage` when it cannot resolve
 *   a locator, and so must we — hence [fractionProgress]).
 */
object KosyncProgressCodec {

    /** PDF page locator for a 0-based page index: page 11 -> `/page12`. */
    fun pdfProgress(pageIndex0Based: Int): String {
        require(pageIndex0Based >= 0) { "pageIndex0Based must be >= 0, was $pageIndex0Based" }
        return "/page${pageIndex0Based + 1}"
    }

    /**
     * EPUB XPointer-style locator for a 0-based spine/chapter index and a
     * character offset within the chapter's text.
     */
    fun epubProgress(chapterIndex0Based: Int, charOffset: Int): String {
        require(chapterIndex0Based >= 0) { "chapterIndex0Based must be >= 0, was $chapterIndex0Based" }
        require(charOffset >= 0) { "charOffset must be >= 0, was $charOffset" }
        return "/body/DocFragment[${chapterIndex0Based + 1}]/body/div/p[1]/text().$charOffset"
    }

    /**
     * Fallback locator when no document locator is available (KOReader's
     * own behaviour): the bare fraction, e.g. `0.4213`.
     */
    fun fractionProgress(fraction: Double): String {
        require(fraction.isFinite() && fraction in 0.0..1.0) {
            "fraction must be in 0.0..1.0, was $fraction"
        }
        return fraction.toString()
    }

    /**
     * Inverse of [pdfProgress]: `/page12` -> 11 (0-based). Returns null for
     * anything that is not a `/page<N>` locator with N >= 1 (EPUB XPointers,
     * bare fractions, empty strings, …).
     */
    fun parsePdfPage(progress: String): Int? {
        val match = PDF_PAGE.matchEntire(progress) ?: return null
        val page1Based = match.groupValues[1].toIntOrNull() ?: return null
        return if (page1Based >= 1) page1Based - 1 else null
    }

    private val PDF_PAGE = Regex("/page(\\d+)")
}
