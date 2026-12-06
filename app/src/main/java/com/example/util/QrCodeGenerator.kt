package com.example.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream

object QrCodeGenerator {

    fun generateQrBitmap(content: String, sizePx: Int = 720): Bitmap? {
        if (content.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            val darkColor = Color.parseColor("#0F172A")
            val lightColor = Color.WHITE
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (matrix[x, y]) darkColor else lightColor
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun createPrintableQrSignBitmap(
        qrBitmap: Bitmap,
        doorId: String,
        encodedUrl: String
    ): Bitmap {
        val cardWidth = 1080
        val cardHeight = 1360
        val result = Bitmap.createBitmap(cardWidth, cardHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        // Outer clean ivory background
        canvas.drawColor(Color.parseColor("#F6F8FA"))

        // Architectural white card with subtle outline
        val cardRect = RectF(64f, 64f, cardWidth - 64f, cardHeight - 64f)
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawRoundRect(cardRect, 48f, 48f, cardPaint)
        canvas.drawRoundRect(cardRect, 48f, 48f, borderPaint)

        // Dark Slate header band
        val headerRect = RectF(64f, 64f, cardWidth - 64f, 270f)
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
        }
        canvas.drawRoundRect(headerRect, 48f, 48f, headerPaint)
        canvas.drawRect(64f, 210f, cardWidth - 64f, 270f, headerPaint)

        // Accent bar
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#14B8A6")
        }
        canvas.drawRect(64f, 262f, cardWidth - 64f, 272f, accentPaint)

        // Header title
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("SCAN TO RING DOORBELL", cardWidth / 2f, 165f, titlePaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#99F6E4")
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Message or Live Audio Intercom", cardWidth / 2f, 222f, subtitlePaint)

        // QR Code centered
        val qrSize = 680
        val qrLeft = (cardWidth - qrSize) / 2
        val qrTop = 340
        val qrDest = Rect(qrLeft, qrTop, qrLeft + qrSize, qrTop + qrSize)
        canvas.drawBitmap(qrBitmap, null, qrDest, Paint(Paint.FILTER_BITMAP_FLAG))

        // Door ID badge
        val badgeRect = RectF(260f, 1068f, cardWidth - 260f, 1144f)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CCFBF1")
        }
        canvas.drawRoundRect(badgeRect, 38f, 38f, badgePaint)

        val doorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#084C46")
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("DOOR: ${doorId.uppercase()}", cardWidth / 2f, 1118f, doorPaint)

        // Encoded URL caption
        val urlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val clippedUrl = if (encodedUrl.length > 54) encodedUrl.take(51) + "…" else encodedUrl
        canvas.drawText(clippedUrl, cardWidth / 2f, 1218f, urlPaint)

        return result
    }

    fun saveQrToGallery(
        context: Context,
        bitmap: Bitmap,
        doorId: String
    ): Result<Uri> {
        return try {
            val safeDoor = doorId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val fileName = "QRDoorbell_${safeDoor}_${System.currentTimeMillis()}.png"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/QR Doorbell"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    contentValues
                ) ?: return Result.failure(IllegalStateException("Unable to create MediaStore entry."))

                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        return Result.failure(IllegalStateException("Failed to encode QR PNG."))
                    }
                } ?: return Result.failure(IllegalStateException("Unable to open gallery output stream."))

                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                Result.success(uri)
            } else {
                val picturesDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                    ?: context.filesDir
                val targetFile = File(picturesDir, fileName)
                FileOutputStream(targetFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Result.success(Uri.fromFile(targetFile))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun shareQrCode(
        context: Context,
        bitmap: Bitmap,
        doorId: String,
        encodedUrl: String,
        chooserTitle: String
    ): Result<Unit> {
        return try {
            val qrDir = File(context.cacheDir, "qr_codes").apply { mkdirs() }
            val safeDoor = doorId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val imageFile = File(qrDir, "doorbell_${safeDoor}.png")
            FileOutputStream(imageFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                imageFile
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "QR Doorbell ($doorId)")
                putExtra(Intent.EXTRA_TEXT, "Scan to ring $doorId: $encodedUrl")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun printQrSign(
        context: Context,
        bitmap: Bitmap,
        doorId: String
    ): Result<Unit> {
        return try {
            val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                ?: return Result.failure(IllegalStateException("Print service unavailable."))
            val jobName = "QR Doorbell Sign - $doorId"
            printManager.print(
                jobName,
                QrSignPrintAdapter(context, bitmap, jobName),
                PrintAttributes.Builder()
                    .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                    .build()
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private class QrSignPrintAdapter(
        private val context: Context,
        private val signBitmap: Bitmap,
        private val jobName: String
    ) : PrintDocumentAdapter() {

        private var pdfDocument: PrintedPdfDocument? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            pdfDocument = PrintedPdfDocument(context, newAttributes)
            val info = PrintDocumentInfo.Builder("$jobName.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(1)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback
        ) {
            val doc = pdfDocument ?: run {
                callback.onWriteFailed("PDF document not initialized")
                return
            }
            try {
                val page = doc.startPage(0)
                if (cancellationSignal?.isCanceled == true) {
                    doc.close()
                    callback.onWriteCancelled()
                    return
                }
                val canvas = page.canvas
                val margin = 36f
                val availW = canvas.width - margin * 2
                val availH = canvas.height - margin * 2
                val scale = minOf(availW / signBitmap.width, availH / signBitmap.height)
                val drawW = signBitmap.width * scale
                val drawH = signBitmap.height * scale
                val left = (canvas.width - drawW) / 2f
                val top = (canvas.height - drawH) / 2f
                val destRect = RectF(left, top, left + drawW, top + drawH)
                canvas.drawBitmap(signBitmap, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                doc.finishPage(page)

                FileOutputStream(destination.fileDescriptor).use { out ->
                    doc.writeTo(out)
                }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.localizedMessage ?: "Print write error")
            } finally {
                doc.close()
                pdfDocument = null
            }
        }
    }
}
