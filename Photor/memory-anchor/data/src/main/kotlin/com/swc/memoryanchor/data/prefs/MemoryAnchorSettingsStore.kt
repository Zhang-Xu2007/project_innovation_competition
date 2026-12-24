package com.swc.memoryanchor.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.swc.memoryanchor.contract.RecapStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * DataStore 标量真源（§3.1）：轻量配置与游标的唯一持有者，Room 不存第二份副本。
 * 每个 namespace 独立一个 Preferences 文件。
 */
class MemoryAnchorSettingsStore internal constructor(
    private val dataStore: DataStore<Preferences>
) {

    data class HomeCity(
        val name: String?,
        val lat: Double?,
        val lon: Double?,
        val isManual: Boolean
    )

    private object Keys {
        val homeCityName = stringPreferencesKey("homeCityName")
        val homeCityLat = doublePreferencesKey("homeCityLat")
        val homeCityLon = doublePreferencesKey("homeCityLon")
        val isHomeCityManual = booleanPreferencesKey("isHomeCityManual")
        val preferredStyle = stringPreferencesKey("preferredStyle")
        val interestResetAtEpochMs = longPreferencesKey("interestResetAtEpochMs")
        val cloudUploadConsentGranted = booleanPreferencesKey("cloudUploadConsentGranted")
        val demoFixtureMode = booleanPreferencesKey("demoFixtureMode")

        fun mediaStoreCursor(volume: String) = longPreferencesKey("mediaStoreCursor.$volume")
    }

    fun observeHomeCity(): Flow<HomeCity> = dataStore.data.map { prefs ->
        HomeCity(
            name = prefs[Keys.homeCityName],
            lat = prefs[Keys.homeCityLat],
            lon = prefs[Keys.homeCityLon],
            isManual = prefs[Keys.isHomeCityManual] ?: false
        )
    }

    suspend fun setHomeCity(name: String?, lat: Double?, lon: Double?, isManual: Boolean) {
        dataStore.edit { prefs ->
            if (name == null) prefs.remove(Keys.homeCityName) else prefs[Keys.homeCityName] = name
            if (lat == null) prefs.remove(Keys.homeCityLat) else prefs[Keys.homeCityLat] = lat
            if (lon == null) prefs.remove(Keys.homeCityLon) else prefs[Keys.homeCityLon] = lon
            prefs[Keys.isHomeCityManual] = isManual
        }
    }

    fun observePreferredStyle(): Flow<RecapStyle> = dataStore.data.map { prefs ->
        prefs[Keys.preferredStyle]?.let { runCatching { RecapStyle.valueOf(it) }.getOrNull() }
            ?: RecapStyle.POETIC
    }

    suspend fun setPreferredStyle(style: RecapStyle) {
        dataStore.edit { it[Keys.preferredStyle] = style.name }
    }

    fun observeInterestResetAt(): Flow<Long> = dataStore.data.map { it[Keys.interestResetAtEpochMs] ?: 0L }

    suspend fun setInterestResetAt(epochMs: Long) {
        dataStore.edit { it[Keys.interestResetAtEpochMs] = epochMs }
    }

    fun observeCloudUploadConsent(): Flow<Boolean> =
        dataStore.data.map { it[Keys.cloudUploadConsentGranted] ?: false }

    suspend fun setCloudUploadConsent(granted: Boolean) {
        dataStore.edit { it[Keys.cloudUploadConsentGranted] = granted }
    }

    fun observeDemoFixtureMode(): Flow<Boolean> =
        dataStore.data.map { it[Keys.demoFixtureMode] ?: false }

    suspend fun setDemoFixtureMode(enabled: Boolean) {
        dataStore.edit { it[Keys.demoFixtureMode] = enabled }
    }

    /** 分卷 MediaStore generation 游标；仅在 Room 导入事务提交成功后推进（§3.1）。 */
    suspend fun getMediaStoreCursor(volume: String): Long? =
        dataStore.data.map { it[Keys.mediaStoreCursor(volume)] }.first()

    fun observeMediaStoreCursor(volume: String): Flow<Long?> =
        dataStore.data.map { it[Keys.mediaStoreCursor(volume)] }

    suspend fun advanceMediaStoreCursor(volume: String, generation: Long) {
        dataStore.edit { prefs ->
            val key = Keys.mediaStoreCursor(volume)
            val current = prefs[key] ?: 0L
            if (generation > current) prefs[key] = generation
        }
    }

    companion object {
        fun create(context: Context, namespace: String): MemoryAnchorSettingsStore {
            val file: File = context.applicationContext
                .preferencesDataStoreFile("memory_anchor_settings_$namespace")
            return MemoryAnchorSettingsStore(
                PreferenceDataStoreFactory.create(produceFile = { file })
            )
        }
    }
}
