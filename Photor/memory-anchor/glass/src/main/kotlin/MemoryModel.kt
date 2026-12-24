package com.photor.anchor.sandbox

import kotlinx.serialization.encodeToString
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.competition.aiphotostudio.module_editor.integration.EditorApp
import com.photor.anchor.contract.DataOriginTag
import com.photor.anchor.core.*
import com.photor.anchor.data.pickedPhotos
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

internal data class Entry(
    val id: String, val title: String, val body: String, val tags: List<String>,
    val cover: String?, val count: Int, val time: Long, val demo: Boolean,
    val phase: DraftPhase? = null, val target: String? = null
) {
    val date = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy.MM.dd"))
    val label get() = (if (demo) "示例 · " else "") + "$count 张照片"
    val action get() = when (phase) {
        null -> "导出记忆"
        is DraftPhase.Confirmed -> "保存到本机"
        DraftPhase.PhotoSelected, is DraftPhase.AiGenerating -> "生成示例文案"
        else -> if (title.isBlank()) "重新生成" else "确认草稿"
    }
}

class MemoryModel(application: Application) : AndroidViewModel(application) {
    private val app = application as EditorApp
    private val preferences=application.getSharedPreferences("photor_glass",Application.MODE_PRIVATE)
    private val exportJson = Json { prettyPrint = true; encodeDefaults = true }
    var opaque by mutableStateOf(preferences.getBoolean("opaque",false))
        private set
    fun reduceTransparency(value:Boolean) {
        opaque=value
        preferences.edit().putBoolean("opaque",value).apply()
    }
    fun writeExport(uri: Uri) {
        val json = exported ?: return
        runOperation {
            checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
            withContext(Dispatchers.Main) { exported = null }
            selected
        }
    }
    private val store by lazy { app.glassStore }
    private val service by lazy { sandboxService(store) }
    internal var entries by mutableStateOf<List<Entry>?>(null)
        private set
    internal var selected by mutableStateOf<String?>(null)
    internal var busy by mutableStateOf(false)
        private set
    internal var error by mutableStateOf<String?>(null)
    internal var exported by mutableStateOf<String?>(null)

    init { refresh() }

    // DraftStore exposes lookup by ID only. Keep the schema dependency here, read-only.
    private suspend fun readEntries(): List<Entry> {
        val ids = app.glassDatabase.memory().draftIds()
        val drafts = ids.mapNotNull { store.getById(it) }.map {
            Entry(it.draftId, it.title, it.description, it.tags, it.coverPhotoId, it.photoIds.size,
                it.updatedAtMs, it.dataOrigin == DataOriginTag.DEMO_FIXTURE, it.phase, it.targetEventId)
        }
        return drafts + service.savedEvents().sortedByDescending { it.updatedAtMs }.map {
            Entry(it.eventId, it.title, it.description, it.tags, it.coverPhotoId, it.photoIds.size,
                it.startEpochMs ?: it.updatedAtMs, it.dataOrigin == DataOriginTag.DEMO_FIXTURE)
        }
    }

    private fun runOperation(block: suspend () -> String?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val (id, list) = withContext(Dispatchers.IO) { block() to readEntries() }
                entries = list
                selected = id
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = "操作失败，请刷新后重试"
            } finally {
                busy = false
            }
        }
    }

    internal fun createProject(entry:Entry, open:(com.photor.anchor.contract.MemoryAnchorPackage)->Unit) = runOperation {
        val pkg=service.exportEventPackage(entry.id).getOrThrow()
        val uris=pkg.photos.mapNotNull { it.uri }.filter { it.startsWith("content://") }.distinct()
        check(uris.isNotEmpty())
        withContext(Dispatchers.Main) { open(pkg) }
        entry.id
    }

    fun refresh() = runOperation { null }

    fun create(uris: List<Uri>) = runOperation {
        val demo = uris.isEmpty()
        val creator = if (demo) service else sandboxService(store, app.pickedPhotos(store, uris))
        val origin = if (demo) DataOriginTag.DEMO_FIXTURE else DataOriginTag.REAL_ALBUM
        creator.createDraftFromPhotos(origin).getOrThrow().draftId
    }

    internal fun edit(entry: Entry, title: String, body:String) {
        val existing = entries?.firstOrNull { it.target == entry.id }
        runOperation {
            val id = if (entry.phase != null) entry.id else existing?.id ?: store.beginEdit(
                entry.id, UUID.randomUUID().toString(), System.currentTimeMillis()
            ).draftId
            service.updateDraftContent(id, title = title.trim(), description = body.trim()).getOrThrow().draftId
        }
    }

    internal fun advance(entry: Entry) = runOperation {
        val id = entry.id
        when {
            entry.phase == null -> {
                val pkg = service.exportEventPackage(id).getOrThrow()
                pkg.photos.forEach { photo ->
                    photo.uri?.let { uri ->
                        app.contentResolver.openInputStream(Uri.parse(uri)).use { check(it != null && it.read() >= 0) }
                    }
                }
                val json = exportJson.encodeToString(pkg)
                withContext(Dispatchers.Main) { exported = json }
                id
            }
            entry.phase is DraftPhase.Confirmed -> service.saveConfirmedDraft(id).getOrThrow().eventId
            entry.title.isBlank() -> service.requestAiDraft(id).getOrThrow().draftId
            else -> service.confirmDraft(id).getOrThrow().draftId
        }
    }
}
