package com.photor.anchor.data

import kotlinx.serialization.encodeToString
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.photor.anchor.contract.ExportedMemoryPhoto

import com.photor.anchor.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import java.io.File

@Entity(tableName = "memory_draft")
internal data class DraftRow(@PrimaryKey val draftId: String, val payload: String)

@Entity(tableName = "memory_event")
internal data class EventRow(@PrimaryKey val eventId: String, val version: Long, val payload: String)

@Entity(tableName = "commit_receipt")
internal data class ReceiptRow(@PrimaryKey val draftId: String, val payload: String)

@Entity(tableName = "photo_asset")
internal data class PhotoRow(@PrimaryKey val photoId: String, val metadata: String? = null)

@Entity(
    tableName = "memory_event_photo",
    primaryKeys = ["eventId", "photoId"],
    indices = [Index("photoId"), Index("eventId", "ordinal", unique = true)],
    foreignKeys = [
        ForeignKey(EventRow::class, ["eventId"], ["eventId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PhotoRow::class, ["photoId"], ["photoId"], onDelete = ForeignKey.RESTRICT)
    ]
)
internal data class EventPhotoRow(val eventId: String, val photoId: String, val ordinal: Int)

@Database(
    entities = [DraftRow::class, EventRow::class, ReceiptRow::class, PhotoRow::class, EventPhotoRow::class],
    version = 2, exportSchema = false
)
abstract class MemoryDatabase : RoomDatabase() {
    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SupportSQLiteDatabase) {
                connection.execSQL("ALTER TABLE photo_asset ADD COLUMN metadata TEXT")
            }
        }
    }

    internal abstract fun memory(): MemoryDao
}

@Dao
internal abstract class MemoryDao {
    @Query("SELECT draftId FROM memory_draft ORDER BY rowid DESC")
    abstract suspend fun draftIds(): List<String>

    @Query("SELECT payload FROM memory_draft WHERE draftId = :id")
    abstract suspend fun draft(id: String): String?

    @Query("SELECT payload FROM commit_receipt WHERE draftId = :id")
    abstract suspend fun receipt(id: String): String?

    @Query("SELECT * FROM memory_event WHERE eventId = :id")
    abstract suspend fun event(id: String): EventRow?

    @Query("SELECT * FROM memory_event ORDER BY rowid")
    abstract suspend fun allEvents(): List<EventRow>

    @Query("SELECT photoId FROM memory_event_photo WHERE eventId = :id ORDER BY ordinal")
    abstract suspend fun photos(id: String): List<String>

    @Query("""SELECT p.* FROM photo_asset p
        JOIN memory_event_photo l ON p.photoId = l.photoId
        WHERE l.eventId = :id ORDER BY l.ordinal""")
    abstract suspend fun linkedPhotos(id: String): List<PhotoRow>

    @Transaction
    open suspend fun savedEventPhotos(id: String): SavedEventPhotos {
        val row = event(id) ?: throw NoSuchElementException("Missing event")
        val photos = linkedPhotos(id).map { photo ->
            photo.metadata?.let { Json.decodeFromString<ExportedMemoryPhoto>(it) }
                ?: ExportedMemoryPhoto(photo.photoId)
        }
        return SavedEventPhotos(
            Json.decodeFromString<MemoryEvent>(row.payload).copy(photoIds = photos.map { it.photoId }),
            photos
        )
    }

    @Query("SELECT photoId FROM photo_asset")
    abstract suspend fun photoIds(): List<String>

    @Query("DELETE FROM memory_event WHERE eventId = :id AND version = :version")
    abstract suspend fun delete(id: String, version: Long): Int

    @Query("DELETE FROM memory_event_photo WHERE eventId = :id")
    abstract suspend fun clearLinks(id: String)

    @Query("DELETE FROM memory_draft WHERE draftId = :id")
    abstract suspend fun consume(id: String)

    @Upsert abstract suspend fun putDraft(row: DraftRow)
    @Upsert abstract suspend fun putEvent(row: EventRow)
    @Insert abstract suspend fun putReceipt(row: ReceiptRow)
    @Insert abstract suspend fun link(rows: List<EventPhotoRow>)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun register(rows: List<PhotoRow>)

    private suspend fun EventRow.read() =
        Json.decodeFromString<MemoryEvent>(payload).copy(photoIds = photos(eventId))

    @Transaction
    open suspend fun events(): List<MemoryEvent> = allEvents().map { it.read() }

    @Transaction
    open suspend fun save(expectedEpoch: Long?, updated: MemoryDraft): Boolean {
        val id = updated.draftId
        val old = draft(id)?.let { Json.decodeFromString<MemoryDraft>(it) }
        if (receipt(id) != null || old?.draftEpoch != expectedEpoch ||
            (expectedEpoch != null && updated.draftEpoch <= expectedEpoch)
        ) return false
        register(updated.photoIds.map(::PhotoRow))
        putDraft(DraftRow(id, Json.encodeToString(updated)))
        return true
    }

    @Transaction
    open suspend fun edit(eventId: String, id: String, nowMs: Long): MemoryDraft {
        val draft = MemoryDraft.edit(id, checkNotNull(event(eventId)).read(), nowMs)
        check(save(null, draft))
        return draft
    }

    @Transaction
    open suspend fun commit(command: VerifiedCommitCommand): MemoryEvent {
        val id = command.draftId
        receipt(id)?.let { return Json.decodeFromString(it) }
        val draft = Json.decodeFromString<MemoryDraft>(checkNotNull(draft(id)))
        val previous = command.targetEventId?.let { event(it)?.read() }
        val saved = command.verifyAndBuild(draft, previous)
        val eventId = saved.eventId
        putEvent(EventRow(eventId, saved.version, Json.encodeToString(saved.copy(photoIds = emptyList()))))
        clearLinks(eventId)
        link(saved.photoIds.mapIndexed { index, photo -> EventPhotoRow(eventId, photo, index) })
        putReceipt(ReceiptRow(id, Json.encodeToString(saved)))
        consume(id)
        return saved
    }
}

class RoomMemoryStore(private val database: MemoryDatabase) : LocalMemoryStore, AutoCloseable {
    private val dao = database.memory()
    override fun close() = database.close()
    override suspend fun getById(draftId: String) =
        dao.draft(draftId)?.let { Json.decodeFromString<MemoryDraft>(it) }
    override suspend fun receipt(draftId: String) =
        dao.receipt(draftId)?.let { Json.decodeFromString<MemoryEvent>(it) }
    override suspend fun upsertWithEpochCheck(expectedEpoch: Long?, updated: MemoryDraft) =
        dao.save(expectedEpoch, updated)
    override suspend fun events() = dao.events()
    override suspend fun deleteEvent(eventId: String, expectedVersion: Long) =
        dao.delete(eventId, expectedVersion) == 1
    override suspend fun beginEdit(eventId: String, draftId: String, nowMs: Long) =
        dao.edit(eventId, draftId, nowMs)
    internal suspend fun registerPhotos(photos: List<ExportedMemoryPhoto>) =
        dao.register(photos.map { PhotoRow(it.photoId, Json.encodeToString(it)) })

    override suspend fun savedEventPhotos(eventId: String) = dao.savedEventPhotos(eventId)

    internal suspend fun photoIds() = dao.photoIds()

    override suspend fun commit(command: VerifiedCommitCommand) = try {
        Result.success(dao.commit(command))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure<MemoryEvent>(error)
    }
}
