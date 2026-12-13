package com.mylibrary.sync.kosync

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption

class KosyncTest {

    // ------------------------------------------------------------------
    // KosyncPartialMd5 golden vectors (reference algorithm, Python)
    // ------------------------------------------------------------------

    @Test
    fun `digestBytes 300k pattern matches golden vector`() {
        val bytes = ByteArray(300_000) { ((it * 7 + 13) % 256).toByte() }
        assertThat(KosyncPartialMd5.digestBytes(bytes))
            .isEqualTo("963e6f1bff19c68e01111435410e4b99")
    }

    @Test
    fun `digestBytes 5000 pattern matches golden vector`() {
        val bytes = ByteArray(5_000) { ((it * 3 + 1) % 256).toByte() }
        assertThat(KosyncPartialMd5.digestBytes(bytes))
            .isEqualTo("4fd85ff8d022f6cabcbbef7b315c536d")
    }

    @Test
    fun `digestBytes 100 bytes is empty-md5 because first sample at offset 256 fails`() {
        val bytes = ByteArray(100) { it.toByte() }
        assertThat(KosyncPartialMd5.digestBytes(bytes))
            .isEqualTo("d41d8cd98f00b204e9800998ecf8427e")
    }

    @Test
    fun `digestBytes empty is empty-md5`() {
        assertThat(KosyncPartialMd5.digestBytes(ByteArray(0)))
            .isEqualTo("d41d8cd98f00b204e9800998ecf8427e")
    }

    @Test
    fun `md5Hex of secret123 matches golden vector`() {
        assertThat(KosyncPartialMd5.md5Hex("secret123".toByteArray(Charsets.UTF_8)))
            .isEqualTo("5d7845ac6ee7cfffafc5fe5f35cf666d")
    }

    @Test
    fun `digest channel overload agrees with digestBytes and does not close channel`() {
        val bytes = ByteArray(5_000) { ((it * 3 + 1) % 256).toByte() }
        val file = Files.createTempFile("kosync-md5", ".bin")
        try {
            Files.write(file, bytes)
            val channel: SeekableByteChannel =
                java.nio.channels.FileChannel.open(file, StandardOpenOption.READ)
            try {
                assertThat(KosyncPartialMd5.digest(channel))
                    .isEqualTo(KosyncPartialMd5.digestBytes(bytes))
                assertThat(channel.isOpen).isTrue()
            } finally {
                channel.close()
            }
            // Factory overload opens + closes its own channel.
            assertThat(KosyncPartialMd5.digest {
                java.nio.channels.FileChannel.open(file, StandardOpenOption.READ)
            }).isEqualTo("4fd85ff8d022f6cabcbbef7b315c536d")
        } finally {
            Files.deleteIfExists(file)
        }
    }

    // ------------------------------------------------------------------
    // KosyncClient against a recording FakeTransport
    // ------------------------------------------------------------------

    private class FakeTransport(var response: KosyncHttpResponse) : KosyncTransport {
        data class Recorded(
            val method: String,
            val path: String,
            val headers: Map<String, String>,
            val body: String?,
        )

        val requests = mutableListOf<Recorded>()

        override suspend fun request(
            method: String,
            path: String,
            headers: Map<String, String>,
            body: String?,
        ): KosyncHttpResponse {
            requests += Recorded(method, path, headers, body)
            return response
        }
    }

    private fun client(transport: FakeTransport) = KosyncClient(
        baseUrl = "https://kosync.example.test",
        username = "reader1",
        passwordPlaintext = "secret123",
        transport = transport,
        deviceName = "AlMaktabaTest",
        deviceId = "TESTDEVICE123",
    )

    @Test
    fun `authorize sends auth headers and maps 200 to true`() = runBlocking {
        val transport = FakeTransport(KosyncHttpResponse(200, """{"authorized":"OK"}"""))
        assertThat(client(transport).authorize()).isTrue()

        val sent = transport.requests.single()
        assertThat(sent.method).isEqualTo("GET")
        assertThat(sent.path).isEqualTo("/users/auth")
        assertThat(sent.headers["Accept"]).isEqualTo("application/vnd.koreader.v1+json")
        assertThat(sent.headers["x-auth-user"]).isEqualTo("reader1")
        assertThat(sent.headers["x-auth-key"])
            .isEqualTo("5d7845ac6ee7cfffafc5fe5f35cf666d")
        Unit
    }

    @Test
    fun `authorize maps 401 to false`() = runBlocking {
        val transport = FakeTransport(
            KosyncHttpResponse(401, """{"message":"Unauthorized","code":2001}"""),
        )
        assertThat(client(transport).authorize()).isFalse()
        Unit
    }

    @Test
    fun `pushProgress PUTs escaped JSON and returns server timestamp`() = runBlocking {
        val transport = FakeTransport(
            KosyncHttpResponse(200, """{"document":"abc123","timestamp":1790006348}"""),
        )
        val timestamp = client(transport).pushProgress(
            document = "abc123",
            percentage = 0.4213,
            progress = "/page12",
        )
        assertThat(timestamp).isEqualTo(1790006348L)

        val sent = transport.requests.single()
        assertThat(sent.method).isEqualTo("PUT")
        assertThat(sent.path).isEqualTo("/syncs/progress")
        assertThat(sent.headers["Content-Type"]).isEqualTo("application/json")
        assertThat(sent.headers["Accept"]).isEqualTo("application/vnd.koreader.v1+json")
        val body = sent.body!!
        assertThat(body).contains("\"document\":\"abc123\"")
        assertThat(body).contains("\"percentage\":0.4213")
        assertThat(body).contains("\"progress\":\"/page12\"")
        assertThat(body).contains("\"device\":\"AlMaktabaTest\"")
        assertThat(body).contains("\"device_id\":\"TESTDEVICE123\"")
        Unit
    }

    @Test
    fun `pushProgress 401 throws KosyncException with status and code`() = runBlocking {
        val transport = FakeTransport(
            KosyncHttpResponse(401, """{"message":"Unauthorized","code":2001}"""),
        )
        try {
            client(transport).pushProgress("abc123", 0.5, "/page3")
            fail("expected KosyncException")
        } catch (e: KosyncException) {
            assertThat(e.status).isEqualTo(401)
            assertThat(e.code).isEqualTo(2001)
            assertThat(e.message).isEqualTo("Unauthorized")
        }
        Unit
    }

    @Test
    fun `fetchProgress parses escaped slashes sample in any field order`() = runBlocking {
        val body = """{"device_id":"1A2B3C4D5E6F","progress":"\/body\/DocFragment[11]\/body\/div\/p[7]\/text().123","document":"59d481d168cca6267322f150c5f6a2a3","percentage":0.4213,"timestamp":1790006348,"device":"Kobo_clara"}"""
        val transport = FakeTransport(KosyncHttpResponse(200, body))

        val progress = client(transport).fetchProgress("59d481d168cca6267322f150c5f6a2a3")

        val sent = transport.requests.single()
        assertThat(sent.method).isEqualTo("GET")
        assertThat(sent.path).isEqualTo("/syncs/progress/59d481d168cca6267322f150c5f6a2a3")

        assertThat(progress).isNotNull()
        assertThat(progress!!.document).isEqualTo("59d481d168cca6267322f150c5f6a2a3")
        assertThat(progress.progress).isEqualTo("/body/DocFragment[11]/body/div/p[7]/text().123")
        assertThat(progress.percentage).isEqualTo(0.4213)
        assertThat(progress.device).isEqualTo("Kobo_clara")
        assertThat(progress.deviceId).isEqualTo("1A2B3C4D5E6F")
        assertThat(progress.timestampEpochSeconds).isEqualTo(1790006348L)
        Unit
    }

    @Test
    fun `fetchProgress empty object means nothing stored`() = runBlocking {
        val transport = FakeTransport(KosyncHttpResponse(200, "{}"))
        assertThat(client(transport).fetchProgress("abc123")).isNull()
        Unit
    }

    @Test
    fun `register 201 is Success and sends md5 password`() = runBlocking {
        val transport = FakeTransport(KosyncHttpResponse(201, """{"username":"reader1"}"""))
        val result = client(transport).register()
        assertThat(result).isEqualTo(KosyncRegisterResult.Success("reader1"))

        val sent = transport.requests.single()
        assertThat(sent.method).isEqualTo("POST")
        assertThat(sent.path).isEqualTo("/users/create")
        assertThat(sent.body).contains("\"username\":\"reader1\"")
        assertThat(sent.body).contains("\"password\":\"5d7845ac6ee7cfffafc5fe5f35cf666d\"")
        Unit
    }

    @Test
    fun `register 402 code 2002 is UsernameTaken`() = runBlocking {
        val transport = FakeTransport(
            KosyncHttpResponse(402, """{"message":"Username already exists","code":2002}"""),
        )
        assertThat(client(transport).register())
            .isEqualTo(KosyncRegisterResult.UsernameTaken(2002))
        Unit
    }

    // ------------------------------------------------------------------
    // KosyncProgressCodec
    // ------------------------------------------------------------------

    @Test
    fun `pdfProgress and parsePdfPage round-trip 0-based`() {
        assertThat(KosyncProgressCodec.pdfProgress(11)).isEqualTo("/page12")
        assertThat(KosyncProgressCodec.parsePdfPage("/page12")).isEqualTo(11)
        assertThat(KosyncProgressCodec.parsePdfPage(KosyncProgressCodec.pdfProgress(0))).isEqualTo(0)
    }

    @Test
    fun `parsePdfPage rejects non-pdf locators`() {
        assertThat(KosyncProgressCodec.parsePdfPage("/body/DocFragment[11]/body/div/p[1]/text().123"))
            .isNull()
        assertThat(KosyncProgressCodec.parsePdfPage("0.4213")).isNull()
        assertThat(KosyncProgressCodec.parsePdfPage("/page0")).isNull()
        assertThat(KosyncProgressCodec.parsePdfPage("")).isNull()
    }

    @Test
    fun `epubProgress embeds 1-based fragment and char offset`() {
        val locator = KosyncProgressCodec.epubProgress(10, 123)
        assertThat(locator).contains("DocFragment[11]")
        assertThat(locator).endsWith("text().123")
        assertThat(locator).isEqualTo("/body/DocFragment[11]/body/div/p[1]/text().123")
    }

    @Test
    fun `fractionProgress is bare fraction string`() {
        assertThat(KosyncProgressCodec.fractionProgress(0.4213)).isEqualTo("0.4213")
    }
}
