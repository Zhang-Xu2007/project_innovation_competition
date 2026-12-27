import com.competition.aiphotostudio.module_editor.integration.*
import com.competition.aiphotostudio.module_editor.model.*
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class UnifiedTest {
    private val p=Project(id="example",title="同一项目",photos=listOf(Photo("1"),Photo("2")),
        order=listOf("1","2"),updated=123,copy=Copy("标题","正文","#话题"))
    private val raw=Gson().toJson(p)
    @Test fun migrateWithoutChanges() {
        assertEquals(p,Snapshot.read(LegacyDrafts.convert(raw,null)!!))
    }
    @Test fun noDuplicateOnRetry() {
        assertNull(LegacyDrafts.convert(raw,Snapshot.row(p)))
    }
    @Test fun keepBothVersions() {
        val newer=Snapshot.row(p.copy(title="新版本"))
        val old=LegacyDrafts.convert(raw,newer)!!
        assertNotEquals(newer.projectId,old.projectId)
        assertEquals(p.copy,Snapshot.read(old)!!.copy)
        assertEquals(old,LegacyDrafts.convert(raw,newer))
    }
    @Test fun skipInvalidDraft() {
        for(x in listOf("bad","{}","null")) assertNull(LegacyDrafts.convert(x,null))
    }
    @Test fun resumeIncompleteDraft() {
        assertEquals(Page.IMPORT,p.copy(order=emptyList()).resumePage())
        assertEquals(Page.WORKBENCH,p.resumePage())
    }
    @Test fun restoreOnlyLayout() {
        val changed=p.swap(0,1).copy(platform=Platform.JOURNAL,copy=Copy("手改标题"),paper=papers.last())
        assertEquals(p.copy(copy=changed.copy,paper=changed.paper),changed.restoreOrder(p))
    }
}
