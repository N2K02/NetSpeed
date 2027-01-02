package com.netspeed.app

/** Keep label and value readable without another measurement or layout animation. */
internal fun useSingleDashboardColumn(widthDp: Float, fontScale: Float): Boolean =
    widthDp < 280f || fontScale >= 1.3f
