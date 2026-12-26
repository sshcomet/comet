package com.music.comet.playlists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import com.music.comet.ui.icons.CometIcons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.comet.R
import com.music.comet.data.LocalMediaRepository
import com.music.comet.data.model.Song
import com.music.comet.data.stats.ListeningStats
import com.music.comet.data.stats.ReplayPeriod
import com.music.comet.download.Downloads

@Composable
fun SmartPlaylistsRow(
    onPlaySongs: (List<Song>, Int, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedKind by remember { mutableStateOf<SmartPlaylistKind?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.smart_playlists_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmartPlaylistKind.entries.forEach { kind ->
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
                        .clickable { selectedKind = kind }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(kind.labelRes()),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    selectedKind?.let { kind ->
        val kindTitle = stringResource(kind.labelRes())
        SmartPlaylistSheet(
            kind = kind,
            onPlay = { songs, index ->
                selectedKind = null
                onPlaySongs(songs, index, kindTitle)
            },
            onDismiss = { selectedKind = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPlaylistsPickerSheet(
    onPlaySongs: (List<Song>, Int, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedKind by remember { mutableStateOf<SmartPlaylistKind?>(null) }

    if (selectedKind == null) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.smart_playlists_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = null)
                    }
                }
                SmartPlaylistKind.entries.forEach { kind ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .border(
                                0.5.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                RoundedCornerShape(14.dp),
                            )
                            .clickable { selectedKind = kind }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(kind.labelRes()),
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = kind.subtitle(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = CometIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    } else {
        val kind = selectedKind!!
        val kindTitle = stringResource(kind.labelRes())
        SmartPlaylistSheet(
            kind = kind,
            onPlay = { songs, index ->
                selectedKind = null
                onDismiss()
                onPlaySongs(songs, index, kindTitle)
            },
            onDismiss = { selectedKind = null },
        )
    }
}

private fun SmartPlaylistKind.subtitle(): String = when (this) {
    SmartPlaylistKind.TOP_THIS_MONTH -> "Most played tracks this month"
    SmartPlaylistKind.FORGOTTEN_FAVORITES -> "Favorites you haven't played lately"
    SmartPlaylistKind.ADDED_THIS_WEEK -> "Recently added local tracks"
    SmartPlaylistKind.DOWNLOADED_ONLY -> "Tracks saved offline on this device"
    SmartPlaylistKind.NEVER_PLAYED -> "Tracks waiting for their first play"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartPlaylistSheet(
    kind: SmartPlaylistKind,
    onPlay: (List<Song>, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val title = stringResource(kind.labelRes())
    val songs by produceState<List<Song>?>(initialValue = null, kind) {
        value = runCatching {
            val monthSummary = ListeningStats.summary(ReplayPeriod.THIS_MONTH)
            val allSummary = ListeningStats.summary(ReplayPeriod.ALL_TIME)
            val monthPlays = monthSummary.songs.associate { it.song.videoId to it.plays }
            val allPlays = allSummary.songs.associate { it.song.videoId to it.plays }
            val downloaded = Downloads.getDownloadedSongs(context)
            val downloadedIds = downloaded.mapTo(HashSet()) { it.videoId }
            val local = if (LocalMediaRepository.hasStoragePermission(context)) {
                LocalMediaRepository.getLocalMusic(context)
            } else {
                emptyList()
            }
            val nowMs = System.currentTimeMillis()
            val allSongs = (allSummary.songs.map { it.song } + downloaded + local)
                .distinctBy { it.videoId }
            val records = allSongs.map { song ->
                val addedMs = song.localDateAddedSeconds?.times(1000L)
                SmartTrackRecord(
                    song = song,
                    playCountThisMonth = monthPlays[song.videoId] ?: 0,
                    totalPlayCount = allPlays[song.videoId] ?: 0,
                    lastPlayedMs = if ((monthPlays[song.videoId] ?: 0) > 0) nowMs else null,
                    addedAtMs = addedMs,
                    isDownloaded = song.videoId in downloadedIds || song.localUri != null,
                )
            }
            SmartPlaylistEngine.build(kind = kind, records = records, nowMs = nowMs)
        }.getOrDefault(emptyList())
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = null)
                }
            }
            when (val list = songs) {
                null -> Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
                else -> if (list.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_tracks_here),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    Button(
                        onClick = { onPlay(list, 0) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Play all (${list.size})")
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        list.forEachIndexed { idx, song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onPlay(list, idx) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = song.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (idx < list.lastIndex) Spacer(Modifier.height(2.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun SmartPlaylistKind.labelRes(): Int = when (this) {
    SmartPlaylistKind.TOP_THIS_MONTH -> R.string.smart_top_month
    SmartPlaylistKind.FORGOTTEN_FAVORITES -> R.string.smart_forgotten_favorites
    SmartPlaylistKind.ADDED_THIS_WEEK -> R.string.smart_added_this_week
    SmartPlaylistKind.DOWNLOADED_ONLY -> R.string.smart_downloaded_only
    SmartPlaylistKind.NEVER_PLAYED -> R.string.smart_never_played
}
