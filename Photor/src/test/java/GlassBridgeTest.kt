import com.competition.aiphotostudio.module_editor.ui.glassProject
import com.competition.aiphotostudio.module_editor.model.Platform
import com.photor.anchor.contract.*
import org.junit.Test
import org.junit.Assert.*

class GlassBridgeTest {
    private val photo=ExportedMemoryPhoto("x","content://album/1",0,"Asia/Shanghai")
    private val pkg=MemoryAnchorPackage(eventId="event",version=1,confirmedAtEpochMs=1,
        provenance=ContentProvenance.MANUAL_CREATED,dataOrigin=DataOriginTag.REAL_ALBUM,
        title="海岸",description="沿着沙滩散步",tags=listOf("#海边","旅行"),coverPhotoId="x",photos=listOf(photo))
    @Test fun savedContentIsPreserved(){
        val p=glassProject(pkg)
        assertEquals("event",p.anchorId)
        assertEquals(Platform.JOURNAL,p.platform)
        assertEquals("1970-01-01T08:00",p.photos.single().date)
        assertEquals("#海边 #旅行",p.copy.tags)
        assertEquals(pkg.description,p.copy.body)
    }
    @Test fun examplesAndPrivatePathsCannotBeImported(){
        assertTrue(runCatching {glassProject(pkg.copy(dataOrigin=DataOriginTag.DEMO_FIXTURE))}.isFailure)
        assertTrue(runCatching {glassProject(pkg.copy(photos=listOf(photo.copy(uri="file:///private"))))}.isFailure)
    }
    @Test fun keepsOrderAndLimitsUniquePhotos(){
        val items=(1..19).map {photo.copy(uri="content://album/$it")}
        val p=glassProject(pkg.copy(photos=listOf(photo)+items))
        assertEquals(items.take(15).map {it.uri},p.photos.map {it.uri})
    }
}
