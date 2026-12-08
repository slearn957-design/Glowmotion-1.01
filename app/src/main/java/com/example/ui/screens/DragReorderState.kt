package com.example.ui.screens

/**
 * State and callback holder for reordering tracks and dragging clips across timeline layers
 */
data class DragReorderState(
    val draggingClipId: String? = null,
    val sourceTrack: String? = null,
    val dragOffsetX: Float = 0f,
    val dragOffsetY: Float = 0f
)
