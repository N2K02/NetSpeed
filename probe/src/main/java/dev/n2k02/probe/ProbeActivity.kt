package dev.n2k02.probe

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = View(this)
        setContentView(page)
        apply(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        apply(intent)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { blue = !blue; paint() }
        return true
    }

    private fun apply(intent: Intent) {
        blue = false
        paint()
        val bars = WindowInsets.Type.systemBars()
        page.post {
            val controller = window.insetsController ?: return@post
            if (intent.getBooleanExtra("full", false)) controller.hide(bars) else controller.show(bars)
        }
    }

    private fun paint() = page.setBackgroundColor(if (blue) Color.rgb(0, 0, 170) else Color.rgb(0, 170, 0))
}
