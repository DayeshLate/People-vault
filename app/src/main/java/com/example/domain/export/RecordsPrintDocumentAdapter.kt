package com.example.domain.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import com.example.data.local.PersonWithDocuments
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class RecordsPrintDocumentAdapter(
    private val context: Context,
    private val pdfExportEngine: PdfExportEngine,
    private val jobName: String,
    private val records: List<PersonWithDocuments>,
    private val selections: Map<Long, PersonSelectionConfig>,
) : PrintDocumentAdapter() {

    private var tempPdfFile: File? = null
    private var totalPages: Int = 0
    private var layoutJob: Job? = null
    private var writeJob: Job? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }

        layoutJob?.cancel()
        layoutJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                if (tempPdfFile == null || tempPdfFile?.exists() != true) {
                    val file = File(context.cacheDir, "print_${UUID.randomUUID()}.pdf")
                    val doc = pdfExportEngine.buildPdfDocument(
                        records = records,
                        selections = selections,
                        isCancelled = { cancellationSignal?.isCanceled == true },
                    )
                    try {
                        if (cancellationSignal?.isCanceled == true) {
                            withContext(Dispatchers.Main) { callback.onLayoutCancelled() }
                            return@launch
                        }
                        FileOutputStream(file).use { out -> doc.writeTo(out) }
                        totalPages = doc.pages.size.coerceAtLeast(1)
                        tempPdfFile = file
                    } finally {
                        doc.close()
                    }
                }

                withContext(Dispatchers.Main) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onLayoutCancelled()
                    } else {
                        val info = PrintDocumentInfo.Builder(jobName)
                            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                            .setPageCount(totalPages)
                            .build()
                        callback.onLayoutFinished(info, oldAttributes != newAttributes)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    callback.onLayoutFailed(e.message ?: "Failed to prepare print layout")
                }
            }
        }
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        val sourceFile = tempPdfFile
        if (sourceFile == null || !sourceFile.exists()) {
            callback.onWriteFailed("Print document not prepared")
            return
        }

        writeJob?.cancel()
        writeJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                if (cancellationSignal?.isCanceled == true) {
                    withContext(Dispatchers.Main) { callback.onWriteCancelled() }
                    return@launch
                }

                val isAllPages = pages.any { it == PageRange.ALL_PAGES } ||
                    (pages.size == 1 && pages[0].start == 0 && pages[0].end >= totalPages - 1)

                if (isAllPages) {
                    sourceFile.inputStream().use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    }
                } else {
                    val selectedIndices = (0 until totalPages).filter { idx ->
                        pages.any { range -> idx in range.start..range.end }
                    }
                    if (selectedIndices.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            callback.onWriteFinished(emptyArray())
                        }
                        return@launch
                    }

                    val subsetDoc = PdfDocument()
                    try {
                        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                selectedIndices.forEachIndexed { outIdx, srcIdx ->
                                    if (cancellationSignal?.isCanceled == true) {
                                        withContext(Dispatchers.Main) { callback.onWriteCancelled() }
                                        return@launch
                                    }
                                    renderer.openPage(srcIdx).use { srcPage ->
                                        val info = PdfDocument.PageInfo.Builder(
                                            PdfExportEngine.PAGE_WIDTH,
                                            PdfExportEngine.PAGE_HEIGHT,
                                            outIdx + 1,
                                        ).create()
                                        val outPage = subsetDoc.startPage(info)
                                        val bmp = Bitmap.createBitmap(
                                            PdfExportEngine.PAGE_WIDTH * 2,
                                            PdfExportEngine.PAGE_HEIGHT * 2,
                                            Bitmap.Config.ARGB_8888,
                                        )
                                        bmp.eraseColor(Color.WHITE)
                                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                        outPage.canvas.drawBitmap(
                                            bmp,
                                            Rect(0, 0, bmp.width, bmp.height),
                                            Rect(0, 0, PdfExportEngine.PAGE_WIDTH, PdfExportEngine.PAGE_HEIGHT),
                                            Paint(Paint.FILTER_BITMAP_FLAG),
                                        )
                                        bmp.recycle()
                                        subsetDoc.finishPage(outPage)
                                    }
                                }
                            }
                        }
                        FileOutputStream(destination.fileDescriptor).use { out ->
                            subsetDoc.writeTo(out)
                        }
                    } finally {
                        subsetDoc.close()
                    }
                    withContext(Dispatchers.Main) {
                        callback.onWriteFinished(pages)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    callback.onWriteFailed(e.message ?: "Failed to write print output")
                }
            }
        }
    }

    override fun onFinish() {
        layoutJob?.cancel()
        writeJob?.cancel()
        tempPdfFile?.let { runCatching { it.delete() } }
        tempPdfFile = null
    }
}
