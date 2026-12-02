package com.uzaktanbildirim.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs
import kotlin.math.max

class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageView(context, attrs, defStyleAttr) {
    private val baseMatrix = Matrix()
    private val supportMatrix = Matrix()
    private val drawMatrix = Matrix()
    private val drawableRect = RectF()
    private val scaleDetector = ScaleGestureDetector(context, ScaleListener())
    private val gestureDetector = GestureDetector(context, GestureListener())

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private var gestureMoved = false
    private var currentScale = 1f
    private var geometryWidth = 0
    private var geometryHeight = 0
    private var geometryViewWidth = 0
    private var geometryViewHeight = 0
    private var imageTapListener: ((Float, Float) -> Unit)? = null

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    override fun setImageBitmap(bm: Bitmap?) {
        val focus = normalizedFocus()
        super.setImageBitmap(bm)
        rebuildGeometry(focus)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry(normalizedFocus())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) {
            return super.onTouchEvent(event)
        }

        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastTouchX = event.x
                lastTouchY = event.y
                downX = event.x
                downY = event.y
                isDragging = false
                gestureMoved = false
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                gestureMoved = true
                val survivor = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == 0) 1 else 0
                if (survivor < event.pointerCount) {
                    lastTouchX = event.getX(survivor)
                    lastTouchY = event.getY(survivor)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > 8f || abs(event.y - downY) > 8f) gestureMoved = true
                if (!scaleDetector.isInProgress && event.pointerCount == 1 && currentScale > 1f) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (dx != 0f || dy != 0f) {
                        supportMatrix.postTranslate(dx, dy)
                        constrainTranslation()
                        applyCurrentMatrix()
                        isDragging = true
                        if (abs(dx) > 2f || abs(dy) > 2f) {
                            gestureMoved = true
                        }
                    }
                }
                lastTouchX = event.x
                lastTouchY = event.y
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                isDragging = false
            }
        }

        return true
    }

    override fun performClick(): Boolean = super.performClick()

    fun setOnImageTapListener(listener: ((Float, Float) -> Unit)?) {
        imageTapListener = listener
    }

    fun resetZoom() {
        currentScale = 1f
        rebuildGeometry(0.5f to 0.5f)
    }

    private fun mappedRect(): PreviewGeometry.Rect? {
        if (geometryWidth <= 0 || geometryHeight <= 0) return null
        drawableRect.set(0f, 0f, geometryWidth.toFloat(), geometryHeight.toFloat())
        imageMatrix.mapRect(drawableRect)
        return PreviewGeometry.Rect(drawableRect.left, drawableRect.top,
            drawableRect.width(), drawableRect.height())
    }

    private fun normalizedFocus(): Pair<Float, Float> {
        val rect = mappedRect() ?: return 0.5f to 0.5f
        return ((geometryViewWidth / 2f - rect.left) / rect.width).coerceIn(0f, 1f) to
            ((geometryViewHeight / 2f - rect.top) / rect.height).coerceIn(0f, 1f)
    }

    private fun rebuildGeometry(focus: Pair<Float, Float>) {
        val targetDrawable = drawable
        if (targetDrawable == null) {
            baseMatrix.reset()
            supportMatrix.reset()
            drawMatrix.reset()
            currentScale = 1f
            geometryWidth = 0
            geometryHeight = 0
            imageMatrix = drawMatrix
            return
        }
        val viewWidth = width - paddingLeft - paddingRight
        val viewHeight = height - paddingTop - paddingBottom
        val drawableWidth = max(1, targetDrawable.intrinsicWidth)
        val drawableHeight = max(1, targetDrawable.intrinsicHeight)
        val fit = PreviewGeometry.fit(viewWidth, viewHeight, drawableWidth, drawableHeight) ?: return
        val target = PreviewGeometry.viewport(viewWidth, viewHeight, drawableWidth, drawableHeight,
            currentScale, focus.first, focus.second) ?: return
        baseMatrix.reset()
        supportMatrix.reset()
        val scale = fit.width / drawableWidth
        baseMatrix.postScale(scale, scale)
        baseMatrix.postTranslate(fit.left, fit.top)
        supportMatrix.postScale(currentScale, currentScale)
        supportMatrix.postTranslate(target.left - fit.left * currentScale,
            target.top - fit.top * currentScale)
        geometryWidth = drawableWidth
        geometryHeight = drawableHeight
        geometryViewWidth = viewWidth
        geometryViewHeight = viewHeight
        applyCurrentMatrix()
    }

    fun imagePointToNormalized(x: Float, y: Float): Pair<Double, Double>? {
        if (drawable == null) return null
        return PreviewGeometry.normalized(mappedRect() ?: return null, x - paddingLeft, y - paddingTop)
    }

    private fun applyCurrentMatrix() {
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(supportMatrix)
        imageMatrix = drawMatrix
    }

    private fun constrainTranslation() {
        val targetDrawable = drawable ?: return
        drawMatrix.set(baseMatrix)
        drawMatrix.postConcat(supportMatrix)
        drawableRect.set(0f, 0f, targetDrawable.intrinsicWidth.toFloat(), targetDrawable.intrinsicHeight.toFloat())
        drawMatrix.mapRect(drawableRect)

        var deltaX = 0f
        var deltaY = 0f
        val width = width - paddingLeft - paddingRight
        val height = height - paddingTop - paddingBottom

        if (drawableRect.width() <= width) {
            deltaX = width / 2f - drawableRect.centerX()
        } else {
            if (drawableRect.left > 0f) {
                deltaX = -drawableRect.left
            } else if (drawableRect.right < width) {
                deltaX = width - drawableRect.right
            }
        }

        if (drawableRect.height() <= height) {
            deltaY = height / 2f - drawableRect.centerY()
        } else {
            if (drawableRect.top > 0f) {
                deltaY = -drawableRect.top
            } else if (drawableRect.bottom < height) {
                deltaY = height - drawableRect.bottom
            }
        }

        if (deltaX != 0f || deltaY != 0f) {
            supportMatrix.postTranslate(deltaX, deltaY)
        }
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val newScale = (currentScale * detector.scaleFactor).coerceIn(1f, PreviewGeometry.MAX_ZOOM)
            val factor = newScale / currentScale
            supportMatrix.postScale(factor, factor, detector.focusX - paddingLeft, detector.focusY - paddingTop)
            currentScale = newScale
            gestureMoved = true
            constrainTranslation()
            applyCurrentMatrix()
            return true
        }
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!gestureMoved) {
                imageTapListener?.invoke(e.x, e.y)
                return imageTapListener != null
            }
            return false
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            gestureMoved = true
            if (currentScale > 1f) {
                supportMatrix.reset()
                currentScale = 1f
            } else {
                val factor = 2.2f
                supportMatrix.postScale(factor, factor, e.x - paddingLeft, e.y - paddingTop)
                currentScale = factor
                constrainTranslation()
            }
            applyCurrentMatrix()
            return true
        }
    }
}
