package com.swc.memoryanchor.core

import java.security.MessageDigest

object AnnotationKey {

    /**
     * 注释唯一键：SHA-256(namespace | contentHash | normalizedInputDigest | modelVersion | promptVersion | schemaVersion)。
     * 竖线分隔六段，UTF-8 编码，输出小写十六进制 —— 云端透传为 Idempotency-Key。
     */
    fun compute(
        namespace: String,
        contentHash: String,
        normalizedInputDigest: String,
        modelVersion: String,
        promptVersion: String,
        schemaVersion: String
    ): String {
        val payload = listOf(
            namespace, contentHash, normalizedInputDigest, modelVersion, promptVersion, schemaVersion
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
