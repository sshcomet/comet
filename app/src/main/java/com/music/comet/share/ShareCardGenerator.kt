package com.music.comet.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.FileOutputStream

enum class ShareCardKind {
    SONG,
    ALBUM,
    COLLAB_PLAYLIST,
}

data class ShareCardPayload(
    val kind: ShareCardKind,
    val title: String,
    val subtitle: String,
    val deepLink: String,
    val inviteCode: String? = null,
) {
    fun caption(): String = buildString {
        append(title)
        if (subtitle.isNotBlank()) append(" — ").append(subtitle)
        if (!inviteCode.isNullOrBlank()) append("\nCode: ").append(inviteCode)
        if (deepLink.isNotBlank()) append('\n').append(deepLink)
    }
}

/**
 * Generates clean 1080×1350 PNG share cards with an embedded scannable QR code
 * (powered by Comet's existing ZXing dependency) for songs, albums, and collaborative playlists.
 */
object ShareCardGenerator {
    private const val WIDTH = 1080
    private const val HEIGHT = 1350

    fun renderQrBitmap(content: String, sizePx: Int = 360): Bitmap? = runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bmp
    }.getOrNull()

    fun renderCard(payload: ShareCardPayload): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Rich dark gradient backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(),
                intArrayOf(Color.parseColor("#111827"), Color.parseColor("#1E1B4B"), Color.parseColor("#09090B")),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        // Center card surface
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(40, 255, 255, 255)
        }
        val cardRect = RectF(84f, 110f, WIDTH - 84f, HEIGHT - 110f)
        canvas.drawRoundRect(cardRect, 48f, 48f, cardFill)
        canvas.drawRoundRect(cardRect, 48f, 48f, cardPaint)

        // Badge label
        val badgeText = when (payload.kind) {
            ShareCardKind.SONG -> "COMET · SONG"
            ShareCardKind.ALBUM -> "COMET · ALBUM"
            ShareCardKind.COLLAB_PLAYLIST -> "COMET · COLLABORATIVE PLAYLIST"
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A5B4FC")
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(badgeText, WIDTH / 2f, 220f, badgePaint)

        // Title
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 68f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(payload.title.take(28), WIDTH / 2f, 360f, titlePaint)

        // Subtitle
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(205, 255, 255, 255)
            textSize = 40f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(payload.subtitle.take(40), WIDTH / 2f, 430f, subtitlePaint)

        // QR code block
        val qrSize = 420
        val qrBitmap = renderQrBitmap(payload.deepLink.ifBlank { payload.title }, qrSize)
        if (qrBitmap != null) {
            val left = (WIDTH - qrSize) / 2f
            val top = 530f
            val qrBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawRoundRect(RectF(left - 28f, top - 28f, left + qrSize + 28f, top + qrSize + 28f), 32f, 32f, qrBg)
            canvas.drawBitmap(qrBitmap, left, top, null)
            qrBitmap.recycle()
        }

        // Optional join code
        if (!payload.inviteCode.isNullOrBlank()) {
            val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 48f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("CODE: ${payload.inviteCode}", WIDTH / 2f, 1085f, codePaint)
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 255, 255, 255)
            textSize = 30f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Scan to open in Comet", WIDTH / 2f, 1165f, footerPaint)
        return bitmap
    }

    fun exportAndShare(context: Context, payload: ShareCardPayload): Result<File> = runCatching {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "comet-card-${System.currentTimeMillis()}.png")
        val bmp = renderCard(payload)
        try {
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
        } finally {
            bmp.recycle()
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, payload.caption())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, payload.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        file
    }
}
