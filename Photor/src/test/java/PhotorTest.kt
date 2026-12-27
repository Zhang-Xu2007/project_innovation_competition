import com.competition.aiphotostudio.module_editor.ui.Memory
import com.competition.aiphotostudio.module_editor.model.Platform
import com.competition.aiphotostudio.module_editor.integration.Snapshot
import com.google.gson.Gson
import org.junit.Test
import org.junit.Assert.*

class PhotorTest {
    val photos=listOf("content://album/1","content://album/2")
    val a=Memory("memory-1","毕业","西湖","复古","2026-06-12",photos)
    @Test fun memoryToProject() {
        val p=a.createProject()
        assertEquals(a.id,p.anchorId)
        assertEquals(a.title,p.title)
        assertEquals(a.mood,p.emotion)
        assertEquals(Platform.JOURNAL,p.platform)
        assertEquals(photos,p.photos.map { it.uri })
        assertTrue(p.photos.all { it.date==a.day && it.location==a.place })
    }
    @Test fun memoryRoundtrip(){
        val p=Gson().fromJson(Gson().toJson(a),Memory::class.java).createProject()
        assertEquals(p,Snapshot.read(Snapshot.row(p)))
    }
    @Test fun noUnsafeUris(){
        for(list in listOf(emptyList(),listOf("file:///sdcard/img.jpg"),listOf("https://example.org"))) {
            assertTrue(runCatching { a.copy(photos=list).createProject() }.isFailure)
        }
    }
    @Test fun distinctSelections(){
        assertEquals(2,a.copy(photos=photos+photos).createProject().photos.size)
        assertNotEquals(a.createProject().id,a.createProject().id)
    }
}
