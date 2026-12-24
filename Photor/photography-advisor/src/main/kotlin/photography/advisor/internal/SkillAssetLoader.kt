package photography.advisor.internal

import android.content.Context
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import photography.advisor.llm.AnalysisJsonCodec
import photography.advisor.model.FilterCatalogItem
import photography.advisor.model.OfflineDemoPreset
import photography.advisor.model.SceneType

data class PhotographySkillBundle(
    val rubricMarkdown: String,
    val filterCatalog: List<FilterCatalogItem>,
    val offlineDemoPresets: Map<SceneType, OfflineDemoPreset> = emptyMap()
)

interface SkillAssetLoader {
    suspend fun load(): PhotographySkillBundle
}

/**
 * Loads runtime photography assets from Android's AssetManager with thread-safe caching.
 */
class AndroidSkillAssetLoader(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rubricAssetPath: String = DEFAULT_RUBRIC_PATH,
    private val filterCatalogAssetPath: String = DEFAULT_FILTER_CATALOG_PATH,
    private val offlinePresetsAssetPath: String = DEFAULT_OFFLINE_PRESETS_PATH
) : SkillAssetLoader {

    private val mutex = Mutex()

    @Volatile
    private var cached: PhotographySkillBundle? = null

    override suspend fun load(): PhotographySkillBundle {
        cached?.let { return it }
        return mutex.withLock {
            cached?.let { return@withLock it }
            withContext(ioDispatcher) {
                val appContext = context.applicationContext ?: context
                val rubricText = appContext.assets.open(rubricAssetPath).use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                }.trim()
                val catalogText = appContext.assets.open(filterCatalogAssetPath).use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                }
                val presetsText = appContext.assets.open(offlinePresetsAssetPath).use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                }
                val catalog = AnalysisJsonCodec.parseFilterCatalog(catalogText)
                val presets = AnalysisJsonCodec.parseOfflineDemoPresets(presetsText, catalog)
                PhotographySkillBundle(
                    rubricMarkdown = rubricText,
                    filterCatalog = catalog,
                    offlineDemoPresets = presets
                ).also { cached = it }
            }
        }
    }

    companion object {
        const val DEFAULT_RUBRIC_PATH = "photography/advisor_rubric.md"
        const val DEFAULT_FILTER_CATALOG_PATH = "photography/filter_catalog.json"
        const val DEFAULT_OFFLINE_PRESETS_PATH = "photography/offline_demo_presets.json"
    }
}

/**
 * Pure-JVM loader reading the same packaged asset files from the test classpath.
 */
class ClasspathSkillAssetLoader(
    private val classLoader: ClassLoader = ClasspathSkillAssetLoader::class.java.classLoader
        ?: ClassLoader.getSystemClassLoader(),
    private val rubricResourcePath: String = AndroidSkillAssetLoader.DEFAULT_RUBRIC_PATH,
    private val filterCatalogResourcePath: String = AndroidSkillAssetLoader.DEFAULT_FILTER_CATALOG_PATH,
    private val offlinePresetsResourcePath: String = AndroidSkillAssetLoader.DEFAULT_OFFLINE_PRESETS_PATH
) : SkillAssetLoader {

    override suspend fun load(): PhotographySkillBundle {
        val rubricText = readResourceText(rubricResourcePath).trim()
        val catalogText = readResourceText(filterCatalogResourcePath)
        val presetsText = readResourceText(offlinePresetsResourcePath)
        val catalog = AnalysisJsonCodec.parseFilterCatalog(catalogText)
        val presets = AnalysisJsonCodec.parseOfflineDemoPresets(presetsText, catalog)
        return PhotographySkillBundle(
            rubricMarkdown = rubricText,
            filterCatalog = catalog,
            offlineDemoPresets = presets
        )
    }

    private fun readResourceText(path: String): String {
        val stream: InputStream = classLoader.getResourceAsStream(path)
            ?: throw IllegalStateException("Missing classpath resource: $path")
        return stream.use { it.bufferedReader(Charsets.UTF_8).readText() }
    }
}

class InMemorySkillAssetLoader(
    private val bundle: PhotographySkillBundle
) : SkillAssetLoader {
    override suspend fun load(): PhotographySkillBundle = bundle
}
