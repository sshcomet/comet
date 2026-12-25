package com.music.comet.download

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Timelapse
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.comet.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Explicit offline availability status for tracks in lists and sheets. */
enum class TrackOfflineStatus {
    NOT_SAVED,
    PARTIAL_CACHE,
    FULL_CACHE,
    DOWNLOADED,
    DOWNLOADING,
}

object DownloadQueuePolicy {
    private const val PREF_NAME = "comet_download_queue_policy"
    private const val KEY_PAUSED = "queue_paused"
    private const val KEY_WIFI_AUTO_REQUEUE = "wifi_auto_requeue"
    private const val KEY_CACHE_CAP_MB = "cache_cap_mb"

    /** Slider stops (in MB); 0 represents Unlimited. */
    val CACHE_CAP_STOPS_MB = listOf(128, 256, 512, 1024, 2048, 4096, 8192, 10240, 0)

    private var prefs: SharedPreferences? = null

    private val _queuePaused = MutableStateFlow(false)
    val queuePaused: StateFlow<Boolean> = _queuePaused.asStateFlow()

    private val _wifiAutoRequeue = MutableStateFlow(true)
    val wifiAutoRequeue: StateFlow<Boolean> = _wifiAutoRequeue.asStateFlow()

    private val _cacheCapMb = MutableStateFlow(512)
    val cacheCapMb: StateFlow<Int> = _cacheCapMb.asStateFlow()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs = p
        _queuePaused.value = p.getBoolean(KEY_PAUSED, false)
        _wifiAutoRequeue.value = p.getBoolean(KEY_WIFI_AUTO_REQUEUE, true)
        _cacheCapMb.value = p.getInt(KEY_CACHE_CAP_MB, 512)
    }

    fun setQueuePaused(paused: Boolean) {
        _queuePaused.value = paused
        prefs?.edit()?.putBoolean(KEY_PAUSED, paused)?.apply()
    }

    fun toggleQueuePaused(): Boolean {
        val next = !_queuePaused.value
        setQueuePaused(next)
        return next
    }

    fun setWifiAutoRequeue(enabled: Boolean) {
        _wifiAutoRequeue.value = enabled
        prefs?.edit()?.putBoolean(KEY_WIFI_AUTO_REQUEUE, enabled)?.apply()
    }

    fun setCacheCapMb(capMb: Int) {
        val clean = if (capMb <= 0) 0 else capMb.coerceIn(128, 10240)
        _cacheCapMb.value = clean
        prefs?.edit()?.putInt(KEY_CACHE_CAP_MB, clean)?.apply()
    }

    fun cacheCapBytes(capMb: Int = _cacheCapMb.value): Long =
        if (capMb <= 0) Long.MAX_VALUE else capMb.toLong() * 1024L * 1024L

    /** Pure helper determining track offline status from cache & download flags. */
    fun resolveTrackStatus(
        isDownloaded: Boolean,
        isDownloading: Boolean,
        cachedBytes: Long,
        expectedBytes: Long?,
    ): TrackOfflineStatus = when {
        isDownloaded -> TrackOfflineStatus.DOWNLOADED
        isDownloading -> TrackOfflineStatus.DOWNLOADING
        cachedBytes <= 0L -> TrackOfflineStatus.NOT_SAVED
        expectedBytes != null && expectedBytes > 0L && cachedBytes >= expectedBytes ->
            TrackOfflineStatus.FULL_CACHE
        else -> TrackOfflineStatus.PARTIAL_CACHE
    }

    /** Pure helper selecting dropped Wi-Fi-only items to re-queue when Wi-Fi returns. */
    fun itemsToRequeueOnWifi(
        queuePaused: Boolean,
        wifiAutoRequeue: Boolean,
        isUnmeteredWifi: Boolean,
        droppedIds: List<String>,
    ): List<String> {
        if (queuePaused || !wifiAutoRequeue || !isUnmeteredWifi) return emptyList()
        return droppedIds.distinct()
    }
}

@Composable
fun TrackOfflineStatusBadge(
    status: TrackOfflineStatus,
    modifier: Modifier = Modifier,
) {
    if (status == TrackOfflineStatus.NOT_SAVED) return
    val (icon, labelRes) = when (status) {
        TrackOfflineStatus.DOWNLOADED -> Icons.Rounded.CheckCircle to R.string.status_downloaded
        TrackOfflineStatus.FULL_CACHE -> Icons.Rounded.CloudDone to R.string.status_cached_full
        TrackOfflineStatus.PARTIAL_CACHE -> Icons.Rounded.Timelapse to R.string.status_cached_partial
        TrackOfflineStatus.DOWNLOADING -> Icons.Rounded.Downloading to R.string.status_downloading
        TrackOfflineStatus.NOT_SAVED -> return
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
