package com.example.pdfreader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.RectF as ARectF
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/**
 * Writes the in-memory annotations into a COPY of the source PDF.
 * The original file is never modified.
 *
 * Highlight and ink become real PDF markup annotations. Text and images are
 * drawn into the page content stream, because that is the only way to get text
 * in Indian scripts to render correctly (PDF has no text shaping of its own).
 */
object PdfAnnotator {

    /** Pixels per PDF point used when rasterising text. 4 = 288 dpi. */
    private const val TEXT_RASTER = 4f

    /** PDFBox-Android ships no PDAnnotationInk class, so the subtype is set by hand. */
    private const val SUB_TYPE_INK = "Ink"

    fun save(source: File, target: File, annotations: List<Annotation>, cacheDir: File) {
        PDDocument.load(source).use { doc ->
            writeMarkup(doc, annotations)
            writeContent(doc, annotations, cacheDir)
            doc.save(target)
        }
    }

    // ------------------------------------------------------- markup layer

    private fun writeMarkup(doc: PDDocument, annotations: List<Annotation>) {
        for (annotation in annotations) {
            if (annotation.page !in 0 until doc.numberOfPages) continue
            val page = doc.getPage(annotation.page)
            when (annotation) {
                is Annotation.Highlight -> page.annotations.add(highlight(annotation.rect))
                is Annotation.Ink -> page.annotations.add(ink(annotation.points))
                else -> Unit
            }
        }
    }

    private fun highlight(rect: ARectF): PDAnnotationTextMarkup {
        val a = PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT)
        a.rectangle = PDRectangle(rect.left, rect.bottom, rect.width(), rect.height())
        // Quad points: upper-left, upper-right, lower-left, lower-right.
        // Without them many viewers draw nothing for a text markup annotation.
        a.quadPoints = floatArrayOf(
            rect.left, rect.top,
            rect.right, rect.top,
            rect.left, rect.bottom,
            rect.right, rect.bottom
        )
        a.color = PDColor(floatArrayOf(1f, 0.92f, 0.23f), PDDeviceRGB.INSTANCE)
        a.contents = "Highlight"
        return a
    }

    private fun ink(points: List<android.graphics.PointF>): PDAnnotationMarkup {
        val a = PDAnnotationMarkup()
        a.cosObject.setItem(COSName.SUBTYPE, COSName.getPDFName(SUB_TYPE_INK))
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        a.rectangle = PDRectangle(
            minX,
            minY,
            (maxX - minX).coerceAtLeast(1f),
            (maxY - minY).coerceAtLeast(1f)
        )

        val stroke = FloatArray(points.size * 2)
        for (i in points.indices) {
            stroke[i * 2] = points[i].x
            stroke[i * 2 + 1] = points[i].y
        }
        val strokes = arrayOf(stroke)
        a.inkList = strokes
        a.color = PDColor(floatArrayOf(0.85f, 0.15f, 0.15f), PDDeviceRGB.INSTANCE)
        a.contents = "Ink"
        return a
    }

    // ------------------------------------------------------ content layer

    private fun writeContent(doc: PDDocument, annotations: List<Annotation>, cacheDir: File) {
        val perPage = annotations
            .filter { it is Annotation.Text || it is Annotation.Picture }
            .groupBy { it.page }

        for ((pageIndex, items) in perPage) {
            if (pageIndex !in 0 until doc.numberOfPages) continue
            val page = doc.getPage(pageIndex)
            PDPageContentStream(
                doc,
                page,
                PDPageContentStream.AppendMode.APPEND,
                true,
                true
            ).use { stream ->
                for (item in items) {
                    when (item) {
                        is Annotation.Text -> drawText(doc, stream, item, cacheDir)
                        is Annotation.Picture -> drawPicture(doc, stream, item, cacheDir)
                        else -> Unit
                    }
                }
            }
        }
    }

    private fun drawText(
        doc: PDDocument,
        stream: PDPageContentStream,
        text: Annotation.Text,
        cacheDir: File
    ) {
        val bitmap = rasteriseText(text.text, text.sizePt, TEXT_RASTER)
        val widthPt = bitmap.width / TEXT_RASTER
        val heightPt = bitmap.height / TEXT_RASTER
        val image = imageFrom(doc, bitmap, cacheDir)
        // (x, y) is the top-left corner, PDF draws from the bottom-left.
        stream.drawImage(image, text.x, text.y - heightPt, widthPt, heightPt)
    }

    private fun drawPicture(
        doc: PDDocument,
        stream: PDPageContentStream,
        picture: Annotation.Picture,
        cacheDir: File
    ) {
        val rect = picture.rect
        val image = imageFrom(doc, picture.bitmap, cacheDir)
        stream.drawImage(image, rect.left, rect.bottom, rect.width(), rect.height())
    }

    /** PDFBox-Android reads images from a file, so the bitmap is parked in cache first. */
    private fun imageFrom(doc: PDDocument, bitmap: Bitmap, cacheDir: File): PDImageXObject {
        cacheDir.mkdirs()
        val temp = File.createTempFile("annot-", ".png", cacheDir)
        try {
            temp.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            return PDImageXObject.createFromFile(temp.absolutePath, doc)
        } finally {
            temp.delete()
        }
    }

    /**
     * Draws the text with Android's own renderer. This is what makes
     * Devanagari/Tamil/Bengali come out with correct conjuncts and matras.
     */
    private fun rasteriseText(text: String, sizePt: Float, pxPerPt: Float): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = sizePt * pxPerPt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val lines = text.split("\n")
        val metrics = paint.fontMetrics
        val lineHeight = (metrics.descent - metrics.ascent) * 1.2f

        var width = 1f
        for (line in lines) width = max(width, paint.measureText(line))

        val w = ceil(width).toInt() + 4
        val h = ceil(lineHeight * lines.size).toInt() + 4
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

        val canvas = Canvas(bitmap)
        var baseline = -metrics.ascent + 2f
        for (line in lines) {
            canvas.drawText(line, 2f, baseline, paint)
            baseline += lineHeight
        }
        return bitmap
    }
}
