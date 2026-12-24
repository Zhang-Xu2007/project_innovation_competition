package com.swc.memoryanchor.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 架构 §4 的 13 张核心表全量保留（无裁剪）。
 * (0,0)/越界坐标 CHECK 由 [MemoryAnchorDatabase] 的回调以 SQLite trigger 形式注入
 * （Room 不支持 @Entity 声明 CHECK 约束），仓库层另以 GeoMath.sanitizeWgs84 前置拦截。
 * 枚举列一律以 String 存储（映射在仓库层），避免 TypeConverter 黑盒。
 */

@Entity(
    tableName = "photo",
    foreignKeys = [
        ForeignKey(
            entity = AnnotationEntity::class,
            parentColumns = ["annotation_key"],
            childColumns = ["active_annotation_key"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["content_hash"], unique = true),
        Index("taken_at_epoch_ms", "photo_id"),
        Index("active_annotation_key")
    ]
)
internal data class PhotoEntity(
    @PrimaryKey @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "taken_at_epoch_ms") val takenAtEpochMs: Long?,
    @ColumnInfo(name = "zone_id") val zoneId: String?,
    @ColumnInfo(name = "time_source") val timeSource: String,
    @ColumnInfo(name = "raw_lat_wgs84") val rawLatWgs84: Double?,
    @ColumnInfo(name = "raw_lon_wgs84") val rawLonWgs84: Double?,
    @ColumnInfo(name = "input_rev") val inputRev: Long,
    @ColumnInfo(name = "imported_at_epoch_ms") val importedAtEpochMs: Long,
    @ColumnInfo(name = "is_junk_excluded") val isJunkExcluded: Boolean,
    @ColumnInfo(name = "active_annotation_key") val activeAnnotationKey: String?
)

@Entity(
    tableName = "source_ref",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("volume", "media_store_id"),
        Index("access_state", "granted_at_epoch_ms"),
        Index("photo_id")
    ]
)
internal data class SourceRefEntity(
    @PrimaryKey @ColumnInfo(name = "uri") val uri: String,
    @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "volume") val volume: String?,
    @ColumnInfo(name = "media_store_id") val mediaStoreId: Long?,
    @ColumnInfo(name = "generation") val generation: Long?,
    @ColumnInfo(name = "access_state") val accessState: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "granted_at_epoch_ms") val grantedAtEpochMs: Long
)

@Entity(
    tableName = "place_fix",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["neighbor_photo_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index("city", "location_source"),
        Index("neighbor_photo_id")
    ]
)
internal data class PlaceFixEntity(
    @PrimaryKey @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "neighbor_photo_id") val neighborPhotoId: String?,
    @ColumnInfo(name = "city") val city: String?,
    @ColumnInfo(name = "district") val district: String?,
    @ColumnInfo(name = "poi") val poi: String?,
    @ColumnInfo(name = "location_source") val locationSource: String,
    @ColumnInfo(name = "confidence") val confidence: Double,
    @ColumnInfo(name = "is_locked_by_user") val isLockedByUser: Boolean,
    @ColumnInfo(name = "rev") val rev: Long
)

@Entity(
    tableName = "annotation",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("photo_id", "created_at_epoch_ms")
    ]
)
internal data class AnnotationEntity(
    @PrimaryKey @ColumnInfo(name = "annotation_key") val annotationKey: String,
    @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "model_version") val modelVersion: String,
    @ColumnInfo(name = "prompt_version") val promptVersion: String,
    @ColumnInfo(name = "schema_version") val schemaVersion: String,
    @ColumnInfo(name = "input_digest") val inputDigest: String,
    @ColumnInfo(name = "tags_json") val tagsJson: String,
    @ColumnInfo(name = "aesthetic_score") val aestheticScore: Double,
    @ColumnInfo(name = "representative_score") val representativeScore: Double,
    @ColumnInfo(name = "caption") val caption: String,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long
)

@Entity(
    tableName = "photo_people_note",
    primaryKeys = ["photo_id", "label"],
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("label")
    ]
)
internal data class PhotoPeopleNoteEntity(
    @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "label") val label: String,
    @ColumnInfo(name = "updated_at_epoch_ms") val updatedAtEpochMs: Long
)

@Entity(
    tableName = "anchor",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["cover_photo_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index("kind", "phase", "end_epoch_ms"),
        Index("cover_photo_id"),
        Index(value = ["candidate_key"], unique = true)
    ]
)
internal data class AnchorEntity(
    @PrimaryKey @ColumnInfo(name = "anchor_id") val anchorId: String,
    @ColumnInfo(name = "kind") val kind: String, // THEME / EVENT
    @ColumnInfo(name = "candidate_key") val candidateKey: String,
    @ColumnInfo(name = "phase") val phase: String?, // TripPhase 名；主题卡恒为 null
    @ColumnInfo(name = "primary_city") val primaryCity: String?,
    @ColumnInfo(name = "dest_lat") val destLat: Double?,
    @ColumnInfo(name = "dest_lon") val destLon: Double?,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "summary") val summary: String?,
    @ColumnInfo(name = "start_epoch_ms") val startEpochMs: Long?,
    @ColumnInfo(name = "end_epoch_ms") val endEpochMs: Long?,
    @ColumnInfo(name = "last_away_epoch_ms") val lastAwayEpochMs: Long?,
    @ColumnInfo(name = "grace_until_epoch_ms") val graceUntilEpochMs: Long?,
    @ColumnInfo(name = "signal_at_epoch_ms") val signalAtEpochMs: Long?,
    @ColumnInfo(name = "generation_reason") val generationReason: String,
    @ColumnInfo(name = "perspective") val perspective: String,
    @ColumnInfo(name = "data_origin") val dataOrigin: String,
    @ColumnInfo(name = "rev") val rev: Long,
    @ColumnInfo(name = "published_rev") val publishedRev: Long?,
    @ColumnInfo(name = "cover_photo_id") val coverPhotoId: String?,
    @ColumnInfo(name = "actual_time_span_label") val actualTimeSpanLabel: String?,
    @ColumnInfo(name = "is_cold_start_fallback") val isColdStartFallback: Boolean
)

@Entity(
    tableName = "anchor_member",
    primaryKeys = ["anchor_id", "photo_id"],
    foreignKeys = [
        ForeignKey(
            entity = AnchorEntity::class,
            parentColumns = ["anchor_id"],
            childColumns = ["anchor_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("anchor_id", "is_excluded", "rank_score"),
        Index("photo_id")
    ]
)
internal data class AnchorMemberEntity(
    @ColumnInfo(name = "anchor_id") val anchorId: String,
    @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "rank_score") val rankScore: Double,
    @ColumnInfo(name = "selected_reason") val selectedReason: String,
    @ColumnInfo(name = "is_excluded") val isExcluded: Boolean,
    @ColumnInfo(name = "added_manually") val addedManually: Boolean
)

@Entity(
    tableName = "recap_section",
    foreignKeys = [
        ForeignKey(
            entity = AnchorEntity::class,
            parentColumns = ["anchor_id"],
            childColumns = ["anchor_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["anchor_id", "ordinal"], unique = true),
        Index("anchor_id", "local_day", "day_slot")
    ]
)
internal data class RecapSectionEntity(
    @PrimaryKey @ColumnInfo(name = "section_id") val sectionId: String,
    @ColumnInfo(name = "anchor_id") val anchorId: String,
    @ColumnInfo(name = "local_day") val localDay: String?,
    @ColumnInfo(name = "day_slot") val daySlot: String,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "heading") val heading: String,
    @ColumnInfo(name = "narrative") val narrative: String,
    @ColumnInfo(name = "poetic_quote") val poeticQuote: String?,
    @ColumnInfo(name = "tags_json") val tagsJson: String,
    @ColumnInfo(name = "input_digest") val inputDigest: String
)

@Entity(
    tableName = "section_photo",
    primaryKeys = ["section_id", "photo_id"],
    foreignKeys = [
        ForeignKey(
            entity = RecapSectionEntity::class,
            parentColumns = ["section_id"],
            childColumns = ["section_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["section_id", "ordinal"], unique = true),
        Index("photo_id")
    ]
)
internal data class SectionPhotoEntity(
    @ColumnInfo(name = "section_id") val sectionId: String,
    @ColumnInfo(name = "photo_id") val photoId: String,
    @ColumnInfo(name = "ordinal") val ordinal: Int
)

@Entity(
    tableName = "place_knowledge_cache",
    indices = [
        Index(
            value = ["entity_name", "city", "entity_type", "lang", "source_version"],
            unique = true
        )
    ]
)
internal data class PlaceKnowledgeCacheEntity(
    @PrimaryKey @ColumnInfo(name = "cache_id") val cacheId: String,
    @ColumnInfo(name = "entity_name") val entityName: String,
    @ColumnInfo(name = "city") val city: String?,
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "lang") val lang: String,
    @ColumnInfo(name = "source_version") val sourceVersion: String,
    @ColumnInfo(name = "brief_text") val briefText: String,
    @ColumnInfo(name = "poetic_line") val poeticLine: String,
    @ColumnInfo(name = "evidence_json") val evidenceJson: String,
    @ColumnInfo(name = "verification_level") val verificationLevel: String,
    @ColumnInfo(name = "fetched_at_epoch_ms") val fetchedAtEpochMs: Long
)

@Entity(
    tableName = "user_edit",
    foreignKeys = [
        ForeignKey(
            entity = AnchorEntity::class,
            parentColumns = ["anchor_id"],
            childColumns = ["anchor_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["anchor_id", "target_key", "field"], unique = true),
        Index("anchor_id", "is_orphaned")
    ]
)
internal data class UserEditEntity(
    @PrimaryKey @ColumnInfo(name = "edit_id") val editId: String,
    @ColumnInfo(name = "anchor_id") val anchorId: String,
    @ColumnInfo(name = "target_key") val targetKey: String,
    @ColumnInfo(name = "field") val field: String,
    @ColumnInfo(name = "value") val value: String?,
    @ColumnInfo(name = "is_hidden") val isHidden: Boolean,
    @ColumnInfo(name = "is_orphaned") val isOrphaned: Boolean,
    @ColumnInfo(name = "rev") val rev: Long,
    @ColumnInfo(name = "updated_at_epoch_ms") val updatedAtEpochMs: Long
)

@Entity(
    tableName = "feedback",
    foreignKeys = [
        ForeignKey(
            entity = AnchorEntity::class,
            parentColumns = ["anchor_id"],
            childColumns = ["anchor_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index("topic", "created_at_epoch_ms"),
        Index("anchor_id"),
        Index("photo_id")
    ]
)
internal data class FeedbackEntity(
    @PrimaryKey @ColumnInfo(name = "op_id") val opId: String,
    @ColumnInfo(name = "anchor_id") val anchorId: String?,
    @ColumnInfo(name = "photo_id") val photoId: String?,
    @ColumnInfo(name = "topic") val topic: String,
    @ColumnInfo(name = "action") val action: String,
    @ColumnInfo(name = "weight") val weight: Double,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long
)

@Entity(
    tableName = "background_job",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photo_id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AnchorEntity::class,
            parentColumns = ["anchor_id"],
            childColumns = ["anchor_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("state", "next_run_epoch_ms"),
        Index("state", "lease_until_epoch_ms"),
        Index("photo_id"),
        Index("anchor_id")
    ]
)
internal data class BackgroundJobEntity(
    @PrimaryKey @ColumnInfo(name = "job_key") val jobKey: String,
    @ColumnInfo(name = "photo_id") val photoId: String?,
    @ColumnInfo(name = "anchor_id") val anchorId: String?,
    @ColumnInfo(name = "job_kind") val jobKind: String, // PHOTO_ANNOTATE / RECAP_COMPOSE / PLACE_ENRICH
    @ColumnInfo(name = "input_rev") val inputRev: Long,
    @ColumnInfo(name = "payload_json") val payloadJson: String?,
    @ColumnInfo(name = "state") val state: String, // PENDING / RUNNING / DONE / FAILED
    @ColumnInfo(name = "lease_until_epoch_ms") val leaseUntilEpochMs: Long?,
    @ColumnInfo(name = "lease_token") val leaseToken: String?,
    @ColumnInfo(name = "attempt") val attempt: Int,
    @ColumnInfo(name = "next_run_epoch_ms") val nextRunEpochMs: Long,
    @ColumnInfo(name = "last_error") val lastError: String?
)
