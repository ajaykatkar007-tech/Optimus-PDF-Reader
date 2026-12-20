package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/**
 * Offline OCR with Tesseract4Android (Apache-2.0).
 *
 * The language files live in assets/tessdata and are copied into the app's
 * private storage on first use, because Tesseract can only read them from a
 * real directory named "tessdata".
 */
object Ocr {

    /** English + Marathi. Both files ship in the APK. */
    const val LANGUAGES = "eng+mar"

    private val PACKED = listOf("eng", "mar")

    /** Returns the path Tesseract wants: the PARENT of the tessdata folder. */
    fun prepare(context: Context): String {
        val dir = File(context.filesDir, "tessdata")
        dir.mkdirs()
        for (language in PACKED) {
            val target = File(dir, "$language.traineddata")
            if (target.exists() && target.length() > 0L) continue
            context.assets.open("tessdata/$language.traineddata").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return context.filesDir.absolutePath
    }

    fun recognize(bitmap: Bitmap, dataPath: String, language: String = LANGUAGES): String {
        val api = TessBaseAPI()
        try {
            if (!api.init(dataPath, language)) {
                throw IllegalStateException("Tesseract could not load $language")
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            api.setImage(bitmap)
            return api.getUTF8Text().orEmpty()
        } finally {
            api.recycle()
        }
    }
}
