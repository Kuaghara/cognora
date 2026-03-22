package org.example.front.pages.photo

internal enum class CropDragHandle {
    None,
    Move,
    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight
}

internal const val CropMinSizeRatio = 0.05f

internal fun resolveCropDragHandle(
    box: CropBox,
    xRatio: Float,
    yRatio: Float,
    cornerHitRadiusRatio: Float = 0.06f
): CropDragHandle {
    fun nearCorner(cornerX: Float, cornerY: Float): Boolean {
        return kotlin.math.abs(xRatio - cornerX) <= cornerHitRadiusRatio &&
            kotlin.math.abs(yRatio - cornerY) <= cornerHitRadiusRatio
    }

    return when {
        nearCorner(box.left, box.top) -> CropDragHandle.TopLeft
        nearCorner(box.right, box.top) -> CropDragHandle.TopRight
        nearCorner(box.left, box.bottom) -> CropDragHandle.BottomLeft
        nearCorner(box.right, box.bottom) -> CropDragHandle.BottomRight
        xRatio in box.left..box.right && yRatio in box.top..box.bottom -> CropDragHandle.Move
        else -> CropDragHandle.None
    }
}

internal fun applyCropDragDelta(
    box: CropBox,
    handle: CropDragHandle,
    dxRatio: Float,
    dyRatio: Float,
    minSizeRatio: Float = CropMinSizeRatio
): CropBox {
    return when (handle) {
        CropDragHandle.None -> box
        CropDragHandle.Move -> moveCropBox(box, dxRatio, dyRatio)
        CropDragHandle.TopLeft -> box.copy(
            left = (box.left + dxRatio).coerceIn(0f, box.right - minSizeRatio),
            top = (box.top + dyRatio).coerceIn(0f, box.bottom - minSizeRatio)
        )

        CropDragHandle.TopRight -> box.copy(
            right = (box.right + dxRatio).coerceIn(box.left + minSizeRatio, 1f),
            top = (box.top + dyRatio).coerceIn(0f, box.bottom - minSizeRatio)
        )

        CropDragHandle.BottomLeft -> box.copy(
            left = (box.left + dxRatio).coerceIn(0f, box.right - minSizeRatio),
            bottom = (box.bottom + dyRatio).coerceIn(box.top + minSizeRatio, 1f)
        )

        CropDragHandle.BottomRight -> box.copy(
            right = (box.right + dxRatio).coerceIn(box.left + minSizeRatio, 1f),
            bottom = (box.bottom + dyRatio).coerceIn(box.top + minSizeRatio, 1f)
        )
    }.normalized()
}

private fun moveCropBox(
    box: CropBox,
    dxRatio: Float,
    dyRatio: Float
): CropBox {
    val width = (box.right - box.left).coerceAtLeast(CropMinSizeRatio)
    val height = (box.bottom - box.top).coerceAtLeast(CropMinSizeRatio)

    val nextLeft = (box.left + dxRatio).coerceIn(0f, 1f - width)
    val nextTop = (box.top + dyRatio).coerceIn(0f, 1f - height)

    return CropBox(
        left = nextLeft,
        top = nextTop,
        right = nextLeft + width,
        bottom = nextTop + height
    ).normalized()
}
