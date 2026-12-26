package com.music.comet.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halilibo.richtext.commonmark.Markdown
import com.halilibo.richtext.ui.RichTextStyle
import com.halilibo.richtext.ui.material3.RichText
import androidx.compose.material3.LocalContentColor
import com.music.comet.BuildConfig
import com.music.comet.data.AppUpdateChecker
import com.music.comet.data.AppUpdateChecker.DownloadState
import com.music.comet.data.AppUpdateChecker.ReleaseEntry
import com.music.comet.data.AppUpdateChecker.ReleaseRelation
import com.music.comet.data.AppUpdateChecker.RollbackPrompt
import com.music.comet.data.AppUpdateChecker.SavedApkBackup
import com.music.comet.data.settings.AppSettings
import com.music.comet.data.settings.UpdateChannel
import com.music.comet.data.stats.Backup
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * Full-featured Update & Rollback manager:
 * - Current build status & update channel selector
 * - Startup crash-loop warning with one-tap rollback guidance
 * - Local verified APK snapshots for offline rollback
 * - Full GitHub release history with expandable changelogs, download/install,
 *   skip/unskip, and guided Android downgrade rollback
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateManagerSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val checking by AppUpdateChecker.checking.collectAsStateWithLifecycle()
    val releases by AppUpdateChecker.releases.collectAsStateWithLifecycle()
    val savedBackups by AppUpdateChecker.savedBackups.collectAsStateWithLifecycle()
    val downloadState by AppUpdateChecker.download.collectAsStateWithLifecycle()
    val activeKey by AppUpdateChecker.activeDownloadKey.collectAsStateWithLifecycle()
    val rollbackPrompt by AppUpdateChecker.rollbackPrompt.collectAsStateWithLifecycle()
    val rollbackRecommended by AppUpdateChecker.rollbackRecommended.collectAsStateWithLifecycle()
    val lastBackupAtMs by AppUpdateChecker.lastBackupAtMs.collectAsStateWithLifecycle()
    val historyError by AppUpdateChecker.lastHistoryError.collectAsStateWithLifecycle()
    val channel by AppSettings.updateChannel.collectAsStateWithLifecycle()
    val autoUpdate by AppSettings.autoUpdateEnabled.collectAsStateWithLifecycle()
    val skippedVersion by AppSettings.skippedUpdateVersion.collectAsStateWithLifecycle()

    var savingSnapshot by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            Backup.exportTo(context, uri)
                .onSuccess {
                    Toast.makeText(context, "Backup exported safely", Toast.LENGTH_SHORT).show()
                }
                .onFailure { e ->
                    Toast.makeText(context, e.message ?: "Backup export failed", Toast.LENGTH_LONG).show()
                }
        }
    }

    LaunchedEffect(Unit) {
        AppUpdateChecker.refreshSavedBackups(context)
        if (releases.isEmpty() && !checking) {
            AppUpdateChecker.check(context, manual = false)
        }
    }

    rollbackPrompt?.let { prompt ->
        RollbackGuideAlert(
            prompt = prompt,
            onExportBackup = { exportBackupLauncher.launch(Backup.suggestedName()) },
            onSaveApkToDownloads = {
                scope.launch {
                    val fileName = "Comet-${prompt.targetVersion}-rollback.apk"
                    AppUpdateChecker.exportApkToDownloads(context, prompt.file, fileName)
                        .onSuccess { path ->
                            Toast.makeText(context, "Saved to $path", Toast.LENGTH_LONG).show()
                        }
                        .onFailure { e ->
                            Toast.makeText(context, e.message ?: "Failed to save APK", Toast.LENGTH_LONG).show()
                        }
                }
            },
            onUninstallCurrent = { AppUpdateChecker.openUninstallPrompt(context) },
            onTryDirectInstall = {
                AppUpdateChecker.dismissRollbackPrompt()
                AppUpdateChecker.installApk(context, prompt.file, allowDowngradeAttempt = true)
            },
            onDismiss = AppUpdateChecker::dismissRollbackPrompt,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Updates & Rollback",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Crash-loop warning banner
            if (rollbackRecommended) {
                val cardShape = RoundedCornerShape(16.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                        .border(0.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f), cardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Repeated startup crashes detected",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = "This version had trouble starting. You can roll back to a previous working version below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val savedPrev = savedBackups.firstOrNull()
                        if (savedPrev != null) {
                            Button(
                                onClick = { AppUpdateChecker.installApk(context, savedPrev.file) },
                            ) {
                                Text("Roll back to ${savedPrev.version}")
                            }
                        }
                        TextButton(onClick = { AppUpdateChecker.dismissRollbackWarning(context) }) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            // Current version + channel + check card
            val currentCardShape = RoundedCornerShape(18.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(currentCardShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), currentCardShape)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        val buildLabel = if (BuildConfig.CI_BUILD_NUMBER > 0) " (build ${BuildConfig.CI_BUILD_NUMBER})" else ""
                        Text(
                            text = "Comet ${BuildConfig.VERSION_NAME}$buildLabel",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        val backupNote = if (lastBackupAtMs > 0L) {
                            val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastBackupAtMs))
                            "Safety backup: $fmt"
                        } else {
                            "Signed APK verification active"
                        }
                        Text(
                            text = backupNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Channel selector pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UpdateChannel.entries.forEach { option ->
                        val selected = channel == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                                )
                                .border(
                                    0.5.dp,
                                    if (selected) Color.Transparent else MaterialTheme.colorScheme.outline,
                                    CircleShape,
                                )
                                .clickable {
                                    AppSettings.setUpdateChannel(option)
                                    scope.launch { AppUpdateChecker.check(context, manual = true) }
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Auto-download updates",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    IosSwitch(
                        checked = autoUpdate,
                        onCheckedChange = AppSettings::setAutoUpdateEnabled,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { scope.launch { AppUpdateChecker.check(context, manual = true) } },
                        enabled = !checking,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (checking) "Checking…" else "Check now")
                    }
                    OutlinedButton(
                        onClick = {
                            savingSnapshot = true
                            scope.launch {
                                val dataRes = AppUpdateChecker.saveSafetyDataBackup(context)
                                val apkRes = AppUpdateChecker.saveCurrentApkSnapshot(context)
                                savingSnapshot = false
                                val msg = when {
                                    apkRes.isSuccess -> "Saved current APK & data snapshot"
                                    dataRes.isSuccess -> apkRes.exceptionOrNull()?.message ?: "Saved data snapshot"
                                    else -> apkRes.exceptionOrNull()?.message ?: "Snapshot failed"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !savingSnapshot,
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Snapshot")
                    }
                }
            }

            // Saved offline APK backups
            if (savedBackups.isNotEmpty()) {
                Text(
                    text = "Saved offline APKs",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                savedBackups.forEach { backup ->
                    SavedBackupRow(
                        backup = backup,
                        onInstall = { AppUpdateChecker.installApk(context, backup.file) },
                        onExport = {
                            scope.launch {
                                AppUpdateChecker.exportApkToDownloads(
                                    context,
                                    backup.file,
                                    "Comet-${backup.version}-backup.apk",
                                )
                                    .onSuccess { path -> Toast.makeText(context, "Saved to $path", Toast.LENGTH_LONG).show() }
                                    .onFailure { e -> Toast.makeText(context, e.message ?: "Export failed", Toast.LENGTH_LONG).show() }
                            }
                        },
                        onDelete = { scope.launch { AppUpdateChecker.deleteBackup(context, backup) } },
                    )
                }
            }

            // Release History
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Release history",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (skippedVersion.isNotBlank()) {
                    TextButton(onClick = AppUpdateChecker::clearSkippedVersion) {
                        Text("Clear skipped")
                    }
                }
            }

            if (historyError != null && releases.isEmpty()) {
                Text(
                    text = historyError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (releases.isEmpty() && checking) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else {
                releases.forEach { entry ->
                    ReleaseHistoryRow(
                        entry = entry,
                        isSkipped = skippedVersion == entry.versionKey,
                        isThisDownloadActive = activeKey == entry.versionKey,
                        downloadState = downloadState,
                        onDownload = {
                            AppUpdateChecker.startDownload(
                                context,
                                info = entry.toUpdateInfo(),
                                autoInstall = entry.relation == ReleaseRelation.UPDATE,
                            )
                        },
                        onCancel = AppUpdateChecker::cancelDownload,
                        onInstallReady = {
                            val ready = downloadState as? DownloadState.Ready
                            ready?.let { AppUpdateChecker.installApk(context, it.file) }
                        },
                        onSkip = { AppUpdateChecker.skipVersion(entry.versionKey) },
                        onUnskip = AppUpdateChecker::clearSkippedVersion,
                        onOpenReleasePage = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(entry.releaseUrl)))
                            }.onFailure {
                                Toast.makeText(context, "Couldn't open release page", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedBackupRow(
    backup: SavedApkBackup,
    onInstall: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Restore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "v${backup.version}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            val kind = if (backup.isCurrentCopy) "Saved snapshot" else "Downloaded APK"
            Text(
                text = "$kind · ${formatBytesMb(backup.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onInstall) {
            Text("Use")
        }
        IconButton(onClick = onExport) {
            Icon(Icons.Rounded.Download, contentDescription = "Save to Downloads", modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ReleaseHistoryRow(
    entry: ReleaseEntry,
    isSkipped: Boolean,
    isThisDownloadActive: Boolean,
    downloadState: DownloadState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstallReady: () -> Unit,
    onSkip: () -> Unit,
    onUnskip: () -> Unit,
    onOpenReleasePage: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val badgeText = when {
        entry.relation == ReleaseRelation.CURRENT -> "Current"
        entry.relation == ReleaseRelation.UPDATE -> if (isSkipped) "Skipped" else "Update"
        else -> "Rollback"
    }
    val badgeColor = when {
        entry.relation == ReleaseRelation.CURRENT -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        entry.relation == ReleaseRelation.UPDATE && !isSkipped -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.background.copy(alpha = 0.6f)
    }
    val badgeTextColor = when {
        entry.relation == ReleaseRelation.UPDATE && !isSkipped -> MaterialTheme.colorScheme.onPrimary
        entry.relation == ReleaseRelation.CURRENT -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val buildText = if (entry.buildNumber > 0) " #${entry.buildNumber}" else ""
                    Text(
                        text = "v${entry.version}$buildText",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeColor)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = badgeTextColor,
                        )
                    }
                    if (entry.isPrerelease) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Alpha",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val metaParts = listOfNotNull(
                    formatIsoDate(entry.publishedAt),
                    entry.apkSize?.let { formatBytesMb(it) },
                )
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!entry.notes.isNullOrBlank()) {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Release notes",
                    )
                }
            }
        }

        if (isThisDownloadActive && downloadState is DownloadState.Downloading) {
            LinearProgressIndicator(
                progress = { downloadState.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
            )
        }
        if (isThisDownloadActive && downloadState is DownloadState.Failed) {
            Text(
                text = downloadState.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (expanded && !entry.notes.isNullOrBlank()) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    RichText(style = RichTextStyle.Default) {
                        Markdown(entry.notes)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                isThisDownloadActive && downloadState is DownloadState.Downloading -> {
                    OutlinedButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                }
                isThisDownloadActive && downloadState is DownloadState.Ready -> {
                    Button(onClick = onInstallReady) {
                        Text(if (entry.relation == ReleaseRelation.ROLLBACK) "Roll back" else "Install")
                    }
                }
                entry.relation == ReleaseRelation.CURRENT -> {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Installed on this device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                entry.apkUrl != null -> {
                    Button(onClick = onDownload) {
                        Text(if (entry.relation == ReleaseRelation.ROLLBACK) "Download rollback" else "Download")
                    }
                    if (entry.relation == ReleaseRelation.UPDATE) {
                        TextButton(onClick = if (isSkipped) onUnskip else onSkip) {
                            Text(if (isSkipped) "Unskip" else "Skip")
                        }
                    }
                }
                else -> {
                    OutlinedButton(onClick = onOpenReleasePage) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open release")
                    }
                }
            }
        }
    }
}

@Composable
private fun RollbackGuideAlert(
    prompt: RollbackPrompt,
    onExportBackup: () -> Unit,
    onSaveApkToDownloads: () -> Unit,
    onUninstallCurrent: () -> Unit,
    onTryDirectInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        title = {
            Text(
                text = "Rollback to v${prompt.targetVersion}",
                color = MaterialTheme.colorScheme.onBackground,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Android blocks installing an older versionCode (${prompt.targetVersionCode}) over a newer one (${prompt.installedVersionCode}). To roll back safely without losing your setup:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onExportBackup, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("1. Export settings & history backup")
                }
                OutlinedButton(onClick = onSaveApkToDownloads, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("2. Save rollback APK to Downloads")
                }
                Button(onClick = onUninstallCurrent, modifier = Modifier.fillMaxWidth()) {
                    Text("3. Uninstall current Comet")
                }
                Text(
                    text = "After uninstalling, open Downloads/Comet Backups and tap the saved APK to install v${prompt.targetVersion}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onTryDirectInstall) {
                    Text("Try direct install anyway", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun formatBytesMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun formatIsoDate(iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    return runCatching {
        val instant = Instant.parse(iso)
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date.from(instant))
    }.getOrNull()
}
