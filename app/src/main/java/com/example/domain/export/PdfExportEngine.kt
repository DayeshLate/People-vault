package com.example.domain.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.local.PersonDocumentEntity
import com.example.data.local.PersonWithDocuments
import com.example.data.storage.MediaStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

class PdfExportEngine(
    private val context: Context,
    private val mediaStorage: MediaStorageManager,
) {
    companion object {
        const val PAGE_WIDTH = 595 // A4 in 72dpi points
        const val PAGE_HEIGHT = 842
        private const val MARGIN = 40f
        private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN * 2)
    }

    suspend fun exportSelectionToUri(
        records: List<PersonWithDocuments>,
        selections: Map<Long, PersonSelectionConfig>,
        destinationUri: Uri,
    ): Boolean = withContext(Dispatchers.IO) {
        val pdfDocument = buildPdfDocument(records, selections)
        try {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                pdfDocument.writeTo(out)
                true
            } ?: false
        } finally {
            pdfDocument.close()
        }
    }

    suspend fun exportSelectionToFile(
        records: List<PersonWithDocuments>,
        selections: Map<Long, PersonSelectionConfig>,
        targetFile: File,
    ): Int = withContext(Dispatchers.IO) {
        val pdfDocument = buildPdfDocument(records, selections)
        try {
            FileOutputStream(targetFile).use { out ->
                pdfDocument.writeTo(out)
            }
            pdfDocument.pages.size
        } finally {
            pdfDocument.close()
        }
    }

    suspend fun exportTextOnlyDirectoryToUri(
        records: List<PersonWithDocuments>,
        includeLandRefs: Boolean,
        destinationUri: Uri,
    ): Boolean = withContext(Dispatchers.IO) {
        val pdfDocument = buildTextOnlyDirectoryPdf(records, includeLandRefs)
        try {
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                pdfDocument.writeTo(out)
                true
            } ?: false
        } finally {
            pdfDocument.close()
        }
    }

    suspend fun exportTextOnlyDirectoryToFile(
        records: List<PersonWithDocuments>,
        includeLandRefs: Boolean,
        targetFile: File,
    ): Int = withContext(Dispatchers.IO) {
        val pdfDocument = buildTextOnlyDirectoryPdf(records, includeLandRefs)
        try {
            FileOutputStream(targetFile).use { out ->
                pdfDocument.writeTo(out)
            }
            pdfDocument.pages.size
        } finally {
            pdfDocument.close()
        }
    }

    fun buildTextOnlyDirectoryPdf(
        records: List<PersonWithDocuments>,
        includeLandRefs: Boolean = true,
    ): PdfDocument {
        val document = PdfDocument()
        val pageMargin = 32f
        val contentW = PAGE_WIDTH - (pageMargin * 2)
        val footerTop = PAGE_HEIGHT - 34f
        val generatedStamp = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date())

        val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F5C4D")
        }
        val headerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val headerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D6F2EA")
            textSize = 9.5f
        }
        val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F7F9F8")
        }
        val cardAltFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFFFF")
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CED9D5")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F5C4D")
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val phonePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#18211E")
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#24302C")
            textSize = 10f
        }
        val monoPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#18211E")
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
        }
        val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#546460")
            textSize = 9.5f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5C6B67")
            textSize = 9f
        }

        if (records.isEmpty()) {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
            val page = document.startPage(pageInfo)
            page.canvas.drawText("No persons selected.", pageMargin, 80f, bodyPaint)
            document.finishPage(page)
            return document
        }

        var pageNum = 1
        var currentPage = document.startPage(
            PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
        )
        var canvas = currentPage.canvas

        fun drawBanner(isFirstPage: Boolean): Float {
            return if (isFirstPage) {
                canvas.drawRoundRect(
                    RectF(pageMargin, pageMargin, PAGE_WIDTH - pageMargin, pageMargin + 54f),
                    8f,
                    8f,
                    headerBgPaint,
                )
                canvas.drawText(
                    "RecordVault — People Directory (Text & Numeric)",
                    pageMargin + 14f,
                    pageMargin + 23f,
                    headerTitlePaint,
                )
                canvas.drawText(
                    "Selected Persons: ${records.size}  •  Generated: $generatedStamp  •  Images & Files Excluded",
                    pageMargin + 14f,
                    pageMargin + 41f,
                    headerSubPaint,
                )
                pageMargin + 68f
            } else {
                canvas.drawText(
                    "RecordVault — People Directory (continued)",
                    pageMargin,
                    pageMargin + 14f,
                    namePaint,
                )
                canvas.drawLine(
                    pageMargin,
                    pageMargin + 22f,
                    PAGE_WIDTH - pageMargin,
                    pageMargin + 22f,
                    borderPaint,
                )
                pageMargin + 32f
            }
        }

        fun drawFooter(pageNumber: Int) {
            canvas.drawLine(pageMargin, footerTop - 8f, PAGE_WIDTH - pageMargin, footerTop - 8f, borderPaint)
            canvas.drawText("RecordVault Text & Numeric Summary", pageMargin, footerTop + 6f, footerPaint)
            val pageLabel = "Page $pageNumber"
            val labelWidth = footerPaint.measureText(pageLabel)
            canvas.drawText(pageLabel, PAGE_WIDTH - pageMargin - labelWidth, footerTop + 6f, footerPaint)
        }

        var currentY = drawBanner(isFirstPage = true)
        val innerPad = 10f
        val textWidth = (contentW - innerPad * 2).toInt()

        records.forEachIndexed { idx, record ->
            val p = record.person
            val phoneText = "Phone: ${p.phoneNumber.ifBlank { "—" }}"
            val phoneW = phonePaint.measureText(phoneText)
            val nameMaxW = (textWidth - phoneW - 14f).toInt().coerceAtLeast(140)
            val nameLayout = buildStaticLayout("${idx + 1}. ${p.name}", namePaint, nameMaxW)

            val locationLine = "District: ${p.district.ifBlank { "—" }}   •   Taluka: ${p.taluka.ifBlank { "—" }}   •   Village: ${p.village.ifBlank { "—" }}"
            val locationLayout = buildStaticLayout(locationLine, bodyPaint, textWidth)

            val bankLine = "Bank No: ${p.bankAccountNumber.ifBlank { "—" }}   •   Aadhaar No: ${p.aadhaarNumber.ifBlank { "—" }}"
            val bankLayout = buildStaticLayout(bankLine, monoPaint, textWidth)

            val refsText = if (includeLandRefs) {
                val landRefs = record.documents
                    .filter { it.isLandRecord || it.referenceNumber.isNotBlank() }
                    .mapNotNull { doc ->
                        val ref = doc.referenceNumber.trim()
                        when {
                            doc.isSatbara712 && ref.isNotBlank() -> "7/12: $ref"
                            doc.isKhate8A && ref.isNotBlank() -> "8A: $ref"
                            ref.isNotBlank() -> "${doc.docCategory}: $ref"
                            doc.isSatbara712 -> "7/12: ${doc.title}"
                            doc.isKhate8A -> "8A: ${doc.title}"
                            else -> null
                        }
                    }
                    .distinct()
                if (landRefs.isNotEmpty()) {
                    "Land Refs: ${landRefs.joinToString(", ")}"
                } else {
                    ""
                }
            } else {
                ""
            }
            val refsLayout = if (refsText.isNotEmpty()) {
                buildStaticLayout(refsText, mutedPaint, textWidth)
            } else {
                null
            }

            val topRowHeight = maxOf(nameLayout.height, 14)
            val cardHeight = innerPad +
                topRowHeight +
                6f + locationLayout.height +
                4f + bankLayout.height +
                (if (refsLayout != null) 4f + refsLayout.height else 0f) +
                innerPad

            if (currentY + cardHeight > footerTop - 16f) {
                drawFooter(pageNum)
                document.finishPage(currentPage)
                pageNum++
                currentPage = document.startPage(
                    PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNum).create()
                )
                canvas = currentPage.canvas
                currentY = drawBanner(isFirstPage = false)
            }

            val cardRect = RectF(pageMargin, currentY, PAGE_WIDTH - pageMargin, currentY + cardHeight)
            canvas.drawRoundRect(
                cardRect,
                6f,
                6f,
                if (idx % 2 == 0) cardFillPaint else cardAltFillPaint,
            )
            canvas.drawRoundRect(cardRect, 6f, 6f, borderPaint)

            var y = currentY + innerPad
            canvas.save()
            canvas.translate(pageMargin + innerPad, y)
            nameLayout.draw(canvas)
            canvas.restore()

            canvas.drawText(
                phoneText,
                PAGE_WIDTH - pageMargin - innerPad - phoneW,
                y + 11f,
                phonePaint,
            )
            y += topRowHeight + 6f

            canvas.save()
            canvas.translate(pageMargin + innerPad, y)
            locationLayout.draw(canvas)
            canvas.restore()
            y += locationLayout.height + 4f

            canvas.save()
            canvas.translate(pageMargin + innerPad, y)
            bankLayout.draw(canvas)
            canvas.restore()
            y += bankLayout.height

            if (refsLayout != null) {
                y += 4f
                canvas.save()
                canvas.translate(pageMargin + innerPad, y)
                refsLayout.draw(canvas)
                canvas.restore()
            }

            currentY += cardHeight + 8f
        }

        drawFooter(pageNum)
        document.finishPage(currentPage)
        return document
    }

    private fun buildStaticLayout(text: CharSequence, paint: TextPaint, width: Int): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .build()
    }

    fun buildPdfDocument(
        records: List<PersonWithDocuments>,
        selections: Map<Long, PersonSelectionConfig>,
        isCancelled: () -> Boolean = { false },
    ): PdfDocument {
        val document = PdfDocument()
        var pageNumber = 1

        val activeRecords = records.filter { record ->
            val cfg = selections[record.person.id] ?: PersonSelectionConfig.selectAllFor(record)
            cfg.hasAnySelected(record)
        }

        if (activeRecords.isEmpty()) {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val page = document.startPage(pageInfo)
            val paint = Paint().apply {
                color = Color.DKGRAY
                textSize = 14f
            }
            page.canvas.drawText("No records selected.", MARGIN, 80f, paint)
            document.finishPage(page)
            return document
        }

        for (record in activeRecords) {
            if (isCancelled()) break
            val cfg = selections[record.person.id] ?: PersonSelectionConfig.selectAllFor(record)

            val showSummaryPage = cfg.includeDetails ||
                (cfg.includePhoto && !record.person.photoPath.isNullOrBlank())

            if (showSummaryPage) {
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber++).create()
                val page = document.startPage(pageInfo)
                drawPersonSummaryPage(page.canvas, record, cfg)
                document.finishPage(page)
            }

            // Render full-page Profile Photo when selected (alongside Passbook and Aadhaar Card)
            if (cfg.includePhoto && !record.person.photoPath.isNullOrBlank()) {
                val photoFile = mediaStorage.resolveSafeFile(record.person.photoPath)
                if (photoFile != null) {
                    pageNumber = appendAttachmentFilePages(
                        targetDocument = document,
                        startPageNumber = pageNumber,
                        personName = record.person.name,
                        docTitle = "Profile Photo",
                        file = photoFile,
                        isCancelled = isCancelled,
                    )
                }
            }

            // Render Bank Passbook (image or PDF)
            if (cfg.includePassbook && !record.person.passbookPath.isNullOrBlank()) {
                val passbookFile = mediaStorage.resolveSafeFile(record.person.passbookPath)
                if (passbookFile != null) {
                    pageNumber = appendAttachmentFilePages(
                        targetDocument = document,
                        startPageNumber = pageNumber,
                        personName = record.person.name,
                        docTitle = "Bank Passbook",
                        file = passbookFile,
                        isCancelled = isCancelled,
                    )
                }
            }

            // Render Aadhaar Card (image or PDF)
            if (cfg.includeAadhaar && !record.person.aadhaarPath.isNullOrBlank()) {
                val aadhaarFile = mediaStorage.resolveSafeFile(record.person.aadhaarPath)
                if (aadhaarFile != null) {
                    pageNumber = appendAttachmentFilePages(
                        targetDocument = document,
                        startPageNumber = pageNumber,
                        personName = record.person.name,
                        docTitle = "Aadhaar Card",
                        file = aadhaarFile,
                        isCancelled = isCancelled,
                    )
                }
            }

            // Render selected attached documents
            val selectedDocs = record.documents.filter { it.id in cfg.selectedDocumentIds }
            for (doc in selectedDocs) {
                if (isCancelled()) break
                val docFile = mediaStorage.resolveSafeFile(doc.filePath) ?: continue
                pageNumber = appendAttachmentFilePages(
                    targetDocument = document,
                    startPageNumber = pageNumber,
                    personName = record.person.name,
                    docTitle = doc.title,
                    file = docFile,
                    isPdfOverride = doc.isPdf,
                    isCancelled = isCancelled,
                )
            }
        }

        return document
    }

    private fun drawPersonSummaryPage(
        canvas: Canvas,
        record: PersonWithDocuments,
        cfg: PersonSelectionConfig,
    ) {
        val person = record.person
        val tealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F5C4D")
        }
        val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D6F2EA")
            textSize = 10f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5C6B67")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#18211E")
            textSize = 13f
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#18211E")
            textSize = 13f
            typeface = Typeface.MONOSPACE
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D4DDD9")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F7F9F8")
            style = Paint.Style.FILL
        }

        // Top banner
        canvas.drawRoundRect(
            RectF(MARGIN, MARGIN, PAGE_WIDTH - MARGIN, MARGIN + 64f),
            10f,
            10f,
            tealPaint,
        )
        canvas.drawText(person.name, MARGIN + 16f, MARGIN + 30f, headerTextPaint)
        val dateText = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
            .format(Date(person.updatedAt))
        canvas.drawText("RecordVault Dossier  •  Updated $dateText", MARGIN + 16f, MARGIN + 48f, subHeaderPaint)

        var currentY = MARGIN + 84f

        // Profile photo box on right if enabled
        val photoBoxSize = 120f
        val hasPhoto = cfg.includePhoto && !person.photoPath.isNullOrBlank()
        val photoFile = if (hasPhoto) mediaStorage.resolveSafeFile(person.photoPath) else null
        val textColRight = if (photoFile != null) PAGE_WIDTH - MARGIN - photoBoxSize - 16f else PAGE_WIDTH - MARGIN

        if (photoFile != null) {
            val photoRect = RectF(
                PAGE_WIDTH - MARGIN - photoBoxSize,
                currentY,
                PAGE_WIDTH - MARGIN,
                currentY + photoBoxSize,
            )
            drawBitmapFitted(canvas, photoFile, photoRect)
            canvas.drawRoundRect(photoRect, 8f, 8f, borderPaint)
        }

        if (cfg.includeDetails) {
            // Identity & Contact card
            val cardRect = RectF(MARGIN, currentY, textColRight, currentY + 120f)
            canvas.drawRoundRect(cardRect, 8f, 8f, cardFillPaint)
            canvas.drawRoundRect(cardRect, 8f, 8f, borderPaint)

            canvas.drawText("FULL NAME", MARGIN + 14f, currentY + 22f, labelPaint)
            canvas.drawText(person.name, MARGIN + 14f, currentY + 40f, valuePaint)

            canvas.drawText("PHONE NUMBER", MARGIN + 14f, currentY + 68f, labelPaint)
            canvas.drawText(person.phoneNumber.ifBlank { "—" }, MARGIN + 14f, currentY + 86f, monoPaint)

            currentY += 138f

            // Location section
            val locRect = RectF(MARGIN, currentY, PAGE_WIDTH - MARGIN, currentY + 86f)
            canvas.drawRoundRect(locRect, 8f, 8f, cardFillPaint)
            canvas.drawRoundRect(locRect, 8f, 8f, borderPaint)

            val colWidth = CONTENT_WIDTH / 3f
            canvas.drawText("DISTRICT", MARGIN + 14f, currentY + 24f, labelPaint)
            canvas.drawText(person.district.ifBlank { "—" }, MARGIN + 14f, currentY + 44f, valuePaint)

            canvas.drawText("TALUKA", MARGIN + colWidth + 8f, currentY + 24f, labelPaint)
            canvas.drawText(person.taluka.ifBlank { "—" }, MARGIN + colWidth + 8f, currentY + 44f, valuePaint)

            canvas.drawText("VILLAGE", MARGIN + colWidth * 2f + 4f, currentY + 24f, labelPaint)
            canvas.drawText(person.village.ifBlank { "—" }, MARGIN + colWidth * 2f + 4f, currentY + 44f, valuePaint)

            currentY += 104f

            // Banking & Aadhaar section
            val bankRect = RectF(MARGIN, currentY, PAGE_WIDTH - MARGIN, currentY + 76f)
            canvas.drawRoundRect(bankRect, 8f, 8f, cardFillPaint)
            canvas.drawRoundRect(bankRect, 8f, 8f, borderPaint)

            val halfWidth = CONTENT_WIDTH / 2f
            canvas.drawText("BANK ACCOUNT NO", MARGIN + 14f, currentY + 24f, labelPaint)
            canvas.drawText(person.bankAccountNumber.ifBlank { "—" }, MARGIN + 14f, currentY + 46f, monoPaint)

            canvas.drawText("AADHAAR CARD NO", MARGIN + halfWidth + 8f, currentY + 24f, labelPaint)
            canvas.drawText(person.aadhaarNumber.ifBlank { "—" }, MARGIN + halfWidth + 8f, currentY + 46f, monoPaint)

            currentY += 96f

            // Summary of attached documents
            val selectedDocs = record.documents.filter { it.id in cfg.selectedDocumentIds }
            val attachmentSummary = buildList {
                if (cfg.includePhoto && !person.photoPath.isNullOrBlank()) add("Profile Photo")
                if (cfg.includePassbook && !person.passbookPath.isNullOrBlank()) add("Bank Passbook")
                if (cfg.includeAadhaar && !person.aadhaarPath.isNullOrBlank()) add("Aadhaar Card")
                selectedDocs.forEach { add(it.title) }
            }
            if (attachmentSummary.isNotEmpty()) {
                canvas.drawText("INCLUDED ATTACHMENTS (${attachmentSummary.size})", MARGIN, currentY + 12f, labelPaint)
                var lineY = currentY + 30f
                attachmentSummary.take(10).forEach { title ->
                    canvas.drawText("•  $title", MARGIN + 8f, lineY, valuePaint.apply { textSize = 11f })
                    lineY += 18f
                }
            }
        }
    }

    private fun appendAttachmentFilePages(
        targetDocument: PdfDocument,
        startPageNumber: Int,
        personName: String,
        docTitle: String,
        file: File,
        isPdfOverride: Boolean? = null,
        isCancelled: () -> Boolean,
    ): Int {
        val isPdf = isPdfOverride ?: file.extension.equals("pdf", ignoreCase = true)
        return if (isPdf) {
            appendPdfFilePages(
                targetDocument = targetDocument,
                startPageNumber = startPageNumber,
                personName = personName,
                docTitle = docTitle,
                pdfFile = file,
                isCancelled = isCancelled,
            )
        } else {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, startPageNumber).create()
            val page = targetDocument.startPage(pageInfo)
            drawImageAttachmentPage(
                canvas = page.canvas,
                personName = personName,
                docTitle = docTitle,
                file = file,
            )
            targetDocument.finishPage(page)
            startPageNumber + 1
        }
    }

    private fun drawImageAttachmentPage(
        canvas: Canvas,
        personName: String,
        docTitle: String,
        file: File,
    ) {
        drawAttachmentHeader(canvas, personName, docTitle)
        val rect = RectF(MARGIN, MARGIN + 48f, PAGE_WIDTH - MARGIN, PAGE_HEIGHT - MARGIN)
        drawBitmapFitted(canvas, file, rect)
    }

    private fun appendPdfFilePages(
        targetDocument: PdfDocument,
        startPageNumber: Int,
        personName: String,
        docTitle: String,
        pdfFile: File,
        isCancelled: () -> Boolean,
    ): Int {
        var nextPageNum = startPageNumber
        val pfd = runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return nextPageNum

        pfd.use { fd ->
            val renderer = runCatching { PdfRenderer(fd) }.getOrNull() ?: return nextPageNum
            renderer.use { pdfRenderer ->
                val count = pdfRenderer.pageCount
                for (i in 0 until count) {
                    if (isCancelled()) break
                    val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, nextPageNum++).create()
                    val outPage = targetDocument.startPage(pageInfo)
                    drawAttachmentHeader(outPage.canvas, personName, "$docTitle (${i + 1}/$count)")

                    pdfRenderer.openPage(i).use { srcPage ->
                        val scale = 2
                        val bmpWidth = (srcPage.width * scale).coerceIn(400, 1800)
                        val bmpHeight = ((bmpWidth.toFloat() / srcPage.width.coerceAtLeast(1)) * srcPage.height)
                            .toInt()
                            .coerceIn(400, 2600)
                        val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        srcPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val destRect = RectF(MARGIN, MARGIN + 48f, PAGE_WIDTH - MARGIN, PAGE_HEIGHT - MARGIN)
                        drawScaledBitmapInRect(outPage.canvas, bitmap, destRect)
                        bitmap.recycle()
                    }
                    targetDocument.finishPage(outPage)
                }
            }
        }
        return nextPageNum
    }

    private fun drawAttachmentHeader(canvas: Canvas, personName: String, docTitle: String) {
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9F0ED")
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F5C4D")
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4C5B57")
            textSize = 10f
        }
        canvas.drawRoundRect(
            RectF(MARGIN, MARGIN, PAGE_WIDTH - MARGIN, MARGIN + 36f),
            6f,
            6f,
            barPaint,
        )
        canvas.drawText(docTitle, MARGIN + 12f, MARGIN + 17f, titlePaint)
        canvas.drawText(personName, MARGIN + 12f, MARGIN + 30f, subPaint)
    }

    private fun drawBitmapFitted(canvas: Canvas, file: File, targetRect: RectF) {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return

        var sampleSize = 1
        while (boundsOpts.outWidth / sampleSize > 1600 || boundsOpts.outHeight / sampleSize > 2000) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return
        try {
            drawScaledBitmapInRect(canvas, bitmap, targetRect)
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawScaledBitmapInRect(canvas: Canvas, bitmap: Bitmap, targetRect: RectF) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = min(targetRect.width() / bw, targetRect.height() / bh)
        val drawW = bw * scale
        val drawH = bh * scale
        val left = targetRect.left + (targetRect.width() - drawW) / 2f
        val top = targetRect.top
        val dst = RectF(left, top, left + drawW, top + drawH)
        val src = Rect(0, 0, bitmap.width, bitmap.height)
        canvas.drawBitmap(bitmap, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
