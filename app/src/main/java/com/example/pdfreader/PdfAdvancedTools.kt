package com.example.pdfreader

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/**
 * Non-AI document operations used by Optimus PDF Reader.
 * All methods are synchronous: callers must run them on a worker thread.
 * Source files are never overwritten.
 */
object PdfAdvancedTools {

    data class SearchHit(val page: Int, val excerpt: String)

    fun search(source: File, query: String, caseSensitive: Boolean = false): List<SearchHit> {
        require(query.isNotBlank()) { "Enter text to search" }
        PDDocument.load(source).use { document ->
            val stripper = PDFTextStripper()
            stripper.sortByPosition = true
            val hits = ArrayList<SearchHit>()
            for (page in 1..document.numberOfPages) {
                stripper.startPage = page
                stripper.endPage = page
                val text = stripper.getText(document)
                val haystack = if (caseSensitive) text else text.lowercase()
                val needle = if (caseSensitive) query else query.lowercase()
                var from = 0
                while (true) {
                    val index = haystack.indexOf(needle, from)
                    if (index < 0) break
                    val start = (index - 55).coerceAtLeast(0)
                    val end = (index + query.length + 75).coerceAtMost(text.length)
                    hits.add(SearchHit(page, text.substring(start, end).replace('\n', ' ')))
                    from = index + needle.length.coerceAtLeast(1)
                }
            }
            return hits
        }
    }

    fun cropPages(source: File, target: File, pages: Set<Int>, insetPoints: Float) {
        require(insetPoints >= 0f) { "Crop margin cannot be negative" }
        PDDocument.load(source).use { document ->
            require(pages.all { it in 1..document.numberOfPages }) { "Invalid page selection" }
            for (pageNumber in pages) {
                val page = document.getPage(pageNumber - 1)
                val box = page.cropBox
                val horizontal = (box.width - insetPoints * 2).coerceAtLeast(1f)
                val vertical = (box.height - insetPoints * 2).coerceAtLeast(1f)
                page.cropBox = PDRectangle(
                    box.lowerLeftX + insetPoints.coerceAtMost(box.width / 2f - 0.5f),
                    box.lowerLeftY + insetPoints.coerceAtMost(box.height / 2f - 0.5f),
                    horizontal,
                    vertical
                )
            }
            document.save(target)
        }
    }

    /** order contains 1-based source page numbers in the desired output order. */
    fun organizePages(source: File, target: File, order: List<Int>) {
        require(order.isNotEmpty()) { "Select at least one page" }
        PDDocument.load(source).use { input ->
            require(order.all { it in 1..input.numberOfPages }) { "Invalid page order" }
            PDDocument().use { output ->
                for (pageNumber in order) output.importPage(input.getPage(pageNumber - 1))
                output.save(target)
            }
        }
    }

    fun protectWithPassword(source: File, target: File, userPassword: String, ownerPassword: String) {
        require(userPassword.isNotBlank()) { "A user password is required" }
        require(ownerPassword.isNotBlank()) { "An owner password is required" }
        require(userPassword != ownerPassword) { "Choose different user and owner passwords" }
        PDDocument.load(source).use { document ->
            val policy = StandardProtectionPolicy(ownerPassword, userPassword, AccessPermission())
            policy.encryptionKeyLength = 256
            document.protect(policy)
            document.save(target)
        }
    }

    /**
     * Rewrites the document through PDFBox to compact its object structure.
     * PDFBox cannot guarantee a smaller output for every PDF; callers must
     * compare sizes and retain the original when the rewritten file is larger.
     */
    fun rewriteOptimized(source: File, target: File): Pair<Long, Long> {
        PDDocument.load(source).use { document -> document.save(target) }
        return source.length() to target.length()
    }

    fun extractText(source: File): String {
        PDDocument.load(source).use { document -> return PDFTextStripper().getText(document) }
    }
}
