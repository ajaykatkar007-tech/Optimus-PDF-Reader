package com.example.pdfreader

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF

/**
 * Something the user added on top of a page, held in memory until "Save copy".
 *
 * All coordinates are in PDF points with the origin at the BOTTOM-LEFT of the
 * page, which is the coordinate system PDFBox writes into the file.
 */
sealed class Annotation {
    abstract val page: Int

    data class Highlight(
        override val page: Int,
        /** left < right, bottom < top */
        val rect: RectF
    ) : Annotation()

    data class Ink(
        override val page: Int,
        val points: List<PointF>
    ) : Annotation()

    /**
     * A text box placed on the page. [x], [y] is the TOP-LEFT corner.
     * The text is rasterised at save time with Android's own text renderer, so
     * Devanagari, Tamil and the other Indian scripts come out shaped correctly.
     */
    data class Text(
        override val page: Int,
        val x: Float,
        val y: Float,
        val text: String,
        val sizePt: Float
    ) : Annotation()

    /** An image placed on the page. [rect] is left < right, bottom < top. */
    data class Picture(
        override val page: Int,
        val rect: RectF,
        val bitmap: Bitmap
    ) : Annotation()
}
