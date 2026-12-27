import com.competition.aiphotostudio.module_editor.model.*
import org.junit.Test
import org.junit.Assert.*

class EditorTest {
    @Test fun allGridSwapsPreserveSelection() {
        val photos = (1..9).map { Photo(it.toString()) }
        val grid = Project(photos = photos, order = photos.map { it.id })
        for (i in photos.indices) for (j in photos.indices) {
            val result = grid.swap(i, j)
            val expected = photos.toMutableList()
            java.util.Collections.swap(expected, i, j)
            assertEquals(expected, result.selected())
            assertEquals(photos, result.swap(i, j).selected())
            assertEquals(photos, grid.selected())
        }
    }

    @Test fun replacementAfterSwapKeepsExportOrderAndReasons() {
        val result = p.swap(0, 1).replace(1, "c")
        assertEquals(listOf(Photo("b"), Photo("c")), result.selected())
        assertEquals("手动移至备选", result.reasons["a"])
        assertEquals("手动选入", result.reasons["c"])
        assertEquals("手动调序", result.reasons["b"])
        assertEquals(p.photos, result.photos)
    }

    @Test fun invalidSlotsLeaveProjectUntouched() {
        for (i in listOf(-1, p.order.size, Int.MAX_VALUE)) {
            assertEquals(p, p.replace(i, "c"))
            assertEquals(p, p.swap(0, i))
        }
        assertEquals(p, p.swap(1, 1))
        assertTrue(Project().selected().isEmpty())
    }

    @Test fun paperLimitsAreStable() {
        val paper = papers.first()
        assertEquals(paper.copy(inset = 0, radius = 160),
            paper.copy(inset = Int.MIN_VALUE, radius = Int.MAX_VALUE).safe())
        papers.forEach { assertEquals(it, it.safe()) }
    }

    @Test fun blankCaptionPartsDoNotAddSeparators() {
        assertEquals("", Copy(" ", "\t", "\n").text())
        assertEquals("正文", Copy(body = "正文").text())
        assertEquals("标题\n\n正文\n\n#标签", Copy("标题", "正文", "#标签").text())
    }
    private val p=Project(photos=listOf(Photo("a"),Photo("b"),Photo("c")),order=listOf("a","b"))
    @Test fun swapIsReversible() {
        assertEquals(listOf("b","a"),p.swap(0,1).order)
        assertEquals(p.order,p.swap(0,1).swap(1,0).order)
        assertEquals(p,p.swap(-1,1))
    }
    @Test fun replacementDoesNotDuplicate() {
        assertEquals(p,p.replace(0,"b"))
        assertEquals(p,p.replace(0,"missing"))
        assertEquals(listOf("c","b"),p.replace(0,"c").order)
    }
    @Test fun paperBounds() {
        val style=papers.first().copy(inset=900,radius=-55).safe()
        assertEquals(140,style.inset)
        assertEquals(0,style.radius)
    }
    @Test fun captions(){ assertEquals("题目\n\n#生活",Copy("题目","","#生活").text()) }
}
