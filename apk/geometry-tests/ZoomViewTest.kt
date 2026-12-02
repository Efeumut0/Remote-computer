package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.view.ScaleGestureDetector
import kotlin.math.abs

fun zoomViewTests() {
    val view = ZoomableImageView(Context())
    view.width = 1000
    view.height = 1000
    view.setImageBitmap(Bitmap(1920, 1080))
    Handler.drain()
    check(view.imagePointToNormalized(500f, 0f) == null)
    val field = ZoomableImageView::class.java.getDeclaredField("scaleDetector")
    field.isAccessible = true
    val detector = field.get(view) as ScaleGestureDetector
    detector.scaleFactor = 3f
    detector.focusX = 700f
    detector.focusY = 450f
    detector.listener.onScale(detector)
    val focus = view.imagePointToNormalized(500f, 500f)!!
    fun verifyFocus(x: Float, y: Float) {
        val after = view.imagePointToNormalized(x, y)!!
        check(abs(after.first - focus.first) < 0.00001)
        check(abs(after.second - focus.second) < 0.00001)
    }
    val scaleField = ZoomableImageView::class.java.getDeclaredField("currentScale")
    scaleField.isAccessible = true
    view.setImageBitmap(Bitmap(2560, 1440))
    Handler.drain()
    verifyFocus(500f, 500f)
    check(scaleField.getFloat(view) == 3f)
    repeat(10) { view.setImageBitmap(Bitmap(2560, 1440)) }
    Handler.drain()
    verifyFocus(500f, 500f)
    view.width = 1200
    view.height = 800
    view.onSizeChanged(1200, 800, 1000, 1000)
    verifyFocus(600f, 400f)
    check(scaleField.getFloat(view) == 3f)
    view.resetZoom()
    check(view.imagePointToNormalized(600f, 400f) == (0.5 to 0.5))
    detector.scaleFactor = 2f
    detector.focusX = 600f
    detector.focusY = 400f
    detector.listener.onScale(detector)
    view.onTouchEvent(android.view.MotionEvent(android.view.MotionEvent.ACTION_DOWN, 800f, 400f))
    view.onTouchEvent(android.view.MotionEvent(android.view.MotionEvent.ACTION_POINTER_DOWN, 800f, 400f, 2))
    view.onTouchEvent(android.view.MotionEvent(android.view.MotionEvent.ACTION_POINTER_UP, 200f, 400f, 2))
    val afterPinch = view.imagePointToNormalized(600f, 400f)
    view.onTouchEvent(android.view.MotionEvent(android.view.MotionEvent.ACTION_MOVE, 200f, 400f))
    check(view.imagePointToNormalized(600f, 400f) == afterPinch) { "Pointer handoff caused a pan jump" }
    view.setImageBitmap(null)
    check(view.imagePointToNormalized(600f, 400f) == null)
    println("PASS: actual ZoomableImageView bitmap replacement, viewport resize, zoom reset")
}
