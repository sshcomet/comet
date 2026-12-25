package com.music.comet.diagnostics

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.comet.R
import com.music.comet.download.DownloadQueuePolicy
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsAndStorageSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    remember(context) { DownloadQueuePolicy.init(context); true }

    val queuePaused by DownloadQueuePolicy.queuePaused.collectAsStateWithLifecycle()
    val wifiAutoRequeue by DownloadQueuePolicy.wifiAutoRequeue.collectAsStateWithLifecycle()
    val cacheCapMb by DownloadQueuePolicy.cacheCapMb.collectAsStateWithLifecycle()

    val stops = DownloadQueuePolicy.CACHE_CAP_STOPS_MB
    val sliderIndex = stops.indexOf(cacheCapMb).takeIf { it >= 0 } ?: 2
    val capLabel = when {
        cacheCapMb <= 0 -> stringResource(R.string.cache_cap_unlimited)
        cacheCapMb >= 1024 -> stringResource(R.string.cache_cap_gb, cacheCapMb / 1024f)
        else -> stringResource(R.string.cache_cap_mb, cacheCapMb)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.diag_section_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            // Queue pause/resume control
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(
                        if (queuePaused) R.string.download_queue_paused
                        else R.string.download_queue_active,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                OutlinedButton(
                    onClick = { DownloadQueuePolicy.toggleQueuePaused() },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(
                        imageVector = if (queuePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (queuePaused) R.string.download_queue_resume
                            else R.string.download_queue_pause,
                        ),
                    )
                }
            }

            // Storage cache cap slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.cache_cap_label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = capLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = sliderIndex.toFloat(),
                    onValueChange = { raw ->
                        val nextStop = stops[raw.roundToInt().coerceIn(0, stops.lastIndex)]
                        DownloadQueuePolicy.setCacheCapMb(nextStop)
                    },
                    valueRange = 0f..stops.lastIndex.toFloat(),
                    steps = (stops.size - 2).coerceAtLeast(0),
                )
            }

            // Auto re-queue on Wi-Fi toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.wifi_requeue_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.wifi_requeue_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = wifiAutoRequeue,
                    onCheckedChange = { DownloadQueuePolicy.setWifiAutoRequeue(it) },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            // Export diagnostic bundle
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.diag_export_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.diag_export_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        DiagnosticBundleExporter.exportAndShare(
                            context = context,
                            cacheLimitLabel = capLabel,
                            queuePaused = queuePaused,
                            wifiAutoRequeue = wifiAutoRequeue,
                        ).onFailure {
                            Toast.makeText(
                                context,
                                context.getString(R.string.diag_export_failed),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(Icons.Rounded.BugReport, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.diag_export_share))
                }
            }
        }
    }
}
