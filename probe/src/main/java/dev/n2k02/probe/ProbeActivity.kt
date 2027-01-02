package dev.n2k02.probe

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets

/**
 * One plain color, so anything drawn over it can be counted. A touch switches green and blue.
 * `am start -n dev.n2k02.probe/.ProbeActivity --ez full true` hides the status bar like a video.
 */
class ProbeActivity : Activity() {
    private lateinit var page: View
    private var blue = false
    private var touches = 0
    private var full = false
    private var rotation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = View(this)
        setContentView(page)
        touches = savedInstanceState?.getInt("touches") ?: 0
        page.setOnApplyWindowInsetsListener { _, insets ->
            Log.i("NetSpeedProbe", "STATUS_HIDDEN ${!insets.isVisible(WindowInsets.Type.statusBars())}")
            insets
        }
        // A configuration change must retain the actual last fullscreen request.
        full = savedInstanceState?.getBoolean(STATE_FULL) ?: intent.getBooleanExtra("full", false)
        rotation = savedInstanceState?.getInt(STATE_ROTATION) ?: intent.getIntExtra("rotation", 0)
        apply()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("full")) full = intent.getBooleanExtra("full", false)
        rotation = intent.getIntExtra("rotation", rotation)
        apply()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("touches", touches)
        outState.putBoolean(STATE_FULL, full)
        outState.putInt(STATE_ROTATION, rotation)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touches++
            blue = !blue; paint()
            Log.i("NetSpeedProbe", "TOUCH count=$touches")
        }
        return true
    }

    private fun apply() {
        val orientation = if (rotation == 1) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != orientation) requestedOrientation = orientation
        blue = false
        paint()
        val bars = WindowInsets.Type.systemBars()
        page.post {
            val controller = window.insetsController ?: return@post
            if (full) controller.hide(bars) else controller.show(bars)
        }
    }

    private fun paint() = page.setBackgroundColor(if (blue) Color.rgb(0, 0, 170) else Color.rgb(0, 170, 0))

    companion object {
        private const val STATE_FULL = "probe_fullscreen"
        private const val STATE_ROTATION = "probe_rotation"
    }
}
