package com.swc.memoryanchor.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 记忆锚点单一真源数据库（§4，13 张表全量落库）。
 *
 * photo 坐标 CHECK 约束说明：Room @Entity 无 CHECK 声明能力，此处用 SQLite trigger
 * 在 [onCreate] 注入等效硬性拒收 —— 纬度/经度必须同空或同非空、越界与 (0,0) 一律 abort。
 * 该约束对 KSP schema diff 不可见（trigger 不进 schema JSON），故另由仓库层
 * GeoMath.sanitizeWgs84 做前置拦截，双保险。
 */
@Database(
    entities = [
        PhotoEntity::class,
        SourceRefEntity::class,
        PlaceFixEntity::class,
        AnnotationEntity::class,
        PhotoPeopleNoteEntity::class,
        AnchorEntity::class,
        AnchorMemberEntity::class,
        RecapSectionEntity::class,
        SectionPhotoEntity::class,
        PlaceKnowledgeCacheEntity::class,
        UserEditEntity::class,
        FeedbackEntity::class,
        BackgroundJobEntity::class
    ],
    version = 1,
    exportSchema = true
)
internal abstract class MemoryAnchorDatabase : RoomDatabase() {

    abstract fun photoDao(): PhotoDao
    abstract fun anchorDao(): AnchorDao
    abstract fun feedbackDao(): FeedbackDao
    abstract fun knowledgeCacheDao(): KnowledgeCacheDao
    abstract fun backgroundJobDao(): BackgroundJobDao

    companion object {

        private const val GEO_GUARD = """
            (NEW.raw_lat_wgs84 IS NULL AND NEW.raw_lon_wgs84 IS NOT NULL)
            OR (NEW.raw_lat_wgs84 IS NOT NULL AND NEW.raw_lon_wgs84 IS NULL)
            OR (NEW.raw_lat_wgs84 IS NOT NULL AND NEW.raw_lon_wgs84 IS NOT NULL AND (
                NEW.raw_lat_wgs84 < -90.0 OR NEW.raw_lat_wgs84 > 90.0
                OR NEW.raw_lon_wgs84 < -180.0 OR NEW.raw_lon_wgs84 > 180.0
                OR (ABS(NEW.raw_lat_wgs84) < 0.000001 AND ABS(NEW.raw_lon_wgs84) < 0.000001)
            ))
        """

        private val geoGuardCallback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS photo_geo_guard_insert BEFORE INSERT ON photo " +
                        "BEGIN SELECT RAISE(ABORT, 'photo geo invalid: null-mismatch, out-of-range or (0,0)') " +
                        "WHERE $GEO_GUARD; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS photo_geo_guard_update BEFORE UPDATE OF raw_lat_wgs84, raw_lon_wgs84 ON photo " +
                        "BEGIN SELECT RAISE(ABORT, 'photo geo invalid: null-mismatch, out-of-range or (0,0)') " +
                        "WHERE $GEO_GUARD; END"
                )
            }
        }

        /** 每个 namespace 独立库文件；v1 拒绝破坏性降级迁移。 */
        fun build(context: Context, namespace: String): MemoryAnchorDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                MemoryAnchorDatabase::class.java,
                "memory_anchor_$namespace.db"
            )
                .addCallback(geoGuardCallback)
                // 禁用一切破坏性迁移：升降级均需显式 Migration（§4 迁移铁律）
                .build()
    }
}
