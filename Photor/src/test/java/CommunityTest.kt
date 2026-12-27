import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.community.Post
import com.competition.aiphotostudio.module_editor.domain.*
import com.competition.aiphotostudio.module_editor.data.remote.PlanParser
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class CommunityTest {
    private val post=Post(2,"Liu","私有标题","原作者正文","JOURNAL",listOf("p","q"),papers.last())
    @Test fun templateIsIndependent() {
        val t=post.template()
        assertEquals(Platform.JOURNAL,t.platform)
        assertEquals(2,t.targetCount)
        assertTrue(t.photos.isEmpty() && t.copy==Copy() && t.title!=post.title)
        assertEquals(t.paper,post.paper)
        assertTrue(runCatching {post.copy(reuse=false).template()}.isFailure)
    }
    @Test fun localActions() {
        assertEquals(post,post.act("like","").act("like",""))
        assertTrue(post.act("save","").saved)
        assertEquals("留言",post.act("comment","留言").comments.first())
    }
    @Test fun everyTemplateSize(){
        for(mode in TargetPlatform.entries)for(n in 1..9){
            val plan=OfflinePlanner.plan((1..12).map { PhotoItem("p$it",qualityScore=90) },Brief(mode,count=n))
            assertEquals(if(mode==TargetPlatform.JOURNAL) minOf(6,n) else n,plan.recommendedOrder.size)
            assertEquals(12,(plan.recommendedOrder.map { it.photoId }+plan.discarded.map { it.photoId }).distinct().size)
        }
    }
    @Test fun responseIds() {
        val photos=(0..8).map { PhotoItem("p$it",qualityScore=95) }
        val plan=OfflinePlanner.plan(photos,Brief(TargetPlatform.WECHAT_GRID))
        val raw=Gson().toJson(plan)
        assertEquals(plan,PlanParser.parse(raw,photos,9))
        assertTrue(runCatching { PlanParser.parse(raw.replace("p0","p1"),photos,9) }.isFailure)
    }
}
