package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The batch operations behind the Tools screen. Every call here is
 * long-running and must run off the main thread.
 */
object PdfTools {

    /** A4 in PDF points. */
    private val A4 = PDRectangle(PDRectangle.A4.width, PDRectangle.A4.height)

    // ------------------------------------------------------------- combine

    fun merge(sources: List<File>, target: File) {
        val merger = PDFMergerUtility()
        for (file in sources) merger.addSource(file)
        merger.destinationFileName = target.absolutePath
        merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
    }

    // ------------------------------------------------------ images -> PDF

    fun imagesToPdf(images: List<File>, target: File) {
        PDDocument().use { doc ->
            for (file in images) {
                val bitmap = decode(file) ?: continue
                val page: PDPage
                val drawWidth: Float
                val drawHeight: Float

                // Fit the picture inside A4 without stretching it.
                val scale = min(A4.width / bitmap.width, A4.height / bitmap.height)
                drawWidth = bitmap.width * scale
                drawHeight = bitmap.height * scale
                page = PDPage(A4)

                val cached = File.createTempFile("img-", ".jpg", target.parentFile)
                try {
                    cached.outputStream().use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    }
                    val image = PDImageXObject.createFromFile(cached.absolutePath, doc)
                    PDPageContentStream(doc, page).use { stream ->
                        stream.drawImage(
                            image,
                            (A4.width - drawWidth) / 2f,
                            (A4.height - drawHeight) / 2f,
                            drawWidth,
                            drawHeight
                        )
                    }
                } finally {
                    cached.delete()
                }
                doc.addPage(page)
                bitmap.recycle()
            }
            if (doc.numberOfPages == 0) throw IllegalStateException("No readable images were selected")
            doc.save(target)
        }
    }

    private fun decode(file: File): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    } catch (e: Exception) {
        null
    }

    // --------------------------------------------------------- text -> PDF

    /**
     * The text is rasterised with Android's own renderer, so Marathi, Hindi and
     * the other Indian scripts keep their correct letter shapes.
     */
    fun textToPdf(text: String, target: File, pxPerPt: Float = 2f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f * pxPerPt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val margin = 40f * pxPerPt
        val lineHeight = paint.textSize * 1.45f
        val usableWidth = A4.width * pxPerPt - 2 * margin
        val usableHeight = A4.height * pxPerPt - 2 * margin
        val linesPerPage = max(1, (usableHeight / lineHeight).toInt())

        val wrapped = ArrayList<String>()
        for (raw in text.replace("\r\n", "\n").split("\n")) {
            if (raw.isEmpty()) {
                wrapped.add("")
                continue
            }
            var line = StringBuilder()
            for (word in raw.split(" ")) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) <= usableWidth) {
                    line = StringBuilder(candidate)
                } else {
                    if (line.isNotEmpty()) wrapped.add(line.toString())
                    line = StringBuilder(word)
                }
            }
            wrapped.add(line.toString())
        }

        PDDocument().use { doc ->
            var index = 0
            while (index < wrapped.size) {
                val pageWidth = ceil(A4.width * pxPerPt).toInt()
                val pageHeight = ceil(A4.height * pxPerPt).toInt()
                val bitmap = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)

                var y = margin - paint.fontMetrics.ascent
                val end = min(index + linesPerPage, wrapped.size)
                for (i in index until end) {
                    canvas.drawText(wrapped[i], margin, y, paint)
                    y += lineHeight
                }

                val cached = File.createTempFile("page-", ".png", target.parentFile)
                try {
                    cached.outputStream().use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    val page = PDPage(A4)
                    val image = PDImageXObject.createFromFile(cached.absolutePath, doc)
                    PDPageContentStream(doc, page).use { stream ->
                        stream.drawImage(image, 0f, 0f, A4.width, A4.height)
                    }
                    doc.addPage(page)
                } finally {
                    cached.delete()
                    bitmap.recycle()
                }

                index = end
            }
            if (doc.numberOfPages == 0) doc.addPage(PDPage(A4))
            doc.save(target)
        }
    }

    // ------------------------------------------------------- PDF -> images

    fun pdfToImages(source: File, outDir: File, scale: Float = 2f): List<File> {
        outDir.mkdirs()
        val written = ArrayList<File>()
        val pfd = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        try {
            for (i in 0 until renderer.pageCount) {
                val page = renderer.openPage(i)
                try {
                    val width = (page.width * scale).toInt().coerceAtLeast(1)
                    val height = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    val file = File(
                        outDir,
                        source.nameWithoutExtension + "-page-" + (i + 1) + ".png"
                    )
                    file.outputStream().use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    bitmap.recycle()
                    written.add(file)
                } finally {
                    page.close()
                }
            }
        } finally {
            renderer.close()
            pfd.close()
        }
        return written
    }

    /** Renders one page at [scale] px per point, for OCR. */
    fun renderPage(source: File, index: Int, scale: Float = 2.5f): Bitmap? {
        val pfd = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        try {
            if (index !in 0 until renderer.pageCount) return null
            val page = renderer.openPage(index)
            try {
                val width = (page.width * scale).toInt().coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bitmap
            } finally {
                page.close()
            }
        } finally {
            renderer.close()
            pfd.close()
        }
    }

    // --------------------------------------------------------- PDF -> text

    fun pdfToText(source: File): String {
        PDDocument.load(source).use { doc ->
            return PDFTextStripper().getText(doc)
        }
    }

    fun pageCount(source: File): Int {
        PDDocument.load(source).use { doc -> return doc.numberOfPages }
    }

    /** Shares one saved file through the app's FileProvider. */
    fun writeText(text: String, target: File) {
        target.writeText(text)
    }

    fun outputDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "output")
        dir.mkdirs()
        return dir
    }
}
