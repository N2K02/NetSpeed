package com.netspeed.app

/** When the meter shows: with the status bar, and whenever Android doesn't say. */
internal object MeterVisibility {
    /** [reported] is null while Android has no answer yet. A meter must never stay hidden on a guess. */
    fun statusBarVisible(reported: Boolean?): Boolean = reported ?: true

    /** Opacity of the whole window. It keeps its surface at 0, so Android keeps informing it. */
    fun windowAlpha(statusBarVisible: Boolean): Float = if (statusBarVisible) 1f else 0f
}
