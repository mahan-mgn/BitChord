package com.music.bitchord.download

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Prepends an ID3v2.3 metadata block — title, artist, album, album artist,
 * genre, lyrics and front cover art — to an already-downloaded MP3 file.
 *
 * Strips any leading ID3v2 tag before writing so progressive MP3 downloads
 * from SoundCloud receive clean UTF-16LE tags and high-res cover art while
 * leaving every MPEG audio frame untouched. Unrecognised byte arrays are
 * returned by the same reference unchanged.
 */
object Mp3Tagger {

    fun tag(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        cover: ByteArray?,
        coverIsPng: Boolean,
        genre: String? = null,
        year: String? = null,
        bpm: Int? = null,
        label: String? = null,
        comment: String? = null,
        sourceUrl: String? = null,
    ): ByteArray {
        if (!looksLikeMp3(bytes)) return bytes

        val frames = mutableListOf<ByteArray>()
        if (title.isNotBlank()) frames += textFrame("TIT2", title.trim())
        if (artist.isNotBlank()) {
            frames += textFrame("TPE1", artist.trim())
            frames += textFrame("TPE2", artist.trim())
        }
        if (!album.isNullOrBlank()) frames += textFrame("TALB", album.trim())
        if (!genre.isNullOrBlank()) frames += textFrame("TCON", genre.trim())
        if (!year.isNullOrBlank()) {
            val y = year.trim().take(4)
            if (y.length == 4 && y.all(Char::isDigit)) frames += textFrame("TYER", y)
        }
        if (bpm != null && bpm > 0) frames += textFrame("TBPM", bpm.toString())
        if (!label.isNullOrBlank()) frames += textFrame("TPUB", label.trim())
        if (!comment.isNullOrBlank()) frames += commentFrame(comment.trim())
        if (!sourceUrl.isNullOrBlank()) frames += userTextFrame("SOURCE_URL", sourceUrl.trim())
        if (!lyrics.isNullOrBlank()) frames += lyricsFrame(lyrics.trim())
        if (cover != null && cover.isNotEmpty()) frames += apicFrame(cover, coverIsPng)
        if (frames.isEmpty()) return bytes

        val bodySize = frames.sumOf { it.size }
        val audioOffset = existingId3v2Length(bytes)
        val audioLen = bytes.size - audioOffset
        if (audioLen <= 0) return bytes

        val out = ByteArrayOutputStream(10 + bodySize + audioLen)
        out.write("ID3".toByteArray(Charsets.US_ASCII))
        out.write(0x03) // ID3v2.3
        out.write(0x00)
        out.write(0x00)
        out.write(syncsafeU32(bodySize))
        for (f in frames) out.write(f)
        out.write(bytes, audioOffset, audioLen)
        return out.toByteArray()
    }

    private fun looksLikeMp3(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            return true
        }
        return (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0
    }

    private fun existingId3v2Length(bytes: ByteArray): Int {
        if (bytes.size < 10) return 0
        if (bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
            return 0
        }
        val flags = bytes[5].toInt() and 0xFF
        val size = ((bytes[6].toInt() and 0x7F) shl 21) or
            ((bytes[7].toInt() and 0x7F) shl 14) or
            ((bytes[8].toInt() and 0x7F) shl 7) or
            (bytes[9].toInt() and 0x7F)
        val total = 10 + size + if ((flags and 0x10) != 0) 10 else 0
        return if (total in 11 until bytes.size) total else 0
    }

    private fun frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArray(10 + payload.size)
        id.toByteArray(Charsets.US_ASCII).copyInto(out, 0)
        ByteBuffer.wrap(out, 4, 4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size)
        payload.copyInto(out, 10)
        return out
    }

    private fun utf16LeWithBom(text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_16LE)
        val out = ByteArray(2 + body.size)
        out[0] = 0xFF.toByte()
        out[1] = 0xFE.toByte()
        body.copyInto(out, 2)
        return out
    }

    private fun textFrame(id: String, value: String): ByteArray {
        val text = utf16LeWithBom(value)
        val payload = ByteArray(1 + text.size)
        payload[0] = 0x01 // UTF-16 with BOM
        text.copyInto(payload, 1)
        return frame(id, payload)
    }

    private fun lyricsFrame(lyrics: String): ByteArray {
        val text = utf16LeWithBom(lyrics)
        val payload = ByteArray(1 + 3 + 4 + text.size)
        payload[0] = 0x01
        "eng".toByteArray(Charsets.US_ASCII).copyInto(payload, 1)
        payload[4] = 0xFF.toByte()
        payload[5] = 0xFE.toByte()
        payload[6] = 0x00
        payload[7] = 0x00
        text.copyInto(payload, 8)
        return frame("USLT", payload)
    }

    private fun commentFrame(comment: String): ByteArray {
        val text = utf16LeWithBom(comment)
        val payload = ByteArray(1 + 3 + 4 + text.size)
        payload[0] = 0x01
        "eng".toByteArray(Charsets.US_ASCII).copyInto(payload, 1)
        payload[4] = 0xFF.toByte()
        payload[5] = 0xFE.toByte()
        payload[6] = 0x00
        payload[7] = 0x00
        text.copyInto(payload, 8)
        return frame("COMM", payload)
    }

    private fun userTextFrame(description: String, value: String): ByteArray {
        val desc = utf16LeWithBom(description)
        val body = utf16LeWithBom(value)
        val payload = ByteArray(1 + desc.size + 2 + body.size)
        payload[0] = 0x01
        desc.copyInto(payload, 1)
        payload[1 + desc.size] = 0x00
        payload[1 + desc.size + 1] = 0x00
        body.copyInto(payload, 1 + desc.size + 2)
        return frame("TXXX", payload)
    }

    private fun apicFrame(cover: ByteArray, isPng: Boolean): ByteArray {
        val mime = (if (isPng) "image/png" else "image/jpeg").toByteArray(Charsets.US_ASCII)
        val payload = ByteArray(1 + mime.size + 1 + 1 + 1 + cover.size)
        var pos = 0
        payload[pos++] = 0x00 // ISO-8859-1
        mime.copyInto(payload, pos)
        pos += mime.size
        payload[pos++] = 0x00
        payload[pos++] = 0x03 // Front cover
        payload[pos++] = 0x00
        cover.copyInto(payload, pos)
        return frame("APIC", payload)
    }

    private fun syncsafeU32(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )
}
