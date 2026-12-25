package com.music.comet.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.comet.R
import com.music.comet.access.CometAccessUiBridge
import com.music.comet.access.LocalCometAccessUi
import com.music.comet.access.formatExpiryTimestamp
import com.music.comet.connect.LanConnect
import com.music.comet.data.listentogether.ListenTogether
import com.music.comet.data.model.Account
import com.music.comet.data.settings.AppSettings
import com.music.comet.sharedui.resources.Res
import com.music.comet.sharedui.resources.spotify_logo
import com.music.comet.ui.components.IosSwitch
import com.music.comet.ui.components.scaleClickable
import com.music.comet.ui.components.thumbnailBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

private const val PROFILE_PHOTO_DIR = "profile"
private const val PROFILE_PHOTO_MAX_PX = 512

/**
 * Resolves the avatar image model to load with Coil:
 * prefers the user's uploaded local photo if it exists, otherwise falls back
 * to the signed-in account's photo URL.
 */
internal fun resolveProfilePhotoModel(customPath: String, accountPhotoUrl: String?): Any? {
    if (customPath.isNotBlank()) {
        val file = File(customPath)
        if (file.isFile) return file
    }
    return accountPhotoUrl?.takeIf { it.isNotBlank() }
}

/**
 * Dedicated Profile page, separate from App Settings.
 * Keeps Comet's monochrome palette while adopting rounded cards,
 * expressive avatar hero, custom profile photo upload, and crisp pill CTAs.
 */
@Composable
fun ProfileScreen(
    signedIn: Boolean,
    account: Account?,
    channelName: String?,
    onSignIn: () -> Unit,
    onSwitchChannel: () -> Unit,
    onSignOut: () -> Unit,
    onOpenAccountScrobbling: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReplay: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSpotify: () -> Unit,
    onOpenDiscord: () -> Unit,
    onOpenListenTogether: () -> Unit,
    onOpenLanConnect: () -> Unit,
    onOpenSettings: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val customProfilePhoto by AppSettings.customProfilePhoto.collectAsStateWithLifecycle()
    val spotifyConnected by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val discordToken by AppSettings.discordToken.collectAsStateWithLifecycle()
    val discordUsername by AppSettings.discordUsername.collectAsStateWithLifecycle()
    val discordRpcEnabled by AppSettings.discordRpcEnabled.collectAsStateWithLifecycle()
    val youtubePremiumAudio by AppSettings.youtubePremiumAudio.collectAsStateWithLifecycle()
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    val lanEnabled by LanConnect.enabled.collectAsStateWithLifecycle()
    val lanPeers by LanConnect.peers.collectAsStateWithLifecycle()
    val lanPaired by LanConnect.paired.collectAsStateWithLifecycle()

    val cometAccess = LocalCometAccessUi.current
    val hasCustomPhoto = customProfilePhoto.isNotBlank() && File(customProfilePhoto).isFile
    val cometPhotoUrl = cometAccess?.photoUrl
    val avatarModel = remember(customProfilePhoto, cometPhotoUrl) {
        resolveProfilePhotoModel(
            customPath = customProfilePhoto,
            accountPhotoUrl = cometPhotoUrl,
        )
    }

    var showPhotoOptions by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                saveCustomProfilePhoto(context, uri)
            }
            if (savedPath != null) {
                AppSettings.setCustomProfilePhoto(savedPath)
                Toast.makeText(context, R.string.profile_photo_updated, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, R.string.profile_photo_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val openPhotoPicker: () -> Unit = {
        photoPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val onAvatarOrPhotoClick: () -> Unit = {
        if (hasCustomPhoto) {
            showPhotoOptions = true
        } else {
            openPhotoPicker()
        }
    }

    if (showPhotoOptions) {
        AlertDialog(
            onDismissRequest = { showPhotoOptions = false },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            title = {
                Text(
                    text = stringResource(R.string.profile_photo),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showPhotoOptions = false
                                openPhotoPicker()
                            }
                            .padding(horizontal = 8.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.profile_photo_change),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showPhotoOptions = false
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        removeCustomProfilePhotos(context)
                                    }
                                    AppSettings.setCustomProfilePhoto("")
                                    Toast.makeText(context, R.string.profile_photo_removed, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_photo_remove),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPhotoOptions = false }) {
                    Text(
                        text = stringResource(R.string.cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(R.string.profile))

        ProfileHeroCard(
            cometAccess = cometAccess,
            avatarModel = avatarModel,
            onAvatarClick = onAvatarOrPhotoClick,
        )

        Spacer(Modifier.height(16.dp))

        // Quick 3-tile highlight row (History / Replay / Downloads)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GROUP_INSET),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileQuickTile(
                icon = Icons.Rounded.History,
                label = stringResource(R.string.history),
                onClick = onOpenHistory,
                modifier = Modifier.weight(1f),
            )
            ProfileQuickTile(
                icon = Icons.AutoMirrored.Rounded.TrendingUp,
                label = stringResource(R.string.replay),
                onClick = onOpenReplay,
                modifier = Modifier.weight(1f),
            )
            ProfileQuickTile(
                icon = Icons.Rounded.Download,
                label = stringResource(R.string.downloads),
                onClick = onOpenDownloads,
                modifier = Modifier.weight(1f),
            )
        }

        SettingsGroup(
            header = stringResource(R.string.profile_listening),
            footer = if (signedIn) stringResource(R.string.account_profiles_help) else null,
        ) {
            SettingsRow(
                icon = Icons.Rounded.CameraAlt,
                title = stringResource(R.string.profile_photo),
                subtitle = stringResource(
                    if (hasCustomPhoto) R.string.profile_photo_subtitle_set
                    else R.string.profile_photo_subtitle_empty,
                ),
                onClick = onAvatarOrPhotoClick,
            )
            RowDivider()
            if (signedIn) {
                SettingsRow(
                    icon = Icons.Rounded.SwitchAccount,
                    title = stringResource(R.string.listen_as),
                    subtitle = channelName ?: stringResource(R.string.default_youtube_profile),
                    onClick = onSwitchChannel,
                )
                RowDivider()
                SettingsRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = stringResource(R.string.youtube_premium_audio),
                    subtitle = stringResource(R.string.youtube_premium_audio_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = youtubePremiumAudio,
                            onCheckedChange = AppSettings::setYoutubePremiumAudio,
                        )
                    },
                    onClick = { AppSettings.setYoutubePremiumAudio(!youtubePremiumAudio) },
                )
                RowDivider()
            }
            SettingsRow(
                icon = Icons.Rounded.Sync,
                title = stringResource(R.string.account_scrobbling),
                subtitle = stringResource(R.string.account_integrations),
                onClick = onOpenAccountScrobbling,
            )
            if (signedIn) {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
                DestructiveRow(
                    label = stringResource(R.string.sign_out),
                    onClick = onSignOut,
                )
            }
        }

        SettingsGroup(
            header = stringResource(R.string.profile_connected_services),
        ) {
            SettingsRow(
                icon = Icons.Rounded.PlayCircle,
                title = "YouTube Music",
                subtitle = when {
                    !signedIn -> stringResource(R.string.tap_to_connect)
                    !account?.name.isNullOrBlank() -> account?.name
                    !channelName.isNullOrBlank() -> channelName
                    else -> account?.email?.takeIf { it.isNotBlank() }
                },
                value = stringResource(
                    if (signedIn) R.string.connected else R.string.off,
                ),
                onClick = if (signedIn) onSwitchChannel else onSignIn,
            )
            RowDivider()
            SettingsRow(
                iconPainter = painterResource(Res.drawable.spotify_logo),
                title = stringResource(R.string.spotify),
                value = stringResource(
                    if (spotifyConnected.isNotBlank()) R.string.connected else R.string.off,
                ),
                onClick = onOpenSpotify,
            )
            RowDivider()
            SettingsRow(
                icon = ImageVector.vectorResource(R.drawable.ic_discord),
                title = "Discord",
                subtitle = when {
                    discordToken.isEmpty() -> stringResource(R.string.tap_to_connect)
                    !discordRpcEnabled -> stringResource(R.string.connected_presence_off)
                    discordUsername.isNotEmpty() -> stringResource(R.string.sharing_as, discordUsername)
                    else -> stringResource(R.string.sharing_listens)
                },
                value = if (discordToken.isNotEmpty() && discordRpcEnabled) "On" else "Off",
                onClick = onOpenDiscord,
            )
            RowDivider()
            SettingsRow(
                icon = Icons.Rounded.Groups,
                title = "Listen Together",
                subtitle = if (partyState.inParty) {
                    "${partyState.members.size}/${partyState.maxMembers} members"
                } else {
                    "Start or join a synchronized listening party"
                },
                value = partyState.code,
                onClick = onOpenListenTogether,
            )
            RowDivider()
            SettingsRow(
                icon = Icons.Rounded.Devices,
                title = "LAN Connect",
                subtitle = if (lanEnabled) {
                    "${lanPeers.size} online · ${lanPaired.size} paired"
                } else {
                    "Discoverable on local Wi-Fi when on"
                },
                value = if (lanEnabled) "On" else "Off",
                onClick = onOpenLanConnect,
            )
        }

        SettingsGroup {
            SettingsRow(
                icon = Icons.Rounded.Settings,
                title = stringResource(R.string.profile_open_settings),
                subtitle = stringResource(R.string.profile_open_settings_subtitle),
                onClick = onOpenSettings,
            )
        }

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun ProfileHeroCard(
    cometAccess: CometAccessUiBridge?,
    avatarModel: Any?,
    onAvatarClick: () -> Unit,
) {
    val cardShape = RoundedCornerShape(24.dp)
    val displayName = cometAccess?.displayName?.takeIf { it.isNotBlank() }
        ?: cometAccess?.signedInEmail?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.not_signed_in)
    val emailSubtitle = cometAccess?.signedInEmail?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.profile_guest_subtitle)
    val accessTimeLabel = when {
        cometAccess == null -> null
        cometAccess.isDeveloperAdmin -> "Developer"
        cometAccess.accessExpiresAt != null -> listOfNotNull(
            cometAccess.durationSummary,
            formatExpiryTimestamp(cometAccess.accessExpiresAt),
        ).joinToString(" · ")
        else -> cometAccess.durationSummary
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GROUP_INSET)
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), cardShape)
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .scaleClickable(scaleDown = 0.94f, onClick = onAvatarClick),
            ) {
                if (avatarModel != null) {
                    AsyncImage(
                        model = avatarModel,
                        contentDescription = stringResource(R.string.profile_photo),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(68.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .thumbnailBorder(CircleShape),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
                            .border(0.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = stringResource(R.string.profile_photo),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(2.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = stringResource(R.string.profile_photo_upload),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                        .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (cometAccess != null) R.string.comet_access_section else R.string.profile_guest_badge,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.3.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = emailSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!accessTimeLabel.isNullOrBlank()) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
                    .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = accessTimeLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ProfileQuickTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .scaleClickable(scaleDown = 0.95f, onClick = onClick)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), shape)
            .padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun saveCustomProfilePhoto(context: Context, uri: Uri): String? = runCatching {
    val resolver = context.contentResolver

    // Pass 1: read dimensions without allocating pixels.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (bounds.outWidth / (sampleSize * 2) >= PROFILE_PHOTO_MAX_PX &&
        bounds.outHeight / (sampleSize * 2) >= PROFILE_PHOTO_MAX_PX
    ) {
        sampleSize *= 2
    }

    // Pass 2: decode downsampled bitmap.
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        ?: return null

    // Read EXIF orientation if present.
    val rotationDegrees = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)

    val oriented = if (rotationDegrees != 0f) {
        val matrix = Matrix().apply { postRotate(rotationDegrees) }
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }

    // Center-crop to square and cap at PROFILE_PHOTO_MAX_PX.
    val side = min(oriented.width, oriented.height)
    val left = (oriented.width - side) / 2
    val top = (oriented.height - side) / 2
    val cropped = Bitmap.createBitmap(oriented, left, top, side, side)
    if (cropped !== oriented) oriented.recycle()

    val finalBitmap = if (side > PROFILE_PHOTO_MAX_PX) {
        Bitmap.createScaledBitmap(cropped, PROFILE_PHOTO_MAX_PX, PROFILE_PHOTO_MAX_PX, true).also {
            if (it !== cropped) cropped.recycle()
        }
    } else {
        cropped
    }

    // Write new file first, then remove old files so there is no blank frame.
    val dir = File(context.filesDir, PROFILE_PHOTO_DIR).apply { mkdirs() }
    val outFile = File(dir, "avatar_${System.currentTimeMillis()}.jpg")
    FileOutputStream(outFile).use { stream ->
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)
    }
    finalBitmap.recycle()

    dir.listFiles()?.forEach { old ->
        if (old.absolutePath != outFile.absolutePath) old.delete()
    }
    outFile.absolutePath
}.getOrNull()

private fun removeCustomProfilePhotos(context: Context) {
    val dir = File(context.filesDir, PROFILE_PHOTO_DIR)
    if (dir.isDirectory) {
        dir.listFiles()?.forEach { it.delete() }
    }
}
