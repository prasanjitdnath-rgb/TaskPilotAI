package com.taskpilot.ai.engine

import kotlinx.coroutines.flow.MutableStateFlow

/** Results from the on-screen pickers (floating window) back to the step editor. */
sealed class PickResult {
    data class Point(val field: Int, val x: Float, val y: Float) : PickResult()   // field 1 = start/tap, 2 = swipe end
    data class Image(val template: String) : PickResult()
}

object PickBus { val result = MutableStateFlow<PickResult?>(null) }
