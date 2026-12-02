package android.graphics
class SurfaceTexture {
    var timestamp = 0L
    var bufferWidth = 0
    var bufferHeight = 0
    fun setDefaultBufferSize(w: Int, h: Int) { check(w > 0 && h > 0); bufferWidth = w; bufferHeight = h }
}
class Point(val x: Int, val y: Int)
class Bitmap(val width: Int, val height: Int)
class RectF(var left: Float = 0f, var top: Float = 0f, var right: Float = 0f, var bottom: Float = 0f) {
    fun set(l: Float, t: Float, r: Float, b: Float) { left=l; top=t; right=r; bottom=b }
    fun width() = right-left
    fun height() = bottom-top
    fun centerX() = (left+right)/2
    fun centerY() = (top+bottom)/2
}
/** Axis-aligned subset of Android's documented post-concatenation semantics. */
class Matrix {
    var sx=1f; var sy=1f; var tx=0f; var ty=0f
    fun reset() { sx=1f; sy=1f; tx=0f; ty=0f }
    fun set(m: Matrix) { sx=m.sx; sy=m.sy; tx=m.tx; ty=m.ty }
    fun setScale(x: Float, y: Float) { reset(); sx=x; sy=y }
    fun postScale(x: Float, y: Float, px: Float=0f, py: Float=0f) {
        tx=px+(tx-px)*x; ty=py+(ty-py)*y; sx*=x; sy*=y
    }
    fun postTranslate(x: Float, y: Float) { tx+=x; ty+=y }
    fun postConcat(m: Matrix) { tx=tx*m.sx+m.tx; ty=ty*m.sy+m.ty; sx*=m.sx; sy*=m.sy }
    fun mapRect(r: RectF) { r.set(r.left*sx+tx, r.top*sy+ty, r.right*sx+tx, r.bottom*sy+ty) }
    fun invert(out: Matrix): Boolean {
        if (sx == 0f || sy == 0f) return false
        out.sx=1f/sx; out.sy=1f/sy; out.tx=-tx/sx; out.ty=-ty/sy
        return true
    }
    fun mapPoints(p: FloatArray) { p[0]=p[0]*sx+tx; p[1]=p[1]*sy+ty }
}
