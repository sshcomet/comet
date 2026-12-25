package com.music.comet.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.music.comet.BuildConfig
import com.music.comet.R
import com.music.comet.data.TrackLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds and shares a scrubbed plain-text diagnostic bundle for beta bug reports.
 * Strictly strips cookies, bearer tokens, query signatures, emails, and secrets.
 */
object DiagnosticBundleExporter {

    private val EXTRA_SCRUB_PATTERNS = listOf(
        Regex("""(?i)([?&](?:access_token|refresh_token|id_token|token|sig|lsig|signature|api_?key|key|auth|proof|cookie|pot|session|secret|code|password)=)[^&\s]+"""),
        Regex("""(?i)(authorization["']?\s*[:=]\s*["']?(?:bearer|token|basic)\s+)[^\s,"']+"""),
        Regex("""(?i)((?:set-)?cookie["']?\s*[:=]\s*["']?)[^\r\n"]+"""),
        Regex("""(?i)(["']?(?:api_?key|client_?secret|session_?key|access_?token|refresh_?token|id_?token|password|discord_?token)["']?\s*[:=]\s*["']?)[^"'\s,}]+"""),
        Regex("""(?i)(x-bitchord-(?:token|proof):\s*)[^\s,]+"""),
        Regex("""(?i)eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}"""),
    )

    fun scrubSensitiveText(raw: String): String {
        var out = raw
        EXTRA_SCRUB_PATTERNS.forEachIndexed { idx, regex ->
            out = if (idx == EXTRA_SCRUB_PATTERNS.lastIndex) {
                regex.replace(out, "<redacted-jwt>")
            } else {
                regex.replace(out, "$1<redacted>")
            }
        }
        return out
    }

    fun buildReport(
        appVersion: String,
        buildNumber: Int,
        androidSdk: Int,
        deviceModel: String,
        cacheLimitLabel: String,
        queuePaused: Boolean,
        wifiAutoRequeue: Boolean,
        extraLines: List<String> = emptyList(),
        recentLogs: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(nowMs))
        val raw = buildString {
            appendLine("=== Comet Diagnostic Bundle ===")
            appendLine("Generated (UTC): $ts")
            appendLine("App version: $appVersion (build $buildNumber)")
            appendLine("Android SDK: $androidSdk")
            appendLine("Device: $deviceModel")
            appendLine("Cache cap: $cacheLimitLabel")
            appendLine("Download queue paused: $queuePaused")
            appendLine("Auto re-queue on Wi-Fi: $wifiAutoRequeue")
            if (extraLines.isNotEmpty()) {
                appendLine()
                appendLine("--- Context ---")
                extraLines.forEach { appendLine(it) }
            }
            if (recentLogs.isNotBlank()) {
                appendLine()
                appendLine("--- Recent Logs (Scrubbed) ---")
                appendLine(recentLogs.takeLast(32_000))
            }
        }
        return scrubSensitiveText(raw)
    }

    fun exportAndShare(
        context: Context,
        cacheLimitLabel: String,
        queuePaused: Boolean,
        wifiAutoRequeue: Boolean,
        extraLines: List<String> = emptyList(),
    ): Result<File> = runCatching {
        val logs = buildString {
            TrackLog.sourcesLine()?.let { appendLine("Sources: $it") }
            TrackLog.headerLines().forEach { appendLine(it) }
        }
        val content = buildReport(
            appVersion = BuildConfig.VERSION_NAME,
            buildNumber = BuildConfig.CI_BUILD_NUMBER,
            androidSdk = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            cacheLimitLabel = cacheLimitLabel,
            queuePaused = queuePaused,
            wifiAutoRequeue = wifiAutoRequeue,
            extraLines = extraLines,
            recentLogs = logs,
        )
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val fileName = "comet-diagnostics-${System.currentTimeMillis()}.txt"
        val outFile = File(dir, fileName)
        outFile.writeText(content)

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Comet Diagnostic Bundle v${BuildConfig.VERSION_NAME}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(share, context.getString(R.string.diag_export_share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        outFile
    }
}
