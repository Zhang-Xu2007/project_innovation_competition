package photography.advisor.llm

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import photography.advisor.internal.ClasspathSkillAssetLoader
import photography.advisor.model.AdjustmentDirection
import photography.advisor.model.AdjustmentTarget
import photography.advisor.model.AnalysisSource
import photography.advisor.model.IssueActionType
import photography.advisor.model.IssueCategory
import photography.advisor.model.IssueSeverity
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.SceneType

class AnalysisJsonCodecTest {

    private val sampleMetrics = ObjectiveMetrics(
        meanLuminance = 0.45f,
        brightPixelRatio = 0.02f,
        darkPixelRatio = 0.14f,
        luminanceSpread = 0.71f,
        meanSaturation = 0.36f,
        redBlueRatio = 1.05f
    )

    @Test
    fun `cleans prose wrapper trailing commas duplicate adjustments and hallucinated filters`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        val raw = """
            好的，这是针对您照片的诊断分析结果：
            ```json
            {
              "sceneType": "PORTRAIT",
              "summary": "逆光环境下面部略暗，但整体背景虚化自然。",
              "strengths": [
                "- 眼神方向自然且背景干净",
                "1. 眼神方向自然且背景干净",
                "   ",
                "逆光轮廓光清晰"
              ],
              "issues": [
                {
                  "category": "LIGHTING",
                  "severity": "MEDIUM",
                  "actionType": "BOTH",
                  "title": "面部逆光偏暗",
                  "evidence": "人物面部处于背光阴影中，五官细节偏平",
                  "suggestion": "后期适度提亮阴影，下次拍摄可请人物转向侧逆光或使用反光板"
                },
              ],
              "shootingSuggestions": [
                "• 下次尝试侧逆光机位",
                "下次尝试侧逆光机位",
                "适当微调角度避开背景杂物"
              ],
              "editingAdjustments": [
                {
                  "target": "SHADOWS",
                  "direction": "INCREASE",
                  "reason": ""
                },
                {
                  "target": "SHADOWS",
                  "direction": "INCREASE",
                  "reason": "恢复面部暗部细节",
                  "suggestedValue": 35.0
                },
                {
                  "target": "SHADOWS",
                  "direction": "DECREASE",
                  "reason": "冲突重复条目应被过滤",
                  "suggestedValue": -20.0
                },
                {
                  "target": "HIGHLIGHTS",
                  "direction": "DECREASE",
                  "reason": "压低背景天空亮部"
                }
              ],
              "recommendedFilters": [
                { "filterId": "FAKE_GLOW_PRO", "reason": "虚构滤镜应被剔除" },
                { "filterId": "SOFT_PORTRAIT", "reason": "柔和肤质与高光过渡" },
                { "filterId": "SOFT_PORTRAIT", "reason": "重复项应去重" },
                { "filterId": "WARM_FILM", "reason": "增加温暖氛围" },
                { "filterId": "NATURAL_CLEAN", "reason": "保底自然选项" },
                { "filterId": "MINIMAL_BW", "reason": "超出3个上限应被截断" }
              ]
            }
            ```
            希望这些建议对您有帮助！
        """.trimIndent()

        val result = AnalysisJsonCodec.parseAndValidateAnalysisResult(
            rawModelContent = raw,
            objectiveMetrics = sampleMetrics,
            allowedFilters = catalog,
            source = AnalysisSource.CLOUD_LLM
        )

        assertEquals(SceneType.PORTRAIT, result.sceneType)
        assertEquals(AnalysisSource.CLOUD_LLM, result.source)
        assertEquals(listOf("眼神方向自然且背景干净", "逆光轮廓光清晰"), result.strengths)
        assertEquals(listOf("下次尝试侧逆光机位", "适当微调角度避开背景杂物"), result.shootingSuggestions)
        assertEquals(1, result.issues.size)
        assertEquals(IssueActionType.BOTH, result.issues[0].actionType)

        assertEquals(2, result.editingAdjustments.size)
        assertEquals(AdjustmentTarget.SHADOWS, result.editingAdjustments[0].target)
        assertEquals(AdjustmentDirection.INCREASE, result.editingAdjustments[0].direction)
        assertNull(result.editingAdjustments[0].suggestedValue)
        assertNull(result.editingAdjustments[1].suggestedValue)

        assertEquals(3, result.recommendedFilters.size)
        assertEquals(listOf("SOFT_PORTRAIT", "WARM_FILM", "NATURAL_CLEAN"), result.recommendedFilters.map { it.filterId })
        assertEquals("柔和人像", result.recommendedFilters[0].displayName)
    }

    @Test
    fun `handles five realistic scenario payloads reliably`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        val scenarios = listOf(
            // 1. Night low luminance (no mechanical underexposure error)
            """{"sceneType":"NIGHT","summary":"城市夜景氛围沉稳，霓虹灯牌冷暖对比鲜明。","strengths":["夜空干净","主建筑轮廓清晰"],"issues":[{"category":"EXPOSURE","severity":"LOW","actionType":"POST_EDIT","title":"右侧灯牌局部微溢出","evidence":"画面右侧红色招牌中心略过曝","suggestion":"微压高光恢复文字边缘"}],"shootingSuggestions":["靠近橱窗利用环境光补亮前景"],"editingAdjustments":[{"target":"HIGHLIGHTS","direction":"DECREASE","reason":"收敛霓虹高光"}],"recommendedFilters":[{"filterId":"NIGHT_NEON_BALANCE","reason":"平衡夜景高光与冷暖层次"}]}""",
            // 2. Food too cool
            """{"sceneType":"FOOD","summary":"俯拍构图规整，但室内白平衡偏冷导致菜品光泽略平。","strengths":["餐盘居中稳定"],"issues":[{"category":"COLOR","severity":"MEDIUM","actionType":"POST_EDIT","title":"色温偏冷影响食欲","evidence":"白盘与桌面呈冷青色","suggestion":"微调白平衡向暖色偏移"}],"shootingSuggestions":["尝试45度侧拍突出菜品立体层次"],"editingAdjustments":[{"target":"WHITE_BALANCE","direction":"INCREASE","reason":"增加暖调恢复食物色泽"}],"recommendedFilters":[{"filterId":"FOOD_WARM_FRESH","reason":"提升暖色调与食材油润感"}]}""",
            // 3. Tilted architecture
            """{"sceneType":"ARCHITECTURE","summary":"建筑立面光影线条利落，但右侧垂直线条有明显汇聚倾斜。","strengths":["斜射光影对比强烈"],"issues":[{"category":"PERSPECTIVE","severity":"MEDIUM","actionType":"BOTH","title":"建筑垂直线内倾","evidence":"右侧楼体边缘向画面中心明显倾斜","suggestion":"后期垂直透视校正，拍摄时尽量保持机身水平"}],"shootingSuggestions":["后退几步改用标准焦段减少仰拍畸变"],"editingAdjustments":[{"target":"CROP_STRAIGHTEN","direction":"ADJUST","reason":"拉直垂直线并裁去左下角杂物"}],"recommendedFilters":[{"filterId":"MINIMAL_BW","reason":"强化几何线条与明暗结构"}]}""",
            // 4. Excellent landscape with empty issues
            """{"sceneType":"LANDSCAPE","summary":"晨雾湖面层次丰富，天空与前景色彩过渡克制自然，是一张完成度很高的风光作品。","strengths":["前景栈桥引导线明确","天空与倒影高光控制克制"],"issues":[],"shootingSuggestions":["可尝试等待日出后更低角度的侧光对比"],"editingAdjustments":[],"recommendedFilters":[{"filterId":"NATURAL_CLEAN","reason":"保持当前真实通透的色彩关系"}]}""",
            // 5. Backlit portrait
            """{"sceneType":"PORTRAIT","summary":"逆光发丝轮廓清晰，人物神态自然。","strengths":["发丝逆光轮廓柔和"],"issues":[{"category":"LIGHTING","severity":"LOW","actionType":"POST_EDIT","title":"面部阴影对比略强","evidence":"鼻侧与眼下阴影偏深","suggestion":"温和提亮阴影保留面部质感"}],"shootingSuggestions":["可使用白色反光物轻度补光"],"editingAdjustments":[{"target":"SHADOWS","direction":"INCREASE","reason":"提亮面部暗部"}],"recommendedFilters":[{"filterId":"SOFT_PORTRAIT","reason":"温和过渡逆光高光与肤色"}]}"""
        )

        val expectedScenes = listOf(
            SceneType.NIGHT,
            SceneType.FOOD,
            SceneType.ARCHITECTURE,
            SceneType.LANDSCAPE,
            SceneType.PORTRAIT
        )

        scenarios.forEachIndexed { idx, json ->
            val result = AnalysisJsonCodec.parseAndValidateAnalysisResult(json, sampleMetrics, catalog)
            assertEquals(expectedScenes[idx], result.sceneType)
            assertTrue(result.summary.isNotBlank())
            assertTrue(result.recommendedFilters.size in 1..3)
            assertTrue(result.editingAdjustments.all { it.suggestedValue == null })
        }

        val landscape = AnalysisJsonCodec.parseAndValidateAnalysisResult(scenarios[3], sampleMetrics, catalog)
        assertTrue(landscape.issues.isEmpty())
    }

    @Test(expected = AnalysisCodecException::class)
    fun `rejects empty summary`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        AnalysisJsonCodec.parseAndValidateAnalysisResult(
            rawModelContent = """{"sceneType":"OTHER","summary":"   ","recommendedFilters":[{"filterId":"NATURAL_CLEAN","reason":"ok"}]}""",
            objectiveMetrics = sampleMetrics,
            allowedFilters = catalog
        )
    }

    @Test(expected = AnalysisCodecException::class)
    fun `rejects numeric summary`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        AnalysisJsonCodec.parseAndValidateAnalysisResult(
            rawModelContent = """{"sceneType":"OTHER","summary":123,"recommendedFilters":[{"filterId":"NATURAL_CLEAN","reason":"ok"}]}""",
            objectiveMetrics = sampleMetrics,
            allowedFilters = catalog
        )
    }

    @Test(expected = AnalysisCodecException::class)
    fun `rejects result when all recommended filters fail whitelist`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        AnalysisJsonCodec.parseAndValidateAnalysisResult(
            rawModelContent = """{"sceneType":"OTHER","summary":"合理构图","recommendedFilters":[{"filterId":"NON_EXISTENT_A","reason":"fake"}]}""",
            objectiveMetrics = sampleMetrics,
            allowedFilters = catalog
        )
    }

    @Test(expected = AnalysisCodecException::class)
    fun `rejects unparseable text`() = runTest {
        val catalog = ClasspathSkillAssetLoader().load().filterCatalog
        AnalysisJsonCodec.parseAndValidateAnalysisResult(
            rawModelContent = "这张照片很好看，建议下次光圈开大一点。",
            objectiveMetrics = sampleMetrics,
            allowedFilters = catalog
        )
    }
}
