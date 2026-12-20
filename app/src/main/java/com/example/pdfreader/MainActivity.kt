package com.example.pdfreader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var listRecent: ListView
    private lateinit var txtEmpty: TextView
    private lateinit var adapter: ArrayAdapter<String>

    private val recent = mutableListOf<File>()

    private val pickPdf =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) importAndOpen(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        listRecent = findViewById(R.id.listRecent)
        txtEmpty = findViewById(R.id.txtEmpty)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        listRecent.adapter = adapter

        findViewById<Button>(R.id.btnOpen).setOnClickListener {
            pickPdf.launch(arrayOf("application/pdf"))
        }

        findViewById<Button>(R.id.btnTools).setOnClickListener {
            startActivity(Intent(this, ToolsActivity::class.java))
        }

        listRecent.setOnItemClickListener { _, _, position, _ ->
            val file = recent.getOrNull(position) ?: return@setOnItemClickListener
            if (file.exists()) {
                openViewer(file)
            } else {
                Toast.makeText(this, R.string.file_missing, Toast.LENGTH_SHORT).show()
                loadRecent()
            }
        }

        // Opened from another app via "Open with".
        val shared = intent?.data
        if (shared != null) importAndOpen(shared)

        loadRecent()
    }

    override fun onResume() {
        super.onResume()
        loadRecent()
    }

    private fun prefs() = getSharedPreferences("recent", MODE_PRIVATE)

    private fun loadRecent() {
        val saved = prefs().getString(KEY_PATHS, "").orEmpty()
        recent.clear()
        for (path in saved.split("\n")) {
            if (path.isBlank()) continue
            val file = File(path)
            if (file.exists()) recent.add(file)
        }

        adapter.clear()
        adapter.addAll(recent.map { it.name })
        adapter.notifyDataSetChanged()
        txtEmpty.visibility = if (recent.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun addRecent(file: File) {
        val saved = prefs().getString(KEY_PATHS, "").orEmpty()
        val paths = saved.split("\n").filter { it.isNotBlank() }.toMutableList()
        paths.remove(file.absolutePath)
        paths.add(0, file.absolutePath)
        while (paths.size > MAX_RECENT) paths.removeAt(paths.size - 1)
        prefs().edit().putString(KEY_PATHS, paths.joinToString("\n")).apply()
        loadRecent()
    }

    private fun importAndOpen(uri: Uri) {
        try {
            val rawName = displayName(uri) ?: "document-${System.currentTimeMillis()}.pdf"
            val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dir = File(filesDir, "recent").apply { mkdirs() }
            val dest = File(dir, safeName)

            val input = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("The selected file could not be read")
            input.use { source ->
                dest.outputStream().use { target -> source.copyTo(target) }
            }

            addRecent(dest)
            openViewer(dest)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.open_failed, e.message ?: e.toString()), Toast.LENGTH_LONG).show()
        }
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

    private fun openViewer(file: File) {
        startActivity(
            Intent(this, ViewerActivity::class.java)
                .putExtra(ViewerActivity.EXTRA_PATH, file.absolutePath)
        )
    }

    companion object {
        private const val KEY_PATHS = "paths"
        private const val MAX_RECENT = 20
    }
}
