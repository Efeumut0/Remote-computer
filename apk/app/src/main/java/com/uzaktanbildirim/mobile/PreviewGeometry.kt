package com.uzaktanbildirim.mobile

import kotlin.math.min

/** Shared pixel geometry, independent of Android. */
object PreviewGeometry {
    const val MAX_ZOOM = 10f
    data class Transform(val scale: Float, val x: Float, val y: Float)

    /** Focus is measured in an untransformed parent, relative to the child's center. */
    fun zoomAt(current: Transform, factor: Float, focusX: Float, focusY: Float): Transform {
        if (!factor.isFinite() || factor <= 0f) return current
        val scale = (current.scale * factor).coerceIn(1f, MAX_ZOOM)
        val ratio = scale / current.scale
        return Transform(scale, focusX - (focusX - current.x) * ratio,
            focusY - (focusY - current.y) * ratio)
    }
    data class Rect(val left: Float, val top: Float, val width: Float, val height: Float) {
        val right get() = left + width
        val bottom get() = top + height
    }

    data class Content(val width: Int, val height: Int, val encodedWidth: Int, val encodedHeight: Int) {
        fun matches(frameWidth: Int, frameHeight: Int) =
            frameWidth == encodedWidth && frameHeight == encodedHeight
    }

    /** Unknown or invalid metadata disables cropping. */
    fun content(width: Int, height: Int, encodedWidth: Int, encodedHeight: Int): Content? =
        if (width > 0 && height > 0 && width <= encodedWidth && height <= encodedHeight)
            Content(width, height, encodedWidth, encodedHeight) else null

    fun fit(viewWidth: Int, viewHeight: Int, contentWidth: Int, contentHeight: Int): Rect? {
        if (viewWidth <= 0 || viewHeight <= 0 || contentWidth <= 0 || contentHeight <= 0) return null
        val scale = min(viewWidth.toFloat() / contentWidth, viewHeight.toFloat() / contentHeight)
        val w = contentWidth * scale
        val h = contentHeight * scale
        return Rect((viewWidth - w) / 2f, (viewHeight - h) / 2f, w, h)
    }

    fun normalized(rect: Rect, x: Float, y: Float): Pair<Double, Double>? {
        if (!x.isFinite() || !y.isFinite() || rect.width <= 0f || rect.height <= 0f ||
            x < rect.left || x > rect.right || y < rect.top || y > rect.bottom) return null
        return ((x - rect.left) / rect.width).coerceIn(0f, 1f).toDouble() to
            ((y - rect.top) / rect.height).coerceIn(0f, 1f).toDouble()
    }

    /** Preserve viewport-center focus and zoom; clamp only when an image edge is reached. */
    fun viewport(viewWidth: Int, viewHeight: Int, contentWidth: Int, contentHeight: Int,
                 scale: Float, focusX: Float, focusY: Float): Rect? {
        val fit = fit(viewWidth, viewHeight, contentWidth, contentHeight) ?: return null
        if (!scale.isFinite() || !focusX.isFinite() || !focusY.isFinite()) return null
        val w = fit.width * scale.coerceAtLeast(1f)
        val h = fit.height * scale.coerceAtLeast(1f)
        fun position(view: Int, size: Float, focus: Float): Float =
            if (size <= view) (view - size) / 2f
            else (view / 2f - focus.coerceIn(0f, 1f) * size).coerceIn(view - size, 0f)
        return Rect(position(viewWidth, w, focusX), position(viewHeight, h, focusY), w, h)
    }
}

/** User's preview intention survives resource teardown and Activity recreation. */
class PreviewResumeState {
    var screen = false
    var camera = false
    fun background(screenRunning: Boolean, cameraRunning: Boolean) {
        screen = screen || screenRunning
        camera = camera || cameraRunning
    }
    fun stopScreen() { screen = false }
    fun stopCamera() { camera = false }
    fun clear() { stopScreen(); stopCamera() }
}

/** Guarded by the renderer lock. Tokens are EGL presentation timestamps, never decode probes. */
internal class PreviewFrameGate {
    private var lastToken = 0L
    private var firstPending = 0L
    private var lastPending = 0L
    private var delivered = false

    fun submit(): Long {
        lastToken = maxOf(lastToken + 1, System.nanoTime())
        if (firstPending == 0L) firstPending = lastToken
        lastPending = lastToken
        return lastToken
    }

    fun updated(timestamp: Long): Boolean {
        if (delivered || firstPending == 0L || timestamp !in firstPending..lastPending) return false
        delivered = true
        return true
    }

    fun discardPending() {
        firstPending = 0L
        lastPending = 0L
    }

    fun reset() {
        discardPending()
        delivered = false
    }
}

/** Count displayed frames, not the configured sender FPS. No layout-sensitive telemetry text. */
class PreviewFpsMeter {
    private var started = 0L
    private var count = 0
    fun reset() { started = 0L; count = 0 }
    fun frame(now: Long = System.nanoTime()): Double? {
        if (started == 0L) { started = now; count = 0; return null }
        count++
        val elapsed = now - started
        if (elapsed < 1_000_000_000L) return null
        val fps = count * 1_000_000_000.0 / elapsed
        started = now; count = 0
        return fps
    }
}
