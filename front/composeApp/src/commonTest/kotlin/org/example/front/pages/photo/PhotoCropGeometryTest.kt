package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhotoCropGeometryTest {
    @Test
    fun resolve_drag_handle_prefers_corners() {
        val box = CropBox(left = 0.1f, top = 0.2f, right = 0.9f, bottom = 0.8f)
        val handle = resolveCropDragHandle(box, xRatio = 0.1f, yRatio = 0.2f)
        assertEquals(CropDragHandle.TopLeft, handle)
    }

    @Test
    fun resolve_drag_handle_move_when_inside() {
        val box = CropBox(left = 0.1f, top = 0.2f, right = 0.9f, bottom = 0.8f)
        val handle = resolveCropDragHandle(box, xRatio = 0.4f, yRatio = 0.4f)
        assertEquals(CropDragHandle.Move, handle)
    }

    @Test
    fun move_drag_keeps_box_in_bounds() {
        val box = CropBox(left = 0.1f, top = 0.2f, right = 0.9f, bottom = 0.8f)
        val moved = applyCropDragDelta(
            box = box,
            handle = CropDragHandle.Move,
            dxRatio = 0.4f,
            dyRatio = 0.4f
        )
        assertEquals(0.2f, moved.left, absoluteTolerance = 0.0001f)
        assertEquals(0.4f, moved.top, absoluteTolerance = 0.0001f)
        assertEquals(1f, moved.right, absoluteTolerance = 0.0001f)
        assertEquals(1f, moved.bottom, absoluteTolerance = 0.0001f)
    }

    @Test
    fun corner_drag_respects_min_size() {
        val box = CropBox(left = 0.1f, top = 0.2f, right = 0.3f, bottom = 0.4f)
        val moved = applyCropDragDelta(
            box = box,
            handle = CropDragHandle.TopLeft,
            dxRatio = 0.2f,
            dyRatio = 0.2f,
            minSizeRatio = 0.05f
        )
        assertEquals(0.25f, moved.left, absoluteTolerance = 0.0001f)
        assertEquals(0.35f, moved.top, absoluteTolerance = 0.0001f)
        assertEquals(0.3f, moved.right, absoluteTolerance = 0.0001f)
        assertEquals(0.4f, moved.bottom, absoluteTolerance = 0.0001f)
    }

    @Test
    fun bottom_right_drag_clamps_to_one() {
        val box = CropBox(left = 0.2f, top = 0.2f, right = 0.8f, bottom = 0.8f)
        val moved = applyCropDragDelta(
            box = box,
            handle = CropDragHandle.BottomRight,
            dxRatio = 0.4f,
            dyRatio = 0.4f
        )
        assertTrue(moved.right <= 1f)
        assertTrue(moved.bottom <= 1f)
        assertEquals(1f, moved.right, absoluteTolerance = 0.0001f)
        assertEquals(1f, moved.bottom, absoluteTolerance = 0.0001f)
    }
}
