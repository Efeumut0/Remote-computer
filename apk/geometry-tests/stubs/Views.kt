package android.view
import android.content.Context
import android.util.AttributeSet
import android.graphics.*
open class View {
    var width=0; var height=0
    var paddingLeft=0; var paddingRight=0; var paddingTop=0; var paddingBottom=0
    var isClickable=false
    val parent: View?=null
    open fun onMeasure(w: Int, h: Int) {}
    open fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {}
    open fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {}
    open fun onTouchEvent(e: MotionEvent)=true
    open fun performClick()=true
    fun setMeasuredDimension(w: Int, h: Int) {}
    fun requestLayout() {}
    fun post(action: () -> Unit) = android.os.Handler(android.os.Looper.getMainLooper()).post(action)
    fun requestDisallowInterceptTouchEvent(disallow: Boolean) {}
}
open class TextureView(context: Context, attrs: AttributeSet?): View() {
    var isOpaque=false
    var isAvailable=false
    var surfaceTexture: SurfaceTexture?=null
    var surfaceTextureListener: SurfaceTextureListener?=null
    fun setTransform(matrix: Matrix) {}
    interface SurfaceTextureListener {
        fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean
        fun onSurfaceTextureUpdated(surface: SurfaceTexture)
    }
}
class MotionEvent(val actionMasked: Int, val x: Float=0f, val y: Float=0f,
                  val pointerCount: Int=1, val actionIndex: Int=0) {
    fun getX(index: Int)=x
    fun getY(index: Int)=y
    companion object { const val ACTION_DOWN=0; const val ACTION_MOVE=1; const val ACTION_UP=2; const val ACTION_CANCEL=3; const val ACTION_POINTER_DOWN=5; const val ACTION_POINTER_UP=6 }
}
class GestureDetector(context: Context, val listener: SimpleOnGestureListener) {
    fun onTouchEvent(e: MotionEvent) {}
    open class SimpleOnGestureListener {
        open fun onSingleTapConfirmed(e: MotionEvent)=false
        open fun onDoubleTap(e: MotionEvent)=false
    }
}
class ScaleGestureDetector(context: Context, val listener: SimpleOnScaleGestureListener) {
    var isInProgress=false
    var scaleFactor=1f; var focusX=0f; var focusY=0f
    fun onTouchEvent(e: MotionEvent) {}
    open class SimpleOnScaleGestureListener { open fun onScale(detector: ScaleGestureDetector)=false }
}
