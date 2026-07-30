package com.renamekk.convertor

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class ConvertorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // PDFBox-Android loads its CMap/AFM resources from assets; must happen before any COS work.
        PDFBoxResourceLoader.init(applicationContext)
    }
}
