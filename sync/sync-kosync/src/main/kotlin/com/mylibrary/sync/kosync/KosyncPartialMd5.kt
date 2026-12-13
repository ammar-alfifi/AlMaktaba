package com.mylibrary.sync.kosync

import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest

/**
 * KOReader's partial MD5, reproduced faithfully from
 * `frontend/util.lua` (`getPartialMD5`, verified against koreader/koreader
 * lines 1094-1112).
 *
 * Algorithm (Lua):
 * ```
 * step = 1024, size = 1024
 * for i = -1 .. 10:
 *     offset = 1024 << (2*i)   -- i=-1 -> 256, i=0 -> 1024, i=1 -> 4096, ...
 *     seek to offset; read up to 1024 bytes
 *     if read returns nil (offset >= file size) BREAK
 *     md5.update(sample)
 * return lowercase hex md5
 * ```
 *
 * In this implementation the offsets are computed as
 * `256L shl (2 * (i + 1))` for `i` in `-1..10`, which is exactly
 * `1024 << (2*i)`: 256, 1024, 4096, 16384, 65536, 262144, 1048576,
 * 4194304, 16777216, 67108864, 268435456, 1073741824.
 *
 * Edge reproduced on purpose: a file of size <= 256 bytes yields no samples
 * at all (the first read at offset 256 already fails), so the digest is the
 * MD5 of the empty string, `d41d8cd98f00b204e9800998ecf8427e`. This is a
 * known KOReader quirk, not a bug to "fix" — the server computes the same
 * value, so document identity stays consistent either way.
 */
object KosyncPartialMd5 {

    private const val SAMPLE_SIZE = 1024

    /**
     * Opens [openChannel] once, digests it and closes the channel.
     * Used for real files (e.g. `FileChannel.open(path, READ)`).
     */
    fun digest(openChannel: () -> SeekableByteChannel): String {
        val channel = openChannel()
        return try {
            digest(channel)
        } finally {
            channel.close()
        }
    }

    /**
     * Digests [channel] using the KOReader sampling offsets.
     * Does **not** close [channel]; ownership stays with the caller.
     */
    fun digest(channel: SeekableByteChannel): String =
        md5OfSamples { offset, length -> readAt(channel, offset, length) }

    /**
     * Same sampling over an in-memory [ByteArray]. `internal`: exists so tests
     * can pin the golden vectors without temp files; production code should
     * call [digest] with a real channel so large books are never loaded whole.
     */
    internal fun digestBytes(bytes: ByteArray): String =
        md5OfSamples { offset, length ->
            if (offset >= bytes.size) {
                null
            } else {
                val end = minOf(bytes.size.toLong(), offset + length)
                bytes.copyOfRange(offset.toInt(), end.toInt())
            }
        }

    /**
     * Lowercase hex MD5 of [data]. Used for the kosync auth key
     * (`x-auth-key` is the MD5 hex of the plaintext password).
     */
    fun md5Hex(data: ByteArray): String = toHex(md5().digest(data))

    private fun md5OfSamples(readAt: (offset: Long, length: Int) -> ByteArray?): String {
        val digest = md5()
        for (i in -1..10) {
            val offset = 256L shl (2 * (i + 1)) // == 1024L shl (2*i)
            val sample = readAt(offset, SAMPLE_SIZE) ?: break
            digest.update(sample)
        }
        return toHex(digest.digest())
    }

    /**
     * Reads up to [length] bytes at absolute [offset] without disturbing the
     * caller's logical position beyond what sampling requires. Returns null
     * when [offset] is at/past EOF (the Lua `read` returning nil -> BREAK),
     * otherwise the bytes read (fewer than [length] at EOF is fine).
     */
    private fun readAt(channel: SeekableByteChannel, offset: Long, length: Int): ByteArray? {
        channel.position(offset)
        val buffer = ByteBuffer.allocate(length)
        while (true) {
            val read = channel.read(buffer)
            if (read < 0) {
                // EOF. If we read nothing at all, this sample fails -> break.
                return if (buffer.position() == 0) null else buffer.array().copyOf(buffer.position())
            }
            if (read == 0 || !buffer.hasRemaining()) break
        }
        return buffer.array().copyOf(buffer.position())
    }

    private fun md5(): MessageDigest = MessageDigest.getInstance("MD5")

    private fun toHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
