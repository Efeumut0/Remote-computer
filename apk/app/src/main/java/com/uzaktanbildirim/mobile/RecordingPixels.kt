package com.uzaktanbildirim.mobile

import java.nio.ByteBuffer

/** Decoder coordinates: content starts at (0,0), alignment padding is right/bottom. */
internal object RecordingPixels {
    fun convert(y: ByteBuffer, strideY: Int, u: ByteBuffer, strideU: Int, v: ByteBuffer, strideV: Int,
                width: Int, height: Int, rotation: Int, output: IntArray) {
        require(width > 0 && height > 0 && output.size >= width * height)
        require(rotation in listOf(0, 90, 180, 270))
        val outWidth = if (rotation % 180 == 0) width else height
        for (row in 0 until height) for (column in 0 until width) {
            val luma = ((y.get(row * strideY + column).toInt() and 255) - 16).coerceAtLeast(0)
            val cb = (u.get(row / 2 * strideU + column / 2).toInt() and 255) - 128
            val cr = (v.get(row / 2 * strideV + column / 2).toInt() and 255) - 128
            val r = ((298 * luma + 409 * cr + 128) shr 8).coerceIn(0,255)
            val g = ((298 * luma - 100 * cb - 208 * cr + 128) shr 8).coerceIn(0,255)
            val b = ((298 * luma + 516 * cb + 128) shr 8).coerceIn(0,255)
            val dx = when (rotation) { 90 -> height - 1 - row; 180 -> width - 1 - column; 270 -> row; else -> column }
            val dy = when (rotation) { 90 -> column; 180 -> height - 1 - row; 270 -> width - 1 - column; else -> row }
            output[dy * outWidth + dx] = (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
