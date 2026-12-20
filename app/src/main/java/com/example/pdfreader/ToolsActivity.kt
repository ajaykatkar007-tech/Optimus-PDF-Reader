package com.example.pdfreader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

/**
 * The "premium tools" screen: combine, convert to PDF, export, OCR.
 * Everything runs offline and on this device.
 */
class ToolsActivity : AppCompatActivity() {

    private lateinit var progress: ProgressBar
    private lateinit var txtStatus: TextView

    private val io = Executors.newSingleThreadExecutor()

    private data class Result(val message: String, val file: File?)

    private val pickManyPdf =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) combine(uris)
        }

    private val pickManyImages =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) imagesToPdf(uris)
        }

    private val pickTextFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) textToPdf(uri)
        }

    private val pickPdfForImages =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pdfToImages(uri)
        }

    private val pickPdfForText =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pdfToText(uri)
        }

    private val pickScan =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runOcr(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tools)

        progress = findViewById(R.id.progress)
        txtStatus = findViewById(R.id.txtStatus)

        findViewById<Button>(R.id.btnCombine).setOnClickListener {
            pickManyPdf.launch(arrayOf("application/pdf"))
        }
        findViewById<Button>(R.id.btnImagesToPdf).setOnClickListener {
            pickManyImages.launch(arrayOf("image/*"))
        }
        findViewById<Button>(R.id.btnTextToPdf).setOnClickListener {
            pickTextFile.launch(arrayOf("text/plain"))
        }
        findViewById<Button>(R.id.btnPdfToImages).setOnClickListener {
            pickPdfForImages.launch(arrayOf("application/pdf"))
        }
        findViewById<Button>(R.id.btnPdfToText).setOnClickListener {
            pickPdfForText.launch(arrayOf("application/pdf"))
        }
        findViewById<Button>(R.id.btnOcr).setOnClickListener {
            pickScan.launch(arrayOf("application/pdf", "image/*"))
        }

        txtStatus.text = getString(R.string.tools_idle)
    }

    // ------------------------------------------------------------- actions

    private fun combine(uris: List<Uri>) {
        runTask(getString(R.string.working)) {
            val temp = tempDir()
            val sources = uris.mapIndexed { index, uri -> copyIn(uri, temp, index) }
            val target = File(PdfTools.outputDir(this), "combined-${stamp()}.pdf")
            PdfTools.merge(sources, target)
            Result(getString(R.string.done_file, target.absolutePath, sources.size), target)
        }
    }

    private fun imagesToPdf(uris: List<Uri>) {
        runTask(getString(R.string.working)) {
            val temp = tempDir()
            val sources = uris.mapIndexed { index, uri -> copyIn(uri, temp, index) }
            val target = File(PdfTools.outputDir(this), "images-${stamp()}.pdf")
            PdfTools.imagesToPdf(sources, target)
            Result(getString(R.string.done_file, target.absolutePath, sources.size), target)
        }
    }

    private fun textToPdf(uri: Uri) {
        runTask(getString(R.string.working)) {
            val temp = tempDir()
            val source = copyIn(uri, temp, 0)
            val text = source.readText()
            val target = File(PdfTools.outputDir(this), "text-${stamp()}.pdf")
            PdfTools.textToPdf(text, target)
            Result(getString(R.string.done_file, target.absolutePath, 1), target)
        }
    }

    private fun pdfToImages(uri: Uri) {
        runTask(getString(R.string.working)) {
            val temp = tempDir()
            val source = copyIn(uri, temp, 0)
            val outDir = File(PdfTools.outputDir(this), "images-${stamp()}").apply { mkdirs() }
            val files = PdfTools.pdfToImages(source, outDir)
            Result(getString(R.string.done_images, outDir.absolutePath, files.size), null)
        }
    }

    private fun pdfToText(uri: Uri) {
        runTask(getString(R.string.working)) {
            val temp = tempDir()
            val source = copyIn(uri, temp, 0)
            val text = PdfTools.pdfToText(source)
            val target = File(PdfTools.outputDir(this), "text-${stamp()}.txt")
            target.writeText(text)
            Result(getString(R.string.done_text, target.absolutePath, text.length), target)
        }
    }

    private fun runOcr(uri: Uri) {
        runTask(getString(R.string.ocr_running)) {
            val temp = tempDir()
            val source = copyIn(uri, temp, 0)
            val dataPath = Ocr.prepare(this)

            val pages: List<Bitmap> = if (isImage(source)) {
                val bitmap = BitmapFactory.decodeFile(source.absolutePath)
                if (bitmap == null) emptyList() else listOf(bitmap)
            } else {
                val count = PdfTools.pageCount(source)
                (0 until count).mapNotNull { PdfTools.renderPage(source, it) }
            }

            if (pages.isEmpty()) throw IllegalStateException("Nothing to read in that file")

            val builder = StringBuilder()
            for ((index, page) in pages.withIndex()) {
                if (pages.size > 1) builder.append("\n\n--- page ${index + 1} ---\n\n")
                builder.append(Ocr.recognize(page, dataPath))
                page.recycle()
            }

            val target = File(PdfTools.outputDir(this), "ocr-${stamp()}.txt")
            target.writeText(builder.toString())
            Result(getString(R.string.done_text, target.absolutePath, builder.length), target)
        }
    }

    // ------------------------------------------------------------- helpers

    /**
     * Runs [block] on a background thread, shows a spinner, and puts whatever
     * the block returns into the status line.
     */
    private fun runTask(busyLabel: String, block: () -> Result) {
        progress.visibility = View.VISIBLE
        txtStatus.text = busyLabel
        setButtonsEnabled(false)

        io.execute {
            val result = try {
                block()
            } catch (e: Exception) {
                Result(getString(R.string.task_failed, e.message ?: e.toString()), null)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                setButtonsEnabled(true)
                txtStatus.text = result.message
                val file = result.file
                if (file != null && file.exists()) share(file)
            }
        }
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        val ids = listOf(
            R.id.btnCombine, R.id.btnImagesToPdf, R.id.btnTextToPdf,
            R.id.btnPdfToImages, R.id.btnPdfToText, R.id.btnOcr
        )
        for (id in ids) findViewById<Button>(id).isEnabled = enabled
    }

    private fun share(file: File) {
        if (file.isDirectory) return
        val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val mime = when (file.extension.lowercase()) {
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "*/*"
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share_title)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun tempDir(): File = File(cacheDir, "tools").apply { mkdirs() }

    private fun copyIn(uri: Uri, dir: File, index: Int): File {
        val name = displayName(uri) ?: "file-$index"
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, "$index-$safe")
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot read $name")
        input.use { source ->
            target.outputStream().use { sink -> source.copyTo(sink) }
        }
        return target
    }

    private fun displayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return cursor.getString(index)
            }
        }
        return null
    }

    private fun isImage(file: File): Boolean {
        return when (file.extension.lowercase()) {
            "png", "jpg", "jpeg", "webp", "bmp", "gif" -> true
            else -> false
        }
    }

    private fun stamp(): String = System.currentTimeMillis().toString()

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }
}
