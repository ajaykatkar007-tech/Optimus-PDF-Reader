package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Shows one rendered PDF page and lets the user zoom, pan and draw on it.
 *
 * All drawing happens in VIEW coordinates. The activity converts the result to
 * PDF points with [viewToPdf] before it is stored or saved.
 */
class PdfPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Tool { NONE, HIGHLIGHT, INK, TEXT, IMAGE }

    interface Listener {
        fun onSwipeNext()
        fun onSwipePrev()
        fun onHighlightDrawn(rectView: RectF)
        fun onInkDrawn(pointsView: List<PointF>)
        fun onTextTapped(xView: Float, yView: Float)
        fun onImageTapped(xView: Float, yView: Float)
    }

    var listener: Listener? = null

    var tool: Tool = Tool.NONE
        set(value) {
            field = value
            cancelGesture()
            invalidate()
        }

    var annotations: List<Annotation> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var currentPage: Int = 0

    private var bitmap: Bitmap? = null
    private var pageWidthPt = 1f
    private var pageHeightPt = 1f
    private var minScale = 1f

    private val matrix = Matrix()
    private val bitmapPaint =
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x99FFEB3B.toInt()
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4f
        color = 0xFFE53935.toInt()
    }
    private val storedInkPaint = Paint(inkPaint).apply {
        strokeWidth = 3f
        color = 0xCCE53935.toInt()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }

    private val livePath = Path()
    private val livePoints = mutableListOf<PointF>()
    private var highlightStart: PointF? = null
    private var highlightEnd: PointF? = null
    private var downX = 0f
    private var downY = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                matrix.postScale(factor, factor, detector.focusX, detector.focusY)
                clamp()
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isZoomed()) resetToFit() else zoomTo(2.5f, e.x, e.y)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                // A pinch also fires onScroll; ignore it so the zoom is not doubled.
                if (scaleDetector.isInProgress) return false
                matrix.postTranslate(-distanceX, -distanceY)
                clamp()
                invalidate()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (isZoomed()) return false
                if (abs(velocityX) < 900f || abs(velocityX) < abs(velocityY) * 1.5f) return false
                if (velocityX < 0f) listener?.onSwipeNext() else listener?.onSwipePrev()
                return true
            }
        }
    )

    // ---------------------------------------------------------------- pages

    fun setPage(bmp: Bitmap?, widthPt: Float = 1f, heightPt: Float = 1f) {
        bitmap = bmp
        pageWidthPt = if (widthPt <= 0f) 1f else widthPt
        pageHeightPt = if (heightPt <= 0f) 1f else heightPt
        resetToFit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmap != null) resetToFit()
    }

    private fun resetToFit() {
        val b = bitmap ?: run {
            invalidate()
            return
        }
        if (width == 0 || height == 0) return
        val s = min(width.toFloat() / b.width, height.toFloat() / b.height)
        minScale = s
        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate((width - b.width * s) / 2f, (height - b.height * s) / 2f)
        invalidate()
    }

    /** Fits the whole page inside the view (the default view). */
    fun fitPage() = resetToFit()

    /** Fits the page WIDTH to the view width, so small text becomes readable. */
    fun fitWidth() {
        val b = bitmap ?: return
        if (width == 0) return
        val s = width.toFloat() / b.width
        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate(0f, (height - b.height * s) / 2f)
        clamp()
        invalidate()
    }

    private fun zoomTo(target: Float, focusX: Float, focusY: Float) {
        val current = currentScale()
        if (current <= 0f) return
        val factor = target / current
        matrix.postScale(factor, factor, focusX, focusY)
        clamp()
        invalidate()
    }

    private fun currentScale(): Float {
        val values = FloatArray(9)
        matrix.getValues(values)
        return values[Matrix.MSCALE_X]
    }

    private fun isZoomed(): Boolean = currentScale() > minScale * 1.05f

    /** View pixels per PDF point at the current zoom. */
    private fun viewPerPoint(): Float {
        val b = bitmap ?: return 1f
        return currentScale() * (b.width / pageWidthPt)
    }

    /** Keeps the page on screen: centres it when smaller, clamps panning when larger. */
    private fun clamp() {
        val b = bitmap ?: return
        val values = FloatArray(9)
        matrix.getValues(values)
        val s = values[Matrix.MSCALE_X]
        val w = b.width * s
        val h = b.height * s
        values[Matrix.MTRANS_X] =
            if (w <= width) (width - w) / 2f else values[Matrix.MTRANS_X].coerceIn(width - w, 0f)
        values[Matrix.MTRANS_Y] =
            if (h <= height) (height - h) / 2f else values[Matrix.MTRANS_Y].coerceIn(height - h, 0f)
        matrix.setValues(values)
    }

    // ---------------------------------------------------------- coordinates

    /** View pixel -> PDF point (origin bottom-left). */
    fun viewToPdf(x: Float, y: Float): PointF {
        val b = bitmap ?: return PointF(0f, 0f)
        val inverse = Matrix()
        if (!matrix.invert(inverse)) return PointF(0f, 0f)
        val pts = floatArrayOf(x, y)
        inverse.mapPoints(pts)
        return PointF(
            pts[0] / b.width * pageWidthPt,
            pageHeightPt - (pts[1] / b.height * pageHeightPt)
        )
    }

    /** PDF point (origin bottom-left) -> view pixel. */
    private fun pdfToView(x: Float, y: Float): PointF {
        val b = bitmap ?: return PointF(0f, 0f)
        val pts = floatArrayOf(
            x / pageWidthPt * b.width,
            (pageHeightPt - y) / pageHeightPt * b.height
        )
        matrix.mapPoints(pts)
        return PointF(pts[0], pts[1])
    }

    /** Normalised rectangle in PDF points, or null when no page is loaded. */
    fun viewRectToPdf(rect: RectF): RectF? {
        if (bitmap == null) return null
        val a = viewToPdf(rect.left, rect.top)
        val b = viewToPdf(rect.right, rect.bottom)
        return RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    // ------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(0x22, 0x22, 0x22))
        val b = bitmap ?: return
        canvas.drawBitmap(b, matrix, bitmapPaint)
        drawStoredAnnotations(canvas)
        drawLiveGesture(canvas)
    }

    private fun drawStoredAnnotations(canvas: Canvas) {
        val scale = viewPerPoint()
        for (annotation in annotations) {
            if (annotation.page != currentPage) continue
            when (annotation) {
                is Annotation.Highlight -> {
                    val topLeft = pdfToView(annotation.rect.left, annotation.rect.top)
                    val bottomRight = pdfToView(annotation.rect.right, annotation.rect.bottom)
                    canvas.drawRect(
                        min(topLeft.x, bottomRight.x),
                        min(topLeft.y, bottomRight.y),
                        max(topLeft.x, bottomRight.x),
                        max(topLeft.y, bottomRight.y),
                        highlightPaint
                    )
                }

                is Annotation.Ink -> {
                    if (annotation.points.size < 2) continue
                    val path = Path()
                    val first = pdfToView(annotation.points[0].x, annotation.points[0].y)
                    path.moveTo(first.x, first.y)
                    for (i in 1 until annotation.points.size) {
                        val q = pdfToView(annotation.points[i].x, annotation.points[i].y)
                        path.lineTo(q.x, q.y)
                    }
                    canvas.drawPath(path, storedInkPaint)
                }

                is Annotation.Text -> {
                    val topLeft = pdfToView(annotation.x, annotation.y)
                    textPaint.textSize = annotation.sizePt * scale
                    val lineHeight = textPaint.textSize * 1.2f
                    var baseline = topLeft.y + annotation.sizePt * scale * 0.8f
                    for (line in annotation.text.split("\n")) {
                        canvas.drawText(line, topLeft.x, baseline, textPaint)
                        baseline += lineHeight
                    }
                }

                is Annotation.Picture -> {
                    val topLeft = pdfToView(annotation.rect.left, annotation.rect.top)
                    val bottomRight = pdfToView(annotation.rect.right, annotation.rect.bottom)
                    canvas.drawBitmap(
                        annotation.bitmap,
                        null,
                        RectF(
                            min(topLeft.x, bottomRight.x),
                            min(topLeft.y, bottomRight.y),
                            max(topLeft.x, bottomRight.x),
                            max(topLeft.y, bottomRight.y)
                        ),
                        bitmapPaint
                    )
                }
            }
        }
    }

    private fun drawLiveGesture(canvas: Canvas) {
        val start = highlightStart
        val end = highlightEnd
        if (tool == Tool.HIGHLIGHT && start != null && end != null) {
            canvas.drawRect(
                min(start.x, end.x),
                min(start.y, end.y),
                max(start.x, end.x),
                max(start.y, end.y),
                highlightPaint
            )
        }
        if (tool == Tool.INK && livePoints.size > 1) {
            canvas.drawPath(livePath, inkPaint)
        }
    }

    // --------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (tool != Tool.NONE) return handleToolTouch(event)

        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    private fun handleToolTouch(event: MotionEvent): Boolean {
        when (tool) {
            Tool.TEXT, Tool.IMAGE -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                    }

                    MotionEvent.ACTION_UP -> {
                        if (abs(event.x - downX) < 18f && abs(event.y - downY) < 18f) {
                            if (tool == Tool.TEXT) {
                                listener?.onTextTapped(event.x, event.y)
                            } else {
                                listener?.onImageTapped(event.x, event.y)
                            }
                        }
                    }
                }
                return true
            }

            else -> Unit
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (tool == Tool.HIGHLIGHT) {
                    highlightStart = PointF(event.x, event.y)
                    highlightEnd = PointF(event.x, event.y)
                } else {
                    livePoints.clear()
                    livePath.reset()
                    livePoints.add(PointF(event.x, event.y))
                    livePath.moveTo(event.x, event.y)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (tool == Tool.HIGHLIGHT) {
                    highlightEnd = PointF(event.x, event.y)
                } else {
                    livePoints.add(PointF(event.x, event.y))
                    livePath.lineTo(event.x, event.y)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (tool == Tool.HIGHLIGHT) {
                    val start = highlightStart
                    val end = highlightEnd
                    highlightStart = null
                    highlightEnd = null
                    if (start != null && end != null &&
                        abs(end.x - start.x) > 12f && abs(end.y - start.y) > 12f
                    ) {
                        listener?.onHighlightDrawn(
                            RectF(
                                min(start.x, end.x),
                                min(start.y, end.y),
                                max(start.x, end.x),
                                max(start.y, end.y)
                            )
                        )
                    }
                } else {
                    val points = livePoints.toList()
                    livePoints.clear()
                    livePath.reset()
                    if (points.size >= 2) listener?.onInkDrawn(points)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelGesture()
                return true
            }
        }
        return true
    }

    private fun cancelGesture() {
        highlightStart = null
        highlightEnd = null
        livePoints.clear()
        livePath.reset()
    }
}
