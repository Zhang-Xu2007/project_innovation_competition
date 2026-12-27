import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.community.Post
import org.junit.Assert.*
import org.junit.Test

class AccessTest {
    val p=Post(11,"user","title","body","JOURNAL",listOf("file"),papers.last(),account="L1",scope="private")
    @Test fun privatePosts(){assertTrue(p.visibleTo("L1",false));assertFalse(p.visibleTo("L2",true))}
    @Test fun friendsOnly(){
        val q=p.copy(scope="friends")
        assertFalse(q.visibleTo("L2",false));assertTrue(q.visibleTo("L2",true))
        assertFalse(q.visibleTo("",true))
    }
    @Test fun separateGuests(){
        assertTrue(p.copy(account=null,scope=null).visibleTo("",false))
        assertFalse(p.copy(account=null,scope=null).visibleTo("L2",false))
        assertTrue(p.copy(scope="public").visibleTo("L2",false))
    }
    @Test fun distinguishPhotoSetsAndTitles(){
        val repo=com.swc.memoryanchor.data.repo.ImportRepository.Companion
        val key=repo.eventKey(setOf("a","b"),"旅行")
        assertEquals(key,repo.eventKey(setOf("b","a")," 旅行 "))
        assertNotEquals(key,repo.eventKey(setOf("a","c"),"旅行"))
        assertNotEquals(key,repo.eventKey(setOf("a","b"),"毕业"))
    }
    @Test fun templateEffects(){
        val style=p.paper.copy(grade=5,fx=2,layout=3)
        assertEquals(style,p.copy(paper=style).template().paper)
        assertEquals(0,style.copy(grade=-4).safe().grade)
        assertEquals(4,style.copy(layout=99).safe().layout)
    }
}
