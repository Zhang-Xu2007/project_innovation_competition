import com.competition.aiphotostudio.module_editor.integration.Snapshot
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.domain.*
import org.junit.Assert.*
import org.junit.Test

class IntegrationTest {
    private val p=Project(title="秋日西湖",anchorId="anchor",styles=listOf("复古"),
        photos=listOf(Photo("a",uri="content://test/1"),Photo("b",sample=2)),
        order=listOf("b","a"),reasons=mapOf("a" to "细节"),paper=papers.last(),
        copy=Copy("秋日","湖边漫步","#杭州"),music="demo2",updated=123)
    @Test fun snapshotPreservesFourPlatforms() {
        for(platform in Platform.entries) {
            val original=p.copy(platform=platform)
            val row=Snapshot.row(original)
            assertEquals(platform.name,row.platform.name)
            assertEquals(original,Snapshot.read(row))
        }
    }
    @Test fun rejectBrokenDraft() {
        assertNull(Snapshot.read(Snapshot.row(p).copy(planJson="bad")))
        assertNull(Snapshot.read(Snapshot.row(p.copy(order=listOf("a","a")))))
        assertNull(Snapshot.read(Snapshot.row(p.copy(order=listOf("missing")))))
    }
    @Test fun localSelectionsMeetHostContract() {
        for(mode in Platform.entries) for(n in 1..12) {
            val photos=(1..n).map { PhotoItem("id$it",qualityScore=65+it) }
            val result=OfflinePlanner.plan(photos,Brief(TargetPlatform.valueOf(mode.name)))
            val ids=result.recommendedOrder.map { it.photoId }
            assertEquals(minOf(n,mode.count),ids.size)
            assertEquals(ids.distinct(),ids)
            assertTrue(ids.all { id -> photos.any { it.photoId==id } })
        }
    }
    @Test fun burstChoosesSharperFrame() {
        val photos=(1..3).map { PhotoItem("id$it",qualityScore=70+it,takenAt="2026-01-01T12:00:0$it") }
        val result=PhotoPreFilterUseCase()(photos) { PhotoPreFilterUseCase.Sample(IntArray(64){0x707070},8,8) }
        assertEquals("id3",result.kept.single().photoId)
        assertEquals(2,result.discarded.size)
    }
}
