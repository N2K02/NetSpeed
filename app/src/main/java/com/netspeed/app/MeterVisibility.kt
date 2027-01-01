package com.netspeed.app

/** Public Android touch-obscuring limit applies to one untrusted overlay.
 * Unknown/malformed platform limits cannot safely promise pass-through. */
internal object MeterVisibility {
    fun windowAlpha(apiLevel: Int, maximum: Float?): Float? =
        if (apiLevel < 31) 1f
        else maximum?.takeIf { it.isFinite() && it > 0f && it <= 1f }
            ?.let { minOf(it, 0.8f) }

    data class Placement(val xFromRight: Int, val y: Int)

    /** Keep the existing horizontal/vertical settings, with enough room for text
     * at either edge and platform-reported cutouts. Coordinates are physical. */
    fun placement(
        width: Int, height: Int, textWidth: Int, rowHeight: Int,
        position: Int, vertical: Int, leftInset: Int, rightInset: Int,
        cutoutLeft: Int = 0, cutoutRight: Int = 0, cutoutBottom: Int = 0,
    ): Placement {
        if (width <= 0 || height <= 0) return Placement(0, 0)
        if(NativeMeter.AVAILABLE){
            val packed=try{NativeMeter.placementNative(width,height,textWidth,rowHeight,position,vertical,
                leftInset,rightInset,cutoutLeft,cutoutRight,cutoutBottom)}
                catch(_:LinkageError){-1L} catch(_:SecurityException){-1L}
            val x=(packed ushr 32).toInt()
            val y=packed.toInt()
            if(packed>=0L&&x in 0 until width&&y in 0 until height)return Placement(x,y)
        }
        return placementManaged(width,height,textWidth,rowHeight,position,vertical,leftInset,rightInset,
            cutoutLeft,cutoutRight,cutoutBottom)
    }

    internal fun placementManaged(
        width:Int,height:Int,textWidth:Int,rowHeight:Int,position:Int,vertical:Int,leftInset:Int,rightInset:Int,
        cutoutLeft:Int,cutoutRight:Int,cutoutBottom:Int,
    ):Placement {
        if (width <= 0 || height <= 0) return Placement(0, 0)
        val left = leftInset.coerceIn(0, width - 1)
        val right = (width - rightInset.coerceIn(0, width - left - 1))
        val content = textWidth.coerceIn(1, right - left)
        val row = rowHeight.coerceIn(1, height)
        val desiredRight = (width.toLong() * position.coerceIn(0, 1000) / 1000).toInt()
        val end = desiredRight.coerceIn(left + content, right)
        var y = vertical.coerceIn(0, height - row)
        // A center notch can occupy part of the status row. Only move below it
        // when the selected interval actually intersects its reported bounds.
        if (cutoutBottom > y && end > cutoutLeft && end - content < cutoutRight) {
            y = cutoutBottom.coerceIn(0, height - row)
        }
        return Placement(width - end, y)
    }
}
