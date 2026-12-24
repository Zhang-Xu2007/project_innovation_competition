import com.competition.aiphotostudio.module_editor.ui.memoryProject
import com.competition.aiphotostudio.module_editor.model.Platform
import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.ResolvedLocation
import org.junit.Test
import org.junit.Assert.*

class MemoryBridgeTest {
    private val sample=AnchorPhoto("x","content://album/1",0,"Asia/Shanghai",
        location=ResolvedLocation("天津",poiName="不导出具体地址"))
    @Test fun preserveAnchorAndTime(){
        val p=memoryProject("anchor","旅程",listOf(sample))
        assertEquals("anchor",p.anchorId)
        assertEquals("天津",p.photos.single().location)
        assertEquals("1970-01-01T08:00",p.photos.single().date)
        assertEquals(Platform.JOURNAL,p.platform)
    }
    @Test fun ignoreUnsafeAndDuplicates(){
        val p=memoryProject("id","",listOf(sample,sample,sample.copy(uri="file:///private/data")))
        assertEquals(1,p.photos.size)
        assertEquals("记忆手账",p.title)
        assertTrue(runCatching { memoryProject("id","",emptyList()) }.isFailure)
    }
    @Test fun limitAndOrder(){
        val items=(1..24).map { sample.copy(uri="content://album/$it") }
        assertEquals(items.take(15).map { it.uri },memoryProject("id","x",items).photos.map { it.uri })
    }
}
