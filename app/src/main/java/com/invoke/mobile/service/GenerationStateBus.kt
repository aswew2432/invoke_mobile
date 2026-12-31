package com.invoke.mobile.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Shared in-process state about InvokeAI queue activity, fed by the native Socket.IO connection. */
object GenerationStateBus {
    private val _queueActive = MutableStateFlow(false)

    /** True while at least one queue item is in progress or waiting. */
    val queueActive: StateFlow<Boolean> = _queueActive

    fun setActive(active: Boolean) {
        _queueActive.value = active
    }
}
