package com.example.pdfreader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

class ViewerActivity : AppCompatActivity(), PdfPageView.Listener {

    private lateinit var pageView: PdfPageView
    private lateinit var txtPage: TextView
    private lateinit var txtTitle: TextView
    private lateinit var seekPage: SeekBar
    private lateinit var btnRead: Button
    private lateinit var btnHighlight: Button
    private lateinit var btnPen: Button
    private lateinit var btnText: Button
    private lateinit var btnImage: Button
    private lateinit var btnUndo: Button
    private lateinit var btnSave: Button

    private var doc: PdfDoc? = null
    private var srcFile: File? = null
    private var pageIndex = 0
    private var pageWidthPt = 595f
    private var pageHeightPt = 842f

    private val annotations = mutableListOf<Annotation>()
    private val io = Executors.newSingleThreadExecutor()
    private var pendingImage: Bitmap? = null

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) {
                setTool(PdfPageView.Tool.NONE)
                return@registerForActivityResult
            }
            val bitmap = loadBitmap(uri)
            if (bitmap == null) {
                Toast.makeText(this, R.string.image_failed, Toast.LENGTH_SHORT).show()
                setTool(PdfPageView.Tool.NONE)
                return@registerForActivityResult
            }
            pendingImage = bitmap
            setTool(PdfPageView.Tool.IMAGE)
            Toast.makeText(this, R.string.tap_to_place_image, Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        findViewById<android.widget.ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        pageView = findViewById(R.id.pageView)
        txtPage = findViewById(R.id.txtPage)
        txtTitle = findViewById(R.id.txtTitle)
        seekPage = findViewById(R.id.seekPage)
        btnRead = findViewById(R.id.btnRead)
        btnHighlight = findViewById(R.id.btnHighlight)
        btnPen = findViewById(R.id.btnPen)
        btnText = findViewById(R.id.btnText)
        btnImage = findViewById(R.id.btnImage)
        btnUndo = findViewById(R.id.btnUndo)
        btnSave = findViewById(R.id.btnSave)

        val path = intent.getStringExtra(EXTRA_PATH)
        val file = if (path != null) File(path) else null
        if (file == null || !file.exists()) {
            Toast.makeText(this, getString(R.string.open_failed, path ?: "?"), Toast.LENGTH_LONG).show()
            finish()
            return
        }

        srcFile = file
        txtTitle.text = file.name

        val opened = try {
            PdfDoc.open(file)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.open_failed, e.message ?: e.toString()), Toast.LENGTH_LONG).show()
            null
        }
        if (opened == null) {
            finish()
            return
        }
        doc = opened

        seekPage.max = (opened.pageCount - 1).coerceAtLeast(0)
        seekPage.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && progress != pageIndex) showPage(progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })

        pageView.listener = this
        btnRead.setOnClickListener { setTool(PdfPageView.Tool.NONE) }
        btnHighlight.setOnClickListener { setTool(PdfPageView.Tool.HIGHLIGHT) }
        btnPen.setOnClickListener { setTool(PdfPageView.Tool.INK) }
        btnText.setOnClickListener { setTool(PdfPageView.Tool.TEXT) }
        btnImage.setOnClickListener { pickImage.launch("image/*") }
        btnUndo.setOnClickListener { undo() }
        btnSave.setOnClickListener { saveCopy() }

        updateToolButtons()
        showPage(0)
    }

    // ------------------------------------------------------------- page flow

    private fun showPage(index: Int) {
        val document = doc ?: return
        pageIndex = index.coerceIn(0, document.pageCount - 1)
        txtPage.text = getString(R.string.page_of, pageIndex + 1, document.pageCount)
        seekPage.progress = pageIndex

        val requested = pageIndex
        pageView.setPage(null)
        pageView.currentPage = requested
        pageView.annotations = annotations

        io.execute {
            val rendered = try {
                val size = document.pageSize(requested)
                // ~2 px per point, capped so a huge page cannot exhaust memory.
                val scale = (2200f / size[0]).coerceIn(1f, 3f)
                Triple(document.render(requested, scale), size[0], size[1])
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (pageIndex != requested) return@runOnUiThread
                if (rendered == null) {
                    Toast.makeText(this, R.string.file_missing, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                pageWidthPt = rendered.second
                pageHeightPt = rendered.third
                pageView.setPage(rendered.first, rendered.second, rendered.third)
            }
        }
    }

    override fun onSwipeNext() {
        val document = doc ?: return
        if (pageIndex < document.pageCount - 1) showPage(pageIndex + 1)
    }

    override fun onSwipePrev() {
        if (pageIndex > 0) showPage(pageIndex - 1)
    }

    // ----------------------------------------------------------- annotation

    private fun setTool(tool: PdfPageView.Tool) {
        pageView.tool = tool
        if (tool != PdfPageView.Tool.IMAGE) pendingImage = null
        updateToolButtons()
        when (tool) {
            PdfPageView.Tool.HIGHLIGHT, PdfPageView.Tool.INK ->
                Toast.makeText(this, R.string.tool_hint, Toast.LENGTH_SHORT).show()

            PdfPageView.Tool.TEXT ->
                Toast.makeText(this, R.string.tap_for_text, Toast.LENGTH_SHORT).show()

            else -> Unit
        }
    }

    private fun updateToolButtons() {
        val active = pageView.tool
        btnRead.alpha = if (active == PdfPageView.Tool.NONE) 1f else 0.55f
        btnHighlight.alpha = if (active == PdfPageView.Tool.HIGHLIGHT) 1f else 0.55f
        btnPen.alpha = if (active == PdfPageView.Tool.INK) 1f else 0.55f
        btnText.alpha = if (active == PdfPageView.Tool.TEXT) 1f else 0.55f
        btnImage.alpha = if (active == PdfPageView.Tool.IMAGE) 1f else 0.55f
    }

    override fun onHighlightDrawn(rectView: RectF) {
        val rectPdf = pageView.viewRectToPdf(rectView) ?: return
        if (rectPdf.width() < 1f || rectPdf.height() < 1f) return
        annotations.add(Annotation.Highlight(pageIndex, rectPdf))
        pageView.invalidate()
    }

    override fun onInkDrawn(pointsView: List<PointF>) {
        val pointsPdf = pointsView.map { pageView.viewToPdf(it.x, it.y) }
        if (pointsPdf.size < 2) return
        annotations.add(Annotation.Ink(pageIndex, pointsPdf))
        pageView.invalidate()
    }

    override fun onTextTapped(xView: Float, yView: Float) {
        val point = pageView.viewToPdf(xView, yView)
        val input = EditText(this).apply {
            hint = getString(R.string.text_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        val wrapper = FrameLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.text_dialog_title)
            .setView(wrapper)
            .setPositiveButton(R.string.text_add) { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    annotations.add(Annotation.Text(pageIndex, point.x, point.y, text, TEXT_SIZE_PT))
                    pageView.invalidate()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onImageTapped(xView: Float, yView: Float) {
        val bitmap = pendingImage ?: run {
            pickImage.launch("image/*")
            return
        }
        val point = pageView.viewToPdf(xView, yView)
        val widthPt = pageWidthPt * 0.35f
        val heightPt = widthPt * bitmap.height / bitmap.width
        val rect = RectF(
            point.x,
            (point.y - heightPt).coerceAtLeast(0f),
            (point.x + widthPt).coerceAtMost(pageWidthPt),
            point.y
        )
        annotations.add(Annotation.Picture(pageIndex, rect, bitmap))
        pendingImage = null
        pageView.invalidate()
    }

    private fun undo() {
        if (annotations.isEmpty()) {
            Toast.makeText(this, R.string.undo_empty, Toast.LENGTH_SHORT).show()
            return
        }
        annotations.removeAt(annotations.size - 1)
        pageView.invalidate()
        Toast.makeText(this, R.string.undo_done, Toast.LENGTH_SHORT).show()
    }

    private fun loadBitmap(uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > MAX_IMAGE_PX || bounds.outHeight / sample > MAX_IMAGE_PX) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (e: Exception) {
            null
        }
    }

    // ----------------------------------------------------------------- save

    private fun saveCopy() {
        val source = srcFile ?: return
        if (annotations.isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }

        btnSave.isEnabled = false
        val snapshot = annotations.toList()
        val cache = cacheDir
        io.execute {
            var error: String? = null
            val result = try {
                val dir = getExternalFilesDir(null) ?: filesDir
                val target = File(dir, source.nameWithoutExtension + "-annotated.pdf")
                PdfAnnotator.save(source, target, snapshot, cache)
                target
            } catch (e: Exception) {
                error = e.message ?: e.toString()
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnSave.isEnabled = true
                if (result == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.save_failed, error ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(this, getString(R.string.saved_to, result.absolutePath), Toast.LENGTH_LONG).show()
                    shareFile(result)
                }
            }
        }
    }

    private fun shareFile(file: File) {
        val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_title)))
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
        doc?.close()
        doc = null
    }

    companion object {
        const val EXTRA_PATH = "extra_path"
        private const val TEXT_SIZE_PT = 12f
        private const val MAX_IMAGE_PX = 1600
    }
}
