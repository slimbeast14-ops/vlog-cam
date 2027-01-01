package com.vlogcam.thumbs

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModelTest {
    @Test fun everySettingSurvivesSaving() {
        val doc = Doc(
            Background(Fill.PHOTO, 1, 2, 3, "a.jpg", 1.5f, 10.5f, -4f, 20, 30, 5, 40),
            listOf(
                TextLayer(4, "Hé\n\"you\" 😀", "Bangers", 99.5f, 1f, 2f, -33f, 7, 2, false, 3, 8, false, 9, 21, 200, 0, 100),
                TextLayer(9, "b")))
        assertEquals(doc, Doc.fromJson(doc.toJson()))
        assertEquals(Doc(), Doc.fromJson(Doc().toJson()))
    }

    @Test fun oneDragIsOneUndo() {
        val h = History(Doc())
        val start = h.doc
        fun blur(v: Int) = h.edit("blur") { it.copy(background = it.background.copy(blur = v)) }
        blur(1); blur(2); blur(3); h.seal()
        blur(4); blur(5); h.seal()
        h.undo(); assertEquals(3, h.doc.background.blur)
        h.undo(); assertEquals(start, h.doc); assertFalse(h.canUndo)
        h.redo(); h.redo(); assertEquals(5, h.doc.background.blur); assertFalse(h.canRedo)
        h.undo(); blur(9); assertFalse(h.canRedo)
        h.undo(); assertEquals(3, h.doc.background.blur)
    }

    @Test fun photoAlwaysCoversTheThumbnail() {
        val b = Renderer.clampPan(Background(zoom = 1f, panX = 900f, panY = -900f), 1000 to 1000)
        assertEquals(0f, b.panX, 0.01f); assertEquals(-280f, b.panY, 0.01f)
    }

    @Test fun nearlyLevelTextBecomesLevel() {
        assertEquals(0f, CanvasView.tidyAngle(358f), 0f)
        assertEquals(-170f, CanvasView.tidyAngle(190f), 0.01f)
    }
}
