import com.competition.aiphotostudio.module_editor.data.remote.*
import com.google.gson.Gson
import org.junit.Test
import com.competition.aiphotostudio.module_editor.model.*
import org.junit.Assert.*

class LocalQwenTest {
    private fun schema(copy:Boolean,n:Int,total:Int)=Gson().toJsonTree(LocalOutput.format(copy,n,total))
        .asJsonObject["json_schema"].asJsonObject["schema"].asJsonObject["properties"].asJsonObject
    @Test fun singlePhotoHasNoDiscardedItems() {
        val plan=schema(false,1,1)
        assertEquals(0,plan["discarded"].asJsonObject["maxItems"].asInt)
        assertEquals(1,plan["recommendedOrder"].asJsonObject["minItems"].asInt)
    }
    @Test fun nineOutOfFifteen() {
        val plan=schema(false,9,15)
        assertEquals(6,plan["discarded"].asJsonObject["minItems"].asInt)
        assertEquals(9,plan["recommendedOrder"].asJsonObject["maxItems"].asInt)
    }
    @Test fun rewriteNeedsNoImages() {
        val caption=schema(true,9,0)
        assertFalse(caption.has("recommendedOrder"))
        assertEquals(3,caption["hashtags"].asJsonObject["minItems"].asInt)
    }
    @Test fun localPresetOnlyForLoopback() {
        assertTrue(MultimodalLlmClient(MultimodalLlmClient.LOCAL_URL,"ollama",MultimodalLlmClient.QWEN).local)
        assertFalse(MultimodalLlmClient("https://example.invalid/v1","test","test").local)
    }

    @Test fun longerLocalReasonDoesNotDiscardThePlan() {
        val reason="治愈系插画，符合文艺风格，适合作为九宫格主图，颜色鲜明"
        val plan=AiLayoutPlan(listOf(Slot("p0",0,reason)),emptyList(),
            Caption("红帆","红白帆船划过蓝绿色的海面。",listOf("#帆船","#海洋","#阳光")),Music("治愈","清新"))
        val raw=Gson().toJson(plan)
        val items=listOf(PhotoItem(photoId="boat"))
        assertEquals("boat",PlanParser.parse(raw,items,1,true).recommendedOrder.single().photoId)
        assertTrue(runCatching { PlanParser.parse(raw.replace("p0","p1"),items,1,true) }.isFailure)
        assertTrue(runCatching { PlanParser.parse(raw,items,1) }.isFailure)
    }
}
