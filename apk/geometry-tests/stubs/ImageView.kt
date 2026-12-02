package androidx.appcompat.widget
import android.content.Context
import android.util.AttributeSet
import android.graphics.*
import android.view.View
class Drawable(val intrinsicWidth: Int, val intrinsicHeight: Int)
open class AppCompatImageView(context: Context, attrs: AttributeSet?, style: Int): View() {
    enum class ScaleType { MATRIX }
    var scaleType=ScaleType.MATRIX
    var imageMatrix=Matrix()
    var drawable: Drawable?=null
    open fun setImageBitmap(bitmap: Bitmap?) { drawable=bitmap?.let { Drawable(it.width,it.height) } }
}
