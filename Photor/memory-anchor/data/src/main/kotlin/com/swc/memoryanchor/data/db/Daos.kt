package com.swc.memoryanchor.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
internal interface PhotoDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(photo: PhotoEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSourceRef(ref: SourceRefEntity): Long

    @Query("SELECT * FROM photo WHERE photo_id = :photoId")
    suspend fun getById(photoId: String): PhotoEntity?

    @Query("SELECT * FROM photo WHERE content_hash = :contentHash")
    suspend fun getByContentHash(contentHash: String): PhotoEntity?

    @Query(
        "SELECT p.* FROM photo p INNER JOIN source_ref s ON s.photo_id = p.photo_id " +
            "WHERE s.volume = :volume AND s.media_store_id = :mediaStoreId LIMIT 1"
    )
    suspend fun getByVolumeMediaId(volume: String, mediaStoreId: Long): PhotoEntity?

    @Query("SELECT * FROM photo WHERE is_junk_excluded = 0")
    fun observeAllActive(): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM photo WHERE is_junk_excluded = 0")
    suspend fun getAllActive(): List<PhotoEntity>

    @Query(
        "SELECT * FROM photo WHERE taken_at_epoch_ms BETWEEN :fromMs AND :toMs AND photo_id != :excludePhotoId"
    )
    suspend fun getTakenInWindow(excludePhotoId: String, fromMs: Long, toMs: Long): List<PhotoEntity>

    @Query("UPDATE photo SET active_annotation_key = :annotationKey WHERE photo_id = :photoId")
    suspend fun setActiveAnnotation(photoId: String, annotationKey: String?)

    @Upsert
    suspend fun upsertPlaceFix(fix: PlaceFixEntity)

    @Query("SELECT * FROM place_fix WHERE photo_id = :photoId")
    suspend fun getPlaceFix(photoId: String): PlaceFixEntity?

    @Query("SELECT * FROM place_fix WHERE photo_id IN (:photoIds)")
    fun observePlaceFixes(photoIds: List<String>): Flow<List<PlaceFixEntity>>

    @Query("SELECT * FROM place_fix")
    suspend fun getAllPlaceFixes(): List<PlaceFixEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAnnotation(annotation: AnnotationEntity): Long

    @Query("SELECT * FROM annotation WHERE annotation_key = :annotationKey")
    suspend fun getAnnotation(annotationKey: String): AnnotationEntity?

    @Query("SELECT * FROM annotation WHERE photo_id IN (:photoIds)")
    fun observeAnnotationsFor(photoIds: List<String>): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotation WHERE photo_id IN (:photoIds)")
    suspend fun getAnnotationsFor(photoIds: List<String>): List<AnnotationEntity>

    @Query("DELETE FROM photo_people_note WHERE photo_id = :photoId")
    suspend fun clearPeopleNotes(photoId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPeopleNotes(notes: List<PhotoPeopleNoteEntity>)

    @Query("SELECT DISTINCT label FROM photo_people_note")
    fun observeDistinctLabels(): Flow<List<String>>

    @Query("SELECT label FROM photo_people_note WHERE photo_id = :photoId")
    suspend fun getPeopleLabels(photoId: String): List<String>

    @Query("SELECT * FROM photo_people_note WHERE photo_id IN (:photoIds)")
    fun observeLabelsFor(photoIds: List<String>): Flow<List<PhotoPeopleNoteEntity>>

    @Query("SELECT * FROM source_ref WHERE photo_id = :photoId")
    suspend fun getSourceRefs(photoId: String): List<SourceRefEntity>

    @Query("SELECT * FROM source_ref WHERE photo_id IN (:photoIds)")
    suspend fun getSourceRefsFor(photoIds: List<String>): List<SourceRefEntity>

    @Query("UPDATE source_ref SET generation = :generation WHERE uri = :uri")
    suspend fun updateSourceGeneration(uri: String, generation: Long?)
}

@Dao
internal interface AnchorDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(anchor: AnchorEntity): Long

    @Query("SELECT * FROM anchor WHERE anchor_id = :anchorId")
    suspend fun getById(anchorId: String): AnchorEntity?

    @Query("SELECT * FROM anchor WHERE candidate_key = :candidateKey")
    suspend fun getByCandidateKey(candidateKey: String): AnchorEntity?

    @Query("SELECT * FROM anchor WHERE anchor_id = :anchorId")
    fun observeById(anchorId: String): Flow<AnchorEntity?>

    @Query("SELECT * FROM anchor WHERE kind = :kind")
    fun observeByKind(kind: String): Flow<List<AnchorEntity>>

    @Query("SELECT * FROM anchor WHERE kind = 'EVENT' AND phase = :phase")
    suspend fun getEventsInPhase(phase: String): List<AnchorEntity>

    /** 乐观锁核心（§3.3③）：命中 0 行即版本漂移，调用方重读重判。 */
    @Query(
        "UPDATE anchor SET phase = :phase, last_away_epoch_ms = :lastAwayEpochMs, " +
            "grace_until_epoch_ms = :graceUntilEpochMs, rev = :newRev, published_rev = :publishedRev, " +
            "end_epoch_ms = :endEpochMs, title = :title, summary = :summary " +
            "WHERE anchor_id = :anchorId AND rev = :expectedRev"
    )
    suspend fun updateWithOptimisticLock(
        anchorId: String,
        expectedRev: Long,
        newRev: Long,
        phase: String?,
        lastAwayEpochMs: Long?,
        graceUntilEpochMs: Long?,
        publishedRev: Long?,
        endEpochMs: Long?,
        title: String,
        summary: String?
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembers(members: List<AnchorMemberEntity>)

    @Query("DELETE FROM anchor_member WHERE anchor_id = :anchorId AND photo_id IN (:photoIds)")
    suspend fun removeMembers(anchorId: String, photoIds: List<String>)

    @Query("DELETE FROM anchor_member WHERE anchor_id = :anchorId AND photo_id NOT IN (:keepPhotoIds)")
    suspend fun removeMembersNotIn(anchorId: String, keepPhotoIds: List<String>)

    @Query("SELECT * FROM anchor_member WHERE anchor_id = :anchorId")
    fun observeMembers(anchorId: String): Flow<List<AnchorMemberEntity>>

    @Query("SELECT * FROM anchor_member WHERE anchor_id = :anchorId")
    suspend fun getMembers(anchorId: String): List<AnchorMemberEntity>

    @Query("SELECT * FROM anchor_member WHERE photo_id IN (:photoIds)")
    suspend fun getMembershipsFor(photoIds: List<String>): List<AnchorMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSections(sections: List<RecapSectionEntity>)

    @Query("DELETE FROM recap_section WHERE anchor_id = :anchorId")
    suspend fun deleteSectionsForAnchor(anchorId: String)

    @Query("SELECT * FROM recap_section WHERE anchor_id = :anchorId ORDER BY ordinal")
    fun observeSections(anchorId: String): Flow<List<RecapSectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSectionPhotos(photos: List<SectionPhotoEntity>)

    @Query("SELECT sp.* FROM section_photo sp INNER JOIN recap_section rs ON rs.section_id = sp.section_id WHERE rs.anchor_id = :anchorId")
    fun observeSectionPhotos(anchorId: String): Flow<List<SectionPhotoEntity>>

    @Query("DELETE FROM section_photo WHERE section_id IN (SELECT section_id FROM recap_section WHERE anchor_id = :anchorId)")
    suspend fun deleteSectionPhotosForAnchor(anchorId: String)

    @Upsert
    suspend fun upsertUserEdit(edit: UserEditEntity)

    @Query("SELECT * FROM user_edit WHERE anchor_id = :anchorId")
    fun observeUserEdits(anchorId: String): Flow<List<UserEditEntity>>

    @Query("UPDATE user_edit SET is_orphaned = :orphaned WHERE edit_id = :editId")
    suspend fun markEditOrphaned(editId: String, orphaned: Boolean)

    @Query("UPDATE anchor SET title = :title, generation_reason = :reason, actual_time_span_label = :spanLabel, is_cold_start_fallback = :coldStart WHERE anchor_id = :anchorId")
    suspend fun updateThemeMeta(anchorId: String, title: String, reason: String, spanLabel: String?, coldStart: Boolean)

    @Query("UPDATE anchor SET cover_photo_id = :coverPhotoId WHERE anchor_id = :anchorId")
    suspend fun updateCover(anchorId: String, coverPhotoId: String?)
}

@Dao
internal interface FeedbackDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(feedback: FeedbackEntity): Long

    @Query("SELECT * FROM feedback WHERE created_at_epoch_ms >= :sinceEpochMs")
    fun observeSince(sinceEpochMs: Long): Flow<List<FeedbackEntity>>
}

@Dao
internal interface KnowledgeCacheDao {

    @Query(
        "SELECT * FROM place_knowledge_cache WHERE entity_name = :entityName AND entity_type = :entityType " +
            "AND (city = :city OR (city IS NULL AND :city IS NULL)) AND lang = :lang"
    )
    suspend fun find(entityName: String, entityType: String, city: String?, lang: String): List<PlaceKnowledgeCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<PlaceKnowledgeCacheEntity>)
}

@Dao
internal interface BackgroundJobDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(job: BackgroundJobEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: BackgroundJobEntity)

    @Query("SELECT * FROM background_job WHERE job_key = :jobKey")
    suspend fun getByKey(jobKey: String): BackgroundJobEntity?

    /**
     * 领取可执行租约：PENDING 到期 或 RUNNING 租约过期（崩溃回收）的任务，
     * 乐观抢占 —— 仅当 lease 字段未被他人抢先时更新成功。
     */
    @Query(
        "SELECT * FROM background_job WHERE (state = 'PENDING' AND next_run_epoch_ms <= :nowMs) " +
            "OR (state = 'RUNNING' AND lease_until_epoch_ms IS NOT NULL AND lease_until_epoch_ms < :nowMs) " +
            "ORDER BY next_run_epoch_ms LIMIT :limit"
    )
    suspend fun getClaimable(nowMs: Long, limit: Int): List<BackgroundJobEntity>

    @Query(
        "UPDATE background_job SET state = 'RUNNING', lease_token = :leaseToken, lease_until_epoch_ms = :leaseUntilMs " +
            "WHERE job_key = :jobKey AND ((lease_token IS NULL) OR lease_token = :expectedToken OR lease_until_epoch_ms < :nowMs)"
    )
    suspend fun claimLease(jobKey: String, leaseToken: String, expectedToken: String?, leaseUntilMs: Long, nowMs: Long): Int

    @Query(
        "UPDATE background_job SET state = 'DONE', lease_token = NULL, lease_until_epoch_ms = NULL " +
            "WHERE job_key = :jobKey AND lease_token = :leaseToken"
    )
    suspend fun completeWithLease(jobKey: String, leaseToken: String): Int

    @Query(
        "UPDATE background_job SET state = 'PENDING', lease_token = NULL, lease_until_epoch_ms = NULL, " +
            "attempt = attempt + 1, next_run_epoch_ms = :nextRunMs, last_error = :error " +
            "WHERE job_key = :jobKey AND lease_token = :leaseToken"
    )
    suspend fun failWithLease(jobKey: String, leaseToken: String, nextRunMs: Long, error: String?): Int

    @Query(
        "UPDATE background_job SET state = 'FAILED', lease_token = NULL, lease_until_epoch_ms = NULL, last_error = :error " +
            "WHERE job_key = :jobKey AND lease_token = :leaseToken"
    )
    suspend fun abandonWithLease(jobKey: String, leaseToken: String, error: String?): Int

    @Query("SELECT COUNT(*) FROM background_job WHERE state IN ('PENDING', 'RUNNING')")
    suspend fun countActive(): Int

    @Query("SELECT COUNT(*) FROM background_job WHERE state IN ('PENDING', 'RUNNING') AND (job_kind = 'RECAP_COMPOSE' AND anchor_id = :anchorId)")
    fun observeActiveRecapJobs(anchorId: String): Flow<Int>

    @Query("SELECT * FROM background_job WHERE state = 'PENDING' AND job_kind = 'RECAP_COMPOSE' AND anchor_id = :anchorId")
    suspend fun getPendingRecapJobs(anchorId: String): List<BackgroundJobEntity>
}
