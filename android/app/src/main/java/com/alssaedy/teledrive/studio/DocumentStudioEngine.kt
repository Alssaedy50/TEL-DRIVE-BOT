package com.alssaedy.teledrive.studio

import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class StudioPageSizeMode {
    ORIGINAL,
    A4_FIT
}

data class StudioImageItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L,
    val rotationDeg: Int = 0,
    val mimeType: String = "image/jpeg"
)

data class StudioPdfItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long = 0L,
    val pageCount: Int = 0
)

data class StudioPdfPageSpec(
    val sourcePageIndex: Int,
    val rotationDeg: Int = 0,
    val selected: Boolean = true
)

object DocumentStudioEngine {

    fun queryFileMeta(context: Context, uri: Uri): Triple<String, Long, String> {
        var name = "document"
        var size = 0L
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
        }
        return Triple(name, size, mime)
    }

    fun inspectImageItem(context: Context, uri: Uri, id: String): StudioImageItem {
        val (name, size, mime) = queryFileMeta(context, uri)
        var w = 0
        var h = 0
        var exifRot = 0
        runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            w = opts.outWidth.coerceAtLeast(0)
            h = opts.outHeight.coerceAtLeast(0)
        }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                val exif = ExifInterface(ins)
                exifRot = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        }
        return StudioImageItem(
            id = id,
            uri = uri,
            name = name,
            width = w,
            height = h,
            sizeBytes = size,
            rotationDeg = exifRot,
            mimeType = mime
        )
    }

    fun inspectPdfItem(context: Context, uri: Uri, id: String): StudioPdfItem {
        val (name, size, _) = queryFileMeta(context, uri)
        val count = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            } ?: 0
        }.getOrDefault(0)
        return StudioPdfItem(id = id, uri = uri, name = name, sizeBytes = size, pageCount = count)
    }

    fun decodeThumbnail(context: Context, uri: Uri, maxSidePx: Int = 360, rotationDeg: Int = 0): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > maxSidePx * 2 || bounds.outHeight / sample > maxSidePx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            if (rotationDeg % 360 == 0) return bmp
            val m = Matrix().apply { postRotate(rotationDeg.toFloat()) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated != bmp) bmp.recycle()
            rotated
        }.getOrNull()
    }

    /**
     * Lossless Image-to-PDF builder using PDFBox-Android:
     * - Raw JPEG bytes are injected directly via JPEGFactory.createFromStream (zero re-encoding!)
     * - PNG/WebP or rotated bitmaps are preserved losslessly via LosslessFactory.createFromImage
     * - ORIGINAL mode matches each page's exact native pixel aspect ratio (no crop, no stretch)
     */
    suspend fun mergeImagesToPdf(
        context: Context,
        images: List<StudioImageItem>,
        outputFile: File,
        pageSizeMode: StudioPageSizeMode = StudioPageSizeMode.ORIGINAL,
        addPageNumbers: Boolean = false,
        watermarkText: String = "",
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        require(images.isNotEmpty()) { "لا توجد صور للدمج" }
        val doc = PDDocument()
        try {
            val total = images.size
            val cleanWatermark = watermarkText.trim()
            images.forEachIndexed { idx, item ->
                onProgress(idx + 1, total)
                val isJpeg = item.mimeType.contains("jpeg", ignoreCase = true) ||
                    item.mimeType.contains("jpg", ignoreCase = true) ||
                    item.name.endsWith(".jpg", ignoreCase = true) ||
                    item.name.endsWith(".jpeg", ignoreCase = true)
                val normalizedRot = ((item.rotationDeg % 360) + 360) % 360

                val pdImage = if (isJpeg && normalizedRot == 0) {
                    // 100% lossless raw JPEG pass-through!
                    context.contentResolver.openInputStream(item.uri)?.use { ins ->
                        JPEGFactory.createFromStream(doc, ins)
                    } ?: error("تعذّر قراءة الصورة: ${item.name}")
                } else {
                    val rawBmp = context.contentResolver.openInputStream(item.uri)?.use { ins ->
                        BitmapFactory.decodeStream(ins)
                    } ?: error("تعذّر فك تشفير الصورة: ${item.name}")
                    val finalBmp = if (normalizedRot != 0) {
                        val m = Matrix().apply { postRotate(normalizedRot.toFloat()) }
                        val rot = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                        if (rot != rawBmp) rawBmp.recycle()
                        rot
                    } else {
                        rawBmp
                    }
                    try {
                        LosslessFactory.createFromImage(doc, finalBmp)
                    } finally {
                        finalBmp.recycle()
                    }
                }

                val imgW = pdImage.width.toFloat().coerceAtLeast(1f)
                val imgH = pdImage.height.toFloat().coerceAtLeast(1f)

                val pageRect: PDRectangle
                val drawX: Float
                val drawY: Float
                val drawW: Float
                val drawH: Float

                if (pageSizeMode == StudioPageSizeMode.A4_FIT) {
                    val isLandscape = imgW > imgH
                    pageRect = if (isLandscape) {
                        PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width)
                    } else {
                        PDRectangle.A4
                    }
                    val margin = 18f
                    val availW = pageRect.width - margin * 2f
                    val availH = pageRect.height - margin * 2f
                    val scale = minOf(availW / imgW, availH / imgH)
                    drawW = imgW * scale
                    drawH = imgH * scale
                    drawX = (pageRect.width - drawW) / 2f
                    drawY = (pageRect.height - drawH) / 2f
                } else {
                    // Native pixel size in PDF points (1px = 1pt, preserving exact aspect ratio & clarity)
                    pageRect = PDRectangle(imgW, imgH)
                    drawX = 0f
                    drawY = 0f
                    drawW = imgW
                    drawH = imgH
                }

                val page = PDPage(pageRect)
                doc.addPage(page)

                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(pdImage, drawX, drawY, drawW, drawH)
                    if (addPageNumbers) {
                        val label = "${idx + 1} / $total"
                        val fontSize = (minOf(pageRect.width, pageRect.height) * 0.022f).coerceIn(10f, 22f)
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA_BOLD, fontSize)
                        cs.setNonStrokingColor(80, 80, 80)
                        cs.newLineAtOffset(pageRect.width / 2f - fontSize * 1.2f, fontSize * 0.9f)
                        cs.showText(label)
                        cs.endText()
                    }
                    if (cleanWatermark.isNotEmpty() && cleanWatermark.all { it.code < 128 }) {
                        val fontSize = (minOf(pageRect.width, pageRect.height) * 0.045f).coerceIn(16f, 48f)
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA_BOLD, fontSize)
                        cs.setNonStrokingColor(150, 150, 150)
                        cs.newLineAtOffset(pageRect.width * 0.12f, pageRect.height * 0.48f)
                        cs.showText(cleanWatermark.take(40))
                        cs.endText()
                    }
                }
            }
            outputFile.parentFile?.mkdirs()
            doc.save(outputFile)
            outputFile
        } finally {
            doc.close()
        }
    }

    /**
     * Lossless ZIP Store archiver (0% re-encoding, byte-identical images).
     */
    suspend fun bundleImagesToZip(
        context: Context,
        images: List<StudioImageItem>,
        outputFile: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        require(images.isNotEmpty()) { "لا توجد ملفات للتجميع" }
        outputFile.parentFile?.mkdirs()
        val used = mutableSetOf<String>()
        ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
            zos.setMethod(ZipOutputStream.STORED)
            images.forEachIndexed { idx, item ->
                onProgress(idx + 1, images.size)
                val rawName = item.name.ifBlank { "image_${idx + 1}.jpg" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val dot = rawName.lastIndexOf('.')
                val base = if (dot > 0) rawName.substring(0, dot) else rawName
                val ext = if (dot > 0) rawName.substring(dot) else ".jpg"
                var candidate = rawName
                var n = 2
                while (!used.add(candidate.lowercase())) {
                    candidate = "${base}_$n$ext"
                    n++
                }
                val tmp = File(context.cacheDir, "zip_entry_${System.nanoTime()}.bin")
                try {
                    val crc = CRC32()
                    var len = 0L
                    context.contentResolver.openInputStream(item.uri)?.use { ins ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = ins.read(buf)
                                if (r <= 0) break
                                crc.update(buf, 0, r)
                                out.write(buf, 0, r)
                                len += r
                            }
                        }
                    } ?: return@forEachIndexed
                    val entry = ZipEntry(candidate).apply {
                        method = ZipEntry.STORED
                        size = len
                        compressedSize = len
                        this.crc = crc.value
                    }
                    zos.putNextEntry(entry)
                    FileInputStream(tmp).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                } finally {
                    tmp.delete()
                }
            }
        }
        outputFile
    }

    /**
     * Full-power lossless PDF merge via PDFBox PDFMergerUtility.
     */
    suspend fun mergePdfs(
        context: Context,
        pdfs: List<StudioPdfItem>,
        outputFile: File
    ): File = withContext(Dispatchers.IO) {
        require(pdfs.size >= 2) { "اختر ملفَي PDF على الأقل للدمج" }
        val merger = PDFMergerUtility()
        merger.destinationFileName = outputFile.absolutePath
        val tempInputs = mutableListOf<File>()
        try {
            pdfs.forEachIndexed { i, item ->
                val tmp = File(context.cacheDir, "merge_in_${i}_${System.nanoTime()}.pdf")
                context.contentResolver.openInputStream(item.uri)?.use { ins ->
                    FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
                } ?: error("تعذّر قراءة الملف: ${item.name}")
                tempInputs.add(tmp)
                merger.addSource(tmp)
            }
            outputFile.parentFile?.mkdirs()
            merger.mergeDocuments(MemoryUsageSetting.setupMixed(24L * 1024L * 1024L))
            outputFile
        } finally {
            tempInputs.forEach { it.delete() }
        }
    }

    /**
     * Lossless PDF Split / Extract / Reorder / Rotate / Delete preserving all vector text & embedded images.
     */
    suspend fun rebuildPdfWithPages(
        context: Context,
        sourcePdfUri: Uri,
        pages: List<StudioPdfPageSpec>,
        outputFile: File
    ): File = withContext(Dispatchers.IO) {
        val selected = pages.filter { it.selected }
        require(selected.isNotEmpty()) { "حدد صفحة واحدة على الأقل" }
        val srcTmp = File(context.cacheDir, "src_edit_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(sourcePdfUri)?.use { ins ->
                FileOutputStream(srcTmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: error("تعذّر فتح ملف PDF")
            PDDocument.load(srcTmp, MemoryUsageSetting.setupMixed(24L * 1024L * 1024L)).use { srcDoc ->
                PDDocument().use { outDoc ->
                    for (spec in selected) {
                        if (spec.sourcePageIndex in 0 until srcDoc.numberOfPages) {
                            val imported = outDoc.importPage(srcDoc.getPage(spec.sourcePageIndex))
                            val newRot = ((imported.rotation + spec.rotationDeg) % 360 + 360) % 360
                            imported.rotation = newRot
                        }
                    }
                    outputFile.parentFile?.mkdirs()
                    outDoc.save(outputFile)
                }
            }
            outputFile
        } finally {
            srcTmp.delete()
        }
    }

    suspend fun extractPdfText(context: Context, pdfUri: Uri): String = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "txt_ext_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(pdfUri)?.use { ins ->
                FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: return@withContext ""
            PDDocument.load(tmp, MemoryUsageSetting.setupMixed(16L * 1024L * 1024L)).use { doc ->
                val stripper = PDFTextStripper()
                stripper.getText(doc).orEmpty().trim()
            }
        } finally {
            tmp.delete()
        }
    }


    suspend fun extractPdfPageText(context: Context, pdfUri: Uri, pageIndex: Int): String = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "txt_page_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(pdfUri)?.use { ins ->
                FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: return@withContext ""
            PDDocument.load(tmp, MemoryUsageSetting.setupMixed(16L * 1024L * 1024L)).use { doc ->
                val pageNum = (pageIndex + 1).coerceIn(1, doc.numberOfPages.coerceAtLeast(1))
                val stripper = PDFTextStripper().apply {
                    startPage = pageNum
                    endPage = pageNum
                }
                stripper.getText(doc).orEmpty().trim()
            }
        } finally {
            tmp.delete()
        }
    }

    data class PdfSearchMatch(
        val pageIndex: Int,
        val matchCount: Int,
        val snippet: String
    )

    private fun normalizeSearchText(input: String): String =
        input.lowercase()
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')

    suspend fun searchPdfPages(context: Context, pdfUri: Uri, query: String): List<PdfSearchMatch> = withContext(Dispatchers.IO) {
        val normQuery = normalizeSearchText(query.trim())
        if (normQuery.isEmpty()) return@withContext emptyList()
        val tmp = File(context.cacheDir, "txt_search_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(pdfUri)?.use { ins ->
                FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: return@withContext emptyList()
            PDDocument.load(tmp, MemoryUsageSetting.setupMixed(16L * 1024L * 1024L)).use { doc ->
                val total = doc.numberOfPages
                val results = ArrayList<PdfSearchMatch>()
                val stripper = PDFTextStripper()
                for (p in 1..total) {
                    stripper.startPage = p
                    stripper.endPage = p
                    val raw = runCatching { stripper.getText(doc).orEmpty() }.getOrDefault("")
                    if (raw.isBlank()) continue
                    val norm = normalizeSearchText(raw)
                    var count = 0
                    var idx = norm.indexOf(normQuery)
                    val firstIdx = idx
                    while (idx >= 0) {
                        count++
                        idx = norm.indexOf(normQuery, idx + normQuery.length)
                    }
                    if (count > 0 && firstIdx >= 0) {
                        val start = (firstIdx - 24).coerceAtLeast(0)
                        val end = (firstIdx + normQuery.length + 42).coerceAtMost(raw.length)
                        val snippet = raw.substring(start, end)
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        results.add(PdfSearchMatch(pageIndex = p - 1, matchCount = count, snippet = snippet))
                    }
                }
                results
            }
        } finally {
            tmp.delete()
        }
    }

    fun getPdfPageCount(context: Context, pdfUri: Uri): Int = runCatching {
        context.contentResolver.openFileDescriptor(pdfUri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { it.pageCount }
        } ?: 0
    }.getOrDefault(0)

    fun renderPdfPageBitmap(
        context: Context,
        pdfUri: Uri,
        pageIndex: Int,
        targetWidthPx: Int = 1080,
        readingMode: Int = 0 // 0=normal, 1=dark, 2=sepia
    ): Bitmap? = runCatching {
        context.contentResolver.openFileDescriptor(pdfUri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return null
                renderer.openPage(pageIndex).use { page ->
                    val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                    val bmpW = (page.width * scale).toInt().coerceIn(64, 2400)
                    val bmpH = (page.height * scale).toInt().coerceIn(64, 3400)
                    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    if (readingMode == 0) return bmp
                    applyReadingFilter(bmp, readingMode)
                }
            }
        }
    }.getOrNull()

    private fun applyReadingFilter(src: Bitmap, mode: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = Paint()
        val matrix = when (mode) {
            1 -> ColorMatrix( // Balanced Rec.709 Hue-Preserving Smart Dark Mode (White -> #121212, Black -> #F2F2F2, H&E hues preserved)
                floatArrayOf(
                     0.505f, -1.258f, -0.127f, 0f, 242f,
                    -0.375f, -0.378f, -0.127f, 0f, 242f,
                    -0.375f, -1.258f,  0.753f, 0f, 242f,
                     0f,      0f,      0f,     1f, 0f
                )
            )
            else -> ColorMatrix( // Warm Sepia Eye-Care Mode
                floatArrayOf(
                    0.96f, 0.04f, 0f, 0f, 0f,
                    0f, 0.90f, 0.02f, 0f, 0f,
                    0f, 0f, 0.76f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(src, 0f, 0f, paint)
        src.recycle()
        return out
    }

    enum class PdfCompressLevel(val labelAr: String, val maxWidthPx: Int, val jpegQuality: Int) {
        LIGHT("خفيف", 1800, 82),
        BALANCED("متوازن", 1350, 65),
        MAXIMUM("أقصى ضغط", 1000, 45)
    }

    suspend fun compressPdf(
        context: Context,
        pdfUri: Uri,
        level: PdfCompressLevel,
        outFile: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        context.contentResolver.openFileDescriptor(pdfUri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total <= 0) error("لا توجد صفحات صالحة في المستند.")
                PDDocument().use { outDoc ->
                    for (i in 0 until total) {
                        onProgress(i + 1, total)
                        renderer.openPage(i).use { page ->
                            val ptW = page.width.toFloat().coerceAtLeast(1f)
                            val ptH = page.height.toFloat().coerceAtLeast(1f)
                            val scale = level.maxWidthPx.toFloat() / ptW
                            val bmpW = (ptW * scale).toInt().coerceIn(300, level.maxWidthPx)
                            val bmpH = (ptH * scale).toInt().coerceIn(300, (level.maxWidthPx * 2.2f).toInt())
                            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val baos = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, level.jpegQuality, baos)
                                val pdPage = PDPage(PDRectangle(ptW, ptH))
                                outDoc.addPage(pdPage)
                                val pdImg = JPEGFactory.createFromStream(outDoc, ByteArrayInputStream(baos.toByteArray()))
                                PDPageContentStream(outDoc, pdPage).use { cs ->
                                    cs.drawImage(pdImg, 0f, 0f, ptW, ptH)
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    outDoc.save(outFile)
                }
            }
        } ?: error("تعذّر فتح ملف PDF للقراءة.")
        outFile
    }

    suspend fun protectPdf(
        context: Context,
        pdfUri: Uri,
        password: String,
        outFile: File
    ): File = withContext(Dispatchers.IO) {
        val pwd = password.trim()
        if (pwd.isEmpty()) error("أدخل كلمة مرور أولاً.")
        val tmp = File(context.cacheDir, "lock_src_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(pdfUri)?.use { ins ->
                FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: error("تعذّر قراءة ملف PDF.")
            PDDocument.load(tmp, MemoryUsageSetting.setupMixed(16L * 1024L * 1024L)).use { doc ->
                val ap = AccessPermission()
                val spp = StandardProtectionPolicy(pwd, pwd, ap)
                spp.encryptionKeyLength = 128
                spp.permissions = ap
                doc.protect(spp)
                doc.save(outFile)
            }
            outFile
        } finally {
            tmp.delete()
        }
    }

    suspend fun unlockPdf(
        context: Context,
        pdfUri: Uri,
        password: String,
        outFile: File
    ): File = withContext(Dispatchers.IO) {
        val pwd = password.trim()
        val tmp = File(context.cacheDir, "unlock_src_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(pdfUri)?.use { ins ->
                FileOutputStream(tmp).use { ins.copyTo(it, 64 * 1024) }
            } ?: error("تعذّر قراءة ملف PDF.")
            PDDocument.load(tmp, pwd, MemoryUsageSetting.setupMixed(16L * 1024L * 1024L)).use { doc ->
                doc.isAllSecurityToBeRemoved = true
                doc.save(outFile)
            }
            outFile
        } finally {
            tmp.delete()
        }
    }

    suspend fun exportPdfPagesToImages(
        context: Context,
        pdfUri: Uri,
        docBaseName: String,
        pageIndices: List<Int>,
        asPng: Boolean,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val cleanBase = docBaseName.removeSuffix(".pdf")
            .replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF]+"), "_")
            .take(28)
            .ifBlank { "Iktifa_Page" }
        var exported = 0
        context.contentResolver.openFileDescriptor(pdfUri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                val targets = if (pageIndices.isEmpty()) (0 until total).toList() else pageIndices.filter { it in 0 until total }
                if (targets.isEmpty()) error("لا توجد صفحات محددة للتصدير.")
                val ext = if (asPng) "png" else "jpg"
                val mime = if (asPng) "image/png" else "image/jpeg"
                val fmt = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val quality = if (asPng) 100 else 92

                targets.forEachIndexed { idx, pIdx ->
                    onProgress(idx + 1, targets.size)
                    renderer.openPage(pIdx).use { page ->
                        val scale = 1600f / page.width.coerceAtLeast(1)
                        val bmpW = (page.width * scale).toInt().coerceIn(400, 2200)
                        val bmpH = (page.height * scale).toInt().coerceIn(400, 3200)
                        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val fileName = "${cleanBase}_p${pIdx + 1}_${System.currentTimeMillis() % 10000}.$ext"
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val cv = ContentValues().apply {
                                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/IktifaExports")
                                    put(MediaStore.Images.Media.IS_PENDING, 1)
                                }
                                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                                if (uri != null) {
                                    context.contentResolver.openOutputStream(uri)?.use { out ->
                                        bmp.compress(fmt, quality, out)
                                    }
                                    cv.clear()
                                    cv.put(MediaStore.Images.Media.IS_PENDING, 0)
                                    context.contentResolver.update(uri, cv, null, null)
                                    exported++
                                }
                            } else {
                                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "IktifaExports")
                                if (!dir.exists()) dir.mkdirs()
                                FileOutputStream(File(dir, fileName)).use { out ->
                                    bmp.compress(fmt, quality, out)
                                }
                                exported++
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        } ?: error("تعذّر فتح ملف PDF للتصدير.")
        exported
    }

}
