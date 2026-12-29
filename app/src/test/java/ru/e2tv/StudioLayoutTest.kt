package ru.e2tv

import org.junit.Assert.*
import org.junit.Test

class StudioLayoutTest {
    @Test fun galleryPinsExistingDesignsOnly() {
        val def = "MX_Titanium_C"
        val names = listOf("A","Crystal","D","Deck",def,"Mosaic",CLASSIC_SKIN,"Premiere","Z")
        assertEquals(listOf(def,"Crystal","Premiere","Mosaic","Deck",CLASSIC_SKIN,"A","D","Z"),
            Studio.ordered(names,def))
        assertEquals(listOf("Crystal","A"), Studio.ordered(listOf("A","Crystal"),def))
    }

    @Test fun explicitSettingsSurviveSkinChanges() {
        val prefs = FakePrefs()
        val opt = Options(prefs)
        for (name in listOf("Deck","Mosaic","Crystal","Premiere")) {
            prefs.edit().putString("skin",name).apply()
            for (key in listOf("colors","rows","gap","upcoming","listLR","side","logos","digits")) {
                opt.set(key,0)
                assertEquals(0,opt[key])
            }
        }
        assertEquals(0,opt["upcoming"])
    }

    @Test fun rowMajorGridAndSidePaging() {
        val expected = listOf(14,8,12,15)
        for (type in Studio.values()) {
            val g=StudioLayout(type,1f,0,0,0,false)
            assertEquals(expected[type.ordinal],g.capacity)
            if (!type.tiled) continue
            assertEquals(1,g.horizontal(0,40,1))
            assertEquals(0,g.horizontal(1,40,-1))
            assertEquals(g.columns,g.vertical(0,40,1))
            for (row in 0 until g.lines) {
                val edge = (row+1)*g.columns-1
                val next = g.capacity+row*g.columns
                assertEquals(next,g.horizontal(edge,40,1))
                assertEquals(edge,g.horizontal(next,40,-1))
            }
            assertEquals(g.capacity,g.horizontal(g.capacity-1,g.capacity+1,1))
            assertEquals(0,g.horizontal(0,1,1))
            assertEquals(0,g.horizontal(0,0,-1))
        }
    }

    @Test fun guideMovesFocusWithinThePageBeforeScrolling() {
        for (skin in Studio.values()) for (scale in 7..13) for (rows in listOf(0,1,7,12,22)) {
            val g = StudioLayout(skin,scale/10f,0,rows,0,true)
            for (page in 0..2) {
                val top = page*g.lines
                for (i in 0 until g.lines) {
                    assertEquals(top,g.start(top+i))
                    if (i>0) assertTrue(g.cell(i).y>g.cell(i-1).y)
                }
                assertEquals(top+g.lines,g.start(top+g.lines))
            }
        }
    }

    @Test fun verticalArrowsKeepColumnsAndUseClosestPartialColumn() {
        for (skin in listOf(Studio.DECK, Studio.MOSAIC)) for (scale in 7..13)
            for (requested in listOf(0,7,8,9,10,11,12,13,14,16,18,20,22)) {
                val g = StudioLayout(skin, scale/10f, 0, requested, 10, false)
                val width = g.columns
                val page = g.capacity
                assertEquals(0, g.vertical(0, 0, -1))
                assertEquals(0, g.vertical(0, 1, 1))
                for (column in 0 until g.columns) {
                    val top = column
                    val bottom = page - width + column
                    assertEquals(page + top, g.vertical(bottom, page * 2, 1))
                    assertEquals(bottom, g.vertical(page + top, page * 2, -1))
                    assertEquals(page + bottom, g.vertical(top, page * 2, -1))
                    assertEquals(top, g.vertical(page + bottom, page * 2, 1))
                    for (tail in 1 until page) {
                        val target = minOf(column, tail - 1)
                        val first = page + target
                        val last = (page until page + tail).last { it % width == target }
                        assertEquals(first, g.vertical(bottom, page + tail, 1))
                        assertEquals(last, g.vertical(top, page + tail, -1))
                        assertEquals(target, g.vertical(last, page + tail, 1))
                        assertEquals(page - width + target, g.vertical(first, page + tail, -1))
                        if (last > first) {
                            assertEquals(first + width, g.vertical(first, page + tail, 1))
                            assertEquals(last - width, g.vertical(last, page + tail, -1))
                        }
                    }
                }
            }
    }

    @Test fun menuRowsAndVideoStayInTheirPanels() {
        val video = StudioMenuLayout.video
        assertEquals(1170, video.x)
        assertEquals(123, video.y)
        assertEquals(1870, video.right)
        assertEquals(517, video.bottom)
        for (scale in 7..13) for (count in 0..50) {
            val g = StudioMenuLayout(scale/10f, count)
            assertTrue(g.capacity in 1..maxOf(1,count))
            assertTrue(g.y(g.capacity) <= 955)
            for (row in 0 until g.capacity) assertTrue(g.y(row+1)-g.y(row) >= 6*scale)
        }
    }

    @Test fun descriptionsFollowTheSelectedOption() {
        assertEquals(StudioHelp.LISTS, StudioHelp.menu("Списки каналов"))
        assertEquals(StudioHelp.GAP, StudioHelp.option(Options.ALL.getValue("gap")))
        assertNotEquals(StudioHelp.LISTS, StudioHelp.menu("Часы"))
        for (o in Options.ALL.values) assertTrue(o.key, StudioHelp.option(o).isNotBlank())
    }

    @Test fun allSupportedSizesAndRowsKeepCellsInsideTheirPanel() {
        for (type in Studio.values()) for (guide in listOf(false,true)) for (side in 0..2)
            for (scale in 7..13) for (gap in 0..10 step 2)
                for (rows in listOf(0,7,8,9,10,11,12,13,14,16,18,20,22)) {
                    val g=StudioLayout(type,scale/10f,side,rows,gap,guide)
                    val b=g.board
                    val v=g.video
                    assertTrue(b.x>=v.right || b.right<=v.x || b.y>=v.bottom)
                    assertTrue(b.x>=0 && b.y>=0 && b.right<=1920 && b.bottom<=1080)
                    assertTrue(v.x>=0 && v.y>=0 && v.right<=1920 && v.bottom<=1080)
                    if(rows>0) assertEquals(rows,g.lines)
                    for (i in 0 until g.capacity) {
                        val r=g.cell(i)
                        assertTrue(r.h>=21 && r.w>0 && r.y>=b.y && r.bottom<=b.bottom && r.x>=b.x && r.right<=b.right)
                        if (i%g.columns!=0) {
                            assertEquals(g.cell(i-1).y,r.y)
                            assertTrue(g.cell(i-1).right<=r.x)
                        }
                        if (i>=g.columns) {
                            assertEquals(g.cell(i-g.columns).x,r.x)
                            assertTrue(g.cell(i-g.columns).bottom<=r.y)
                        }
                    }
                    val top=g.start(37)
                    assertTrue(37 in top until top+g.capacity)
                }
    }
}
