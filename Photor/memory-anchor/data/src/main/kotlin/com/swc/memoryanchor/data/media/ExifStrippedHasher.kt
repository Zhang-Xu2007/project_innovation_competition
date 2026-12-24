package com.swc.memoryanchor.data.media

import java.io.InputStream
import java.security.MessageDigest

/**
 * 跨通道去重哈希（§3.3①-3，P1-1）：
 * 同一图片经 Picker（脱敏字节）与 MediaStore（原图字节）内容必然不同，
 * 故无 (volume, mediaStoreId) 时剥离 JPEG APP1（EXIF）元数据段后对剩余负载做 SHA-256。
 *
 * JPEG 段结构：FFD8 起始，随后若干 [FF xx lenHi lenLo payload] 段（len 含自身 2 字节），
 * SOS(FFDA) 之后为熵编码数据流直至文件尾。APP1 = FFE1。非 JPEG 输入退化为整流哈希。
 */
internal object ExifStrippedHasher {

    private const val MARKER_SOI = 0xD8
    private const val MARKER_APP1 = 0xE1
    private const val MARKER_SOS = 0xDA

    /** 流式读取，剥离 APP1 段后计算 SHA-256，输出小写十六进制。 */
    fun hashStripped(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffered = input.buffered(64 * 1024)
        val first = buffered.read()
        val second = buffered.read()
        if (first != 0xFF || second != MARKER_SOI) {
            // 非 JPEG：整流哈希（含已读两字节）
            if (first >= 0) digest.update(first.toByte())
            if (second >= 0) digest.update(second.toByte())
            pump(buffered, digest)
            return digest.hex()
        }
        digest.update(0xFF.toByte())
        digest.update(MARKER_SOI.toByte())
        while (true) {
            val markerLead = buffered.read()
            if (markerLead < 0) break
            val marker = buffered.read()
            if (marker < 0) {
                digest.update(markerLead.toByte())
                break
            }
            if (markerLead != 0xFF) {
                // 裸数据（不应出现于段区）：原样计入
                digest.update(markerLead.toByte())
                digest.update(marker.toByte())
                pump(buffered, digest)
                break
            }
            // 填充 FF 序列与独立标记（RST0-7 / TEM）无长度体
            if (marker == 0xFF || marker in 0xD0..0xD7 || marker == 0x01) {
                digest.update(0xFF.toByte())
                digest.update(marker.toByte())
                continue
            }
            val lenHi = buffered.read()
            val lenLo = buffered.read()
            if (lenHi < 0 || lenLo < 0) break
            val length = (lenHi shl 8) or lenLo
            val payloadLen = length - 2
            if (marker == MARKER_SOS) {
                // SOS 段头计入，其后熵编码流原样泵入直至 EOF
                digest.update(0xFF.toByte())
                digest.update(marker.toByte())
                digest.update(lenHi.toByte())
                digest.update(lenLo.toByte())
                pumpExact(buffered, digest, payloadLen)
                pump(buffered, digest)
                break
            }
            if (marker == MARKER_APP1) {
                skipFully(buffered, payloadLen) // 剥离 EXIF：不计入哈希
                continue
            }
            digest.update(0xFF.toByte())
            digest.update(marker.toByte())
            digest.update(lenHi.toByte())
            digest.update(lenLo.toByte())
            pumpExact(buffered, digest, payloadLen)
        }
        return digest.hex()
    }

    private fun pump(input: InputStream, digest: MessageDigest) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) return
            digest.update(buf, 0, n)
        }
    }

    private fun pumpExact(input: InputStream, digest: MessageDigest, bytes: Int) {
        var remaining = bytes
        val buf = ByteArray(minOf(64 * 1024, maxOf(remaining, 1)))
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) return
            digest.update(buf, 0, n)
            remaining -= n
        }
    }

    private fun skipFully(input: InputStream, bytes: Int) {
        var remaining = bytes.toLong()
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped <= 0) {
                if (input.read() < 0) return
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    private fun MessageDigest.hex(): String =
        digest().joinToString("") { "%02x".format(it) }
}
