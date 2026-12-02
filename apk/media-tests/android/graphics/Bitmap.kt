package android.graphics
class Bitmap(val pixels: IntArray, val width: Int, val height: Int) {
    enum class Config { ARGB_8888 }
    var isRecycled=false
    fun recycle() { check(!isRecycled); isRecycled=true }
    companion object {
        fun createBitmap(pixels: IntArray, width: Int, height: Int, config: Config)=Bitmap(pixels.copyOf(width*height),width,height)
    }
}
object BitmapFactory {
    class Options { var inPreferredConfig=Bitmap.Config.ARGB_8888 }
    fun decodeByteArray(bytes: ByteArray, offset: Int, size: Int, options: Options): Bitmap? =
        if (bytes.isEmpty()) null else Bitmap(IntArray(4),2,2)
}
