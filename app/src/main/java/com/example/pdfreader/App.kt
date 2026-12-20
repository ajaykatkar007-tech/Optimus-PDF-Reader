package com.example.pdfreader

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Must run before any PDFBox call: loads the fonts and glyph data
        // that PDFBox-Android ships as assets.
        PDFBoxResourceLoader.init(applicationContext)
    }
}
