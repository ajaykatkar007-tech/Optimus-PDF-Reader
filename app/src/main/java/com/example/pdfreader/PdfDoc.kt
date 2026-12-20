package com.example.pdfreader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

/**
 * Thin wrapper over the platform [PdfRenderer].
 *
 * PdfRenderer is NOT thread safe, so every call must come from the same
 * thread (the app uses a single-thread executor).
 */
class PdfDoc private constructor(
    private val pfd: ParcelFileDescriptor,
    val file: File
) : Closeable {

    private val renderer = PdfRenderer(pfd)
    private var closed = false

    val pageCount: Int
        get() = renderer.pageCount

    /** Page size in PDF points (1 point = 1/72 inch). */
    fun pageSize(index: Int): FloatArray {
        val page = renderer.openPage(index)
        try {
            return floatArrayOf(page.width.toFloat(), page.height.toFloat())
        } finally {
            page.close()
        }
    }

    /**
     * Renders [index] at [scale] pixels per PDF point.
     * The bitmap comes back on an opaque white background.
     */
    fun render(index: Int, scale: Float): Bitmap {
        val page = renderer.openPage(index)
        try {
            val w = (page.width * scale).toInt().coerceAtLeast(1)
            val h = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } finally {
            page.close()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    companion object {
        fun open(file: File): PdfDoc {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            return PdfDoc(pfd, file)
        }
    }
}
