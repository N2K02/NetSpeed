package com.netspeed.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Download and upload over the last readings, on one shared scale. */
@Composable
internal fun SpeedGraph(readings: GraphSnapshot, peakText: String) {
    val graph = LocalSpeedGraphColors.current
    val downColor = graph?.download ?: MaterialTheme.colorScheme.primary
    val upColor = graph?.upload ?: MaterialTheme.colorScheme.tertiary
    val line = MaterialTheme.colorScheme.outlineVariant
    Canvas(
        Modifier.fillMaxWidth().height(96.dp)
            .semantics { contentDescription = "Recent speed graph, peak $peakText" }
    ) {
        drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        if (readings.size < 2) return@Canvas
        val step = size.width / (readings.size - 1)
        val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun draw(color: androidx.compose.ui.graphics.Color, upload: Boolean) {
            val path = Path()
            for(i in 0 until readings.size) {
                val y = size.height - readings.normalized(i,upload) * (size.height - stroke.width)
                if (i == 0) path.moveTo(0f, y) else path.lineTo(i * step, y)
            }
            drawPath(path, color, style = stroke)
        }
        draw(upColor,true)
        draw(downColor,false)
    }
}
