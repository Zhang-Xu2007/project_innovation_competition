package com.swc.memoryanchor.feature

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 轻量时间标签工具（中文文案，java.time 在 minSdk 26 原生可用）。 */
internal object Format {

    private fun zone(zoneId: String?): ZoneId =
        zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()

    fun dateTime(epochMs: Long?, zoneId: String? = null): String {
        if (epochMs == null) return ""
        val dt = Instant.ofEpochMilli(epochMs).atZone(zone(zoneId))
        return dt.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
    }

    fun date(epochMs: Long?, zoneId: String? = null): String {
        if (epochMs == null) return ""
        val dt = Instant.ofEpochMilli(epochMs).atZone(zone(zoneId))
        return dt.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
    }

    fun shortTime(epochMs: Long?, zoneId: String? = null): String {
        if (epochMs == null) return ""
        val dt = Instant.ofEpochMilli(epochMs).atZone(zone(zoneId))
        return dt.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
    }

    fun spanLabel(start: Long?, end: Long?, zoneId: String? = null): String {
        if (start == null) return "时间未知"
        val s = date(start, zoneId)
        val e = end?.let { date(it, zoneId) }
        return if (e != null && e != s) "$s — $e" else s
    }
}
