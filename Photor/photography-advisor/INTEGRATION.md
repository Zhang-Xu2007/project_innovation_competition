# AI Photography Advisor 团队集成指南（12 月 19 日联调）

面向 Android 主工程客户端同学的快速接入文档。本模块不依赖 Hilt/Dagger/Room/Compose/OpenCV，仅引入 `kotlinx-coroutines-core`、`okhttp` 与 `androidx.exifinterface`。

---

## 1. 模块迁移方式（二选一）

### 方式 A：源码子模块引入（推荐联调）
1. 将本仓库 `photography-advisor/` 目录拷贝到主工程对应路径（例如 `feature/editor/photography/photography-advisor/`）。
2. 在主工程 `settings.gradle.kts` 注册模块：
   ```kotlin
   include(":photography-advisor")
   project(":photography-advisor").projectDir = file("feature/editor/photography/photography-advisor")
   ```
3. 在 `:app/build.gradle.kts`（或对应业务模块）添加：
   ```kotlin
   implementation(project(":photography-advisor"))
   ```

### 方式 B：直接依赖 AAR 产物
1. 将 `photography-advisor/build/outputs/aar/photography-advisor-debug.aar`（或 release AAR）放入主工程 `libs/`。
2. 在使用模块的 `build.gradle.kts` 引入该 AAR，并确保主工程已包含 `kotlinx-coroutines-core`、`okhttp:4.12.0` 与 `androidx.exifinterface:1.3.7`。

---

## 2. 团队宿主适配层参考代码

以下示例展示如何把团队现有的 `PhotoAsset`、`UserProfile`、公共 Repository（`getCurrentUser` / `isPrivacyFilterEnabled` / `isOfflineDemoMode`）及成员 B 的 `desensitizePhotos` 桥接到 `PhotographyAdvisorFactory`：

```kotlin
class TeamPhotographyAdvisorAdapter(
    context: Context,
    private val repository: AppSharedRepository,
    private val privacyTool: MemberBPrivacyTool,
    sharedOkHttpClient: OkHttpClient,
    runtimeConfig: AdvisorRuntimeConfig
) {
    private val advisor: PhotographyAdvisor = PhotographyAdvisorFactory.create(
        context = context.applicationContext,
        hostBridge = object : AdvisorHostBridge {
            override suspend fun isOfflineDemoMode(): Boolean = repository.isOfflineDemoMode()
            override suspend fun hasCloudAnalysisConsent(): Boolean =
                repository.getCurrentUser()?.cloudVisionConsent == true
            override suspend fun isPrivacyFilterEnabled(): Boolean = repository.isPrivacyFilterEnabled()
        },
        llmConfig = VisionLlmConfig(
            baseUrl = runtimeConfig.visionBaseUrl, // 正式环境端点请务必使用 HTTPS；http:// 仅用于本地测试与局域网联调代理
            apiKey = runtimeConfig.visionApiKey, // 运行时安全下发或读取，严禁硬编码
            model = runtimeConfig.visionModelId
        ),
        privacyProcessor = object : PrivacyProcessor {
            override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                val redactedBytes = privacyTool.desensitizePhotos(payload.jpegBytes)
                return PrivacyProcessResult(
                    payload = payload.copy(jpegBytes = redactedBytes),
                    redacted = true // 仅当 isPrivacyFilterEnabled() == true 时执行；返回 redacted = true 且字节非空才允许上传
                )
            }
        },
        okHttpClient = sharedOkHttpClient // 复用主工程连接池与调度器
    )

    suspend fun inspectPhoto(asset: PhotoAsset, user: UserProfile?): PhotoAnalysisOutcome {
        return advisor.analyze(
            AnalysisRequest(
                imageUri = asset.contentUri.toString(),
                stylePreference = user?.preferredPhotoStyle,
                userIntent = asset.userNote
            )
        )
    }
}
```

---

## 3. UI 层对 `PhotoAnalysisOutcome` 三种返回态的处理建议

| 返回类型 | 含义 | UI 推荐处理 |
| --- | --- | --- |
| `PhotoAnalysisOutcome.Success` | 分析完成（在线推理或离线演示） | 渲染评价卡片；成功态下 `recommendedFilters` 保证非空（1–3 项白名单滤镜）。当 `result.source == AnalysisSource.OFFLINE_DEMO` 时展示「离线演示结果（基于本地像素指标）」角标，不伪装成云端 AI 推理。 |
| `PhotoAnalysisOutcome.PrivacyBlocked` | 隐私授权缺失、开启隐私开关但未配置处理器或脱敏未成功完成 | 展示 `outcome.userMessage`，引导用户授权云端分析或点击「使用离线演示模式」继续体验。注意：`isPrivacyFilterEnabled() == false` 时将直接跳过脱敏处理器（预处理重编码已剥离 EXIF）。 |
| `PhotoAnalysisOutcome.Failure` | 读图、配置、网络或模型响应异常 | 展示 `outcome.userMessage`；当 `outcome.retryable == true` 时显示「重试」按钮，为 `false` 时提示检查权限/配置或切离线演示。若 `objectiveMetrics != null` 可顺带展示基础曝光参数。 |

---

## 4. `SceneType` 与滤镜白名单对齐表（供 12 月 19 日联调核对）

### 场景枚举（`photography.advisor.model.SceneType`）
`PORTRAIT`（人像）、`LANDSCAPE`（风景）、`FOOD`（美食）、`NIGHT`（夜景）、`ARCHITECTURE`（建筑）、`OTHER`（其他/街拍/静物）。

### 滤镜目录（`assets/photography/filter_catalog.json`）

| `filterId` | `displayName` | 适用场景（`suitableScenes`） | 定位摘要 |
| --- | --- | --- | --- |
| `NATURAL_CLEAN` | 自然通透 | `PORTRAIT`, `LANDSCAPE`, `ARCHITECTURE`, `OTHER` | 保持真实色彩与自然反差，轻微提亮清晰感 |
| `SOFT_PORTRAIT` | 柔和人像 | `PORTRAIT`, `OTHER` | 柔和高光、提亮暗部，保护肤色自然过渡 |
| `WARM_FILM` | 暖调胶片 | `PORTRAIT`, `LANDSCAPE`, `FOOD`, `OTHER` | 琥珀暖调与轻度灰阶抬升，适合日落与人文 |
| `COOL_CINEMA` | 冷调电影 | `NIGHT`, `ARCHITECTURE`, `LANDSCAPE`, `OTHER` | 青蓝冷调阴影搭配中性高光，强化都市沉静感 |
| `LANDSCAPE_VIVID` | 清透风光 | `LANDSCAPE`, `ARCHITECTURE` | 增强天空层次与远景通透度，强化冷暖分离 |
| `FOOD_WARM_FRESH` | 诱人美食 | `FOOD`, `OTHER` | 校正偏冷白平衡并提升暖色食欲感与微反差 |
| `NIGHT_NEON_BALANCE` | 夜景平衡 | `NIGHT`, `ARCHITECTURE`, `OTHER` | 收敛灯牌高光溢出同时保留暗夜深邃层次 |
| `MINIMAL_BW` | 极简黑白 | `ARCHITECTURE`, `PORTRAIT`, `OTHER`, `NIGHT` | 去除杂色干扰，突出光影对比与几何线条 |

> 联调时编辑器侧只需将上述 `filterId` 映射到端侧实际 LUT / 调色参数模板；所有在线推荐与离线演示推荐均已严格限制在这 8 个 ID 内。
