package com.swc.memoryanchor.contract

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 共享 JSON 编解码配置：`ignoreUnknownKeys = true` 兼容新增可选字段（向后兼容），
 * 遇到不支持的 schemaVersion 主版本显式拒收报错。
 */
object PackageCodec {

    const val SUPPORTED_SCHEMA_MAJOR = 1

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 主版本不兼容时抛出 [IncompatibleSchemaVersionException]，兼容（同主版本）则放行。 */
    fun validateSchemaVersion(schemaVersion: Int) {
        if (schemaVersion != SUPPORTED_SCHEMA_MAJOR) {
            throw IncompatibleSchemaVersionException(schemaVersion, SUPPORTED_SCHEMA_MAJOR)
        }
    }

    fun encodePackage(pkg: MemoryAnchorPackage): String = json.encodeToString(pkg)

    /** 解码并显式校验主版本；未知字段被忽略，主版本不符显式拒收。 */
    fun decodePackage(encoded: String): MemoryAnchorPackage {
        val pkg = json.decodeFromString<MemoryAnchorPackage>(encoded)
        validateSchemaVersion(pkg.schemaVersion)
        return pkg
    }
}

class IncompatibleSchemaVersionException(
    val encountered: Int,
    val supported: Int
) : IllegalArgumentException(
    "Unsupported MemoryAnchorPackage schemaVersion=$encountered; this build supports major version $supported"
)
