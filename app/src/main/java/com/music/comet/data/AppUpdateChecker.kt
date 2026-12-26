package com.music.comet.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import com.music.comet.BuildConfig
import com.music.comet.data.settings.AppSettings
import com.music.comet.data.settings.UpdateChannel
import com.music.comet.data.stats.Backup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Advanced update and rollback manager for Comet's sideloaded GitHub Releases.
 *
 * Capabilities:
 * - Multi-channel update checking (Stable vs. Stable + Alpha/Beta)
 * - Full release history catalog with Update / Current / Rollback classification
 * - Resumable APK downloads with HTTP Range, retries, size + SHA-256 checks
 * - Package name & signing-certificate verification before invoking the installer
 * - Pre-update safety backup (settings/history JSON + optional copy of running APK)
 * - Downgrade detection with a guided rollback flow (Android requires uninstalling
 *   a higher versionCode before installing an older APK on non-rooted devices)
 * - Startup crash-loop health monitor that flags rollback if a new build crashes
 *   repeatedly during launch
 * - Skip / unskip version support
 */
object AppUpdateChecker {

    enum class ReleaseRelation {
        UPDATE,
        CURRENT,
        ROLLBACK,
    }

    data class UpdateInfo(
        val version: String,
        val releaseUrl: String,
        val apkUrl: String?,
        /** SHA-256 GitHub published for the asset, without the `sha256:` prefix. */
        val apkSha256: String? = null,
        val apkSize: Long? = null,
        /** The release's own Markdown body, shown as this update's "what's new". */
        val notes: String?,
        /** Monotonic CI build number from `update.json` or `-b<N>` in the asset name. */
        val buildNumber: Int = 0,
        val isPrerelease: Boolean = false,
        val publishedAt: String? = null,
    ) {
        val versionKey: String get() = buildVersionKey(version, buildNumber)
    }

    data class ReleaseEntry(
        val version: String,
        val buildNumber: Int,
        val tagName: String,
        val releaseUrl: String,
        val apkUrl: String?,
        val apkSha256: String?,
        val apkSize: Long?,
        val notes: String?,
        val publishedAt: String?,
        val isPrerelease: Boolean,
        val relation: ReleaseRelation,
    ) {
        val versionKey: String get() = buildVersionKey(version, buildNumber)

        fun toUpdateInfo(): UpdateInfo = UpdateInfo(
            version = version,
            releaseUrl = releaseUrl,
            apkUrl = apkUrl,
            apkSha256 = apkSha256,
            apkSize = apkSize,
            notes = notes,
            buildNumber = buildNumber,
            isPrerelease = isPrerelease,
            publishedAt = publishedAt,
        )
    }

    data class SavedApkBackup(
        val file: File,
        val version: String,
        val versionCode: Long,
        val sizeBytes: Long,
        val savedAtMs: Long,
        val isCurrentCopy: Boolean,
    )

    data class RollbackPrompt(
        val file: File,
        val targetVersion: String,
        val targetVersionCode: Long,
        val installedVersion: String,
        val installedVersionCode: Long,
    )

    internal data class UpdateAsset(
        val name: String,
        val url: String,
        val sha256: String?,
        val size: Long?,
    )

    private const val CACHE_SUBDIR = "updates"
    private const val APK_BACKUP_SUBDIR = "update_apks"
    private const val DATA_BACKUP_SUBDIR = "update_backups"
    private const val PARTIAL_SUFFIX = ".part"
    private const val MAX_RETRIES = 5
    private const val RETRY_BASE_DELAY_MS = 1_000L
    private const val MAX_SAVED_APKS = 2
    private const val MAX_SAVED_DATA_BACKUPS = 3
    private const val MIN_FREE_SPACE_BUFFER_BYTES = 100L * 1024L * 1024L

    // Health monitor prefs & thresholds
    private const val HEALTH_PREFS = "comet_update_health"
    private const val KEY_LAST_VERSION_CODE = "last_seen_version_code"
    private const val KEY_PENDING_VERIFY_CODE = "pending_verify_version_code"
    private const val KEY_STARTUP_ATTEMPTS = "startup_attempts"
    private const val KEY_ROLLBACK_RECOMMENDED = "rollback_recommended"
    private const val KEY_LAST_BACKUP_MS = "last_safety_backup_ms"
    private const val CRASH_LOOP_THRESHOLD = 3
    private const val HEALTH_STABLE_MS = 15_000L

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private var healthJob: Job? = null

    @Volatile
    private var activeCall: Call? = null

    private val RELEASE_REPOS = listOf("sshcomet/comet")

    private fun releasesUrl(repo: String) = "https://api.github.com/repos/$repo/releases"
    private fun recentReleasesUrl(repo: String, perPage: Int = 25) = "${releasesUrl(repo)}?per_page=$perPage"
    private const val TV_APK_PREFIX = "CometTV-"

    private val json = Json { ignoreUnknownKeys = true }

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available = _available.asStateFlow()

    private val _releases = MutableStateFlow<List<ReleaseEntry>>(emptyList())
    val releases = _releases.asStateFlow()

    private val _savedBackups = MutableStateFlow<List<SavedApkBackup>>(emptyList())
    val savedBackups = _savedBackups.asStateFlow()

    private val _activeDownloadKey = MutableStateFlow<String?>(null)
    val activeDownloadKey = _activeDownloadKey.asStateFlow()

    private val _rollbackPrompt = MutableStateFlow<RollbackPrompt?>(null)
    val rollbackPrompt = _rollbackPrompt.asStateFlow()

    private val _rollbackRecommended = MutableStateFlow(false)
    val rollbackRecommended = _rollbackRecommended.asStateFlow()

    private val _lastBackupAtMs = MutableStateFlow(0L)
    val lastBackupAtMs = _lastBackupAtMs.asStateFlow()

    private val _lastHistoryError = MutableStateFlow<String?>(null)
    val lastHistoryError = _lastHistoryError.asStateFlow()

    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(val fraction: Float) : DownloadState
        data class Ready(val file: File) : DownloadState
        data class Failed(val message: String) : DownloadState
    }

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download = _download.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()

    @Volatile
    private var downloadCancelled = false

    internal data class Candidate(
        val release: JsonObject,
        val version: String,
        val asset: UpdateAsset?,
        val buildNumber: Int = 0,
        val notes: String? = null,
        val isPrerelease: Boolean = false,
        val publishedAt: String? = null,
    )

    fun buildVersionKey(version: String, buildNumber: Int): String =
        if (buildNumber > 0) "$version-b$buildNumber" else version

    /**
     * Tracks startup stability right after an update. If a newly installed
     * build crashes during launch [CRASH_LOOP_THRESHOLD] times before staying
     * alive for [HEALTH_STABLE_MS], sets [rollbackRecommended] so the UI offers
     * one-tap rollback.
     */
    fun onAppStart(context: Context) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(HEALTH_PREFS, Context.MODE_PRIVATE)
        val currentCode = currentInstalledVersionCode(appContext)
        _lastBackupAtMs.value = prefs.getLong(KEY_LAST_BACKUP_MS, 0L)

        val lastSeen = prefs.getLong(KEY_LAST_VERSION_CODE, -1L)
        var pendingVerify = prefs.getLong(KEY_PENDING_VERIFY_CODE, -1L)
        var attempts = prefs.getInt(KEY_STARTUP_ATTEMPTS, 0)
        var recommended = prefs.getBoolean(KEY_ROLLBACK_RECOMMENDED, false)

        if (lastSeen == -1L) {
            prefs.edit()
                .putLong(KEY_LAST_VERSION_CODE, currentCode)
                .putLong(KEY_PENDING_VERIFY_CODE, -1L)
                .putInt(KEY_STARTUP_ATTEMPTS, 0)
                .putBoolean(KEY_ROLLBACK_RECOMMENDED, false)
                .apply()
            _rollbackRecommended.value = false
        } else if (currentCode != lastSeen) {
            pendingVerify = currentCode
            attempts = 1
            recommended = false
            prefs.edit()
                .putLong(KEY_LAST_VERSION_CODE, currentCode)
                .putLong(KEY_PENDING_VERIFY_CODE, pendingVerify)
                .putInt(KEY_STARTUP_ATTEMPTS, attempts)
                .putBoolean(KEY_ROLLBACK_RECOMMENDED, false)
                .apply()
            _rollbackRecommended.value = false
        } else if (pendingVerify == currentCode) {
            attempts += 1
            if (attempts >= CRASH_LOOP_THRESHOLD) {
                recommended = true
            }
            prefs.edit()
                .putInt(KEY_STARTUP_ATTEMPTS, attempts)
                .putBoolean(KEY_ROLLBACK_RECOMMENDED, recommended)
                .apply()
            _rollbackRecommended.value = recommended
        } else {
            _rollbackRecommended.value = recommended
        }

        downloadScope.launch {
            refreshSavedBackups(appContext)
        }

        if (pendingVerify == currentCode) {
            healthJob?.cancel()
            healthJob = downloadScope.launch {
                delay(HEALTH_STABLE_MS)
                prefs.edit()
                    .putLong(KEY_PENDING_VERIFY_CODE, -1L)
                    .putInt(KEY_STARTUP_ATTEMPTS, 0)
                    .apply()
            }
        }
    }

    fun dismissRollbackWarning(context: Context) {
        context.applicationContext.getSharedPreferences(HEALTH_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ROLLBACK_RECOMMENDED, false)
            .putLong(KEY_PENDING_VERIFY_CODE, -1L)
            .putInt(KEY_STARTUP_ATTEMPTS, 0)
            .apply()
        _rollbackRecommended.value = false
    }

    fun dismissRollbackPrompt() {
        _rollbackPrompt.value = null
    }

    fun skipVersion(versionKey: String) {
        AppSettings.setSkippedUpdateVersion(versionKey)
        if (_available.value?.versionKey == versionKey) {
            _available.value = null
        }
    }

    fun clearSkippedVersion() {
        AppSettings.setSkippedUpdateVersion("")
    }

    suspend fun check(context: Context? = null, manual: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (_checking.value) return@withContext _available.value != null
        _checking.value = true
        _lastHistoryError.value = null
        try {
            if (context != null) refreshSavedBackups(context.applicationContext)
            runCatching {
                val prefix = BuildConfig.UPDATE_APK_PREFIX
                val abis = Build.SUPPORTED_ABIS.toList()
                val isTv = prefix == TV_APK_PREFIX
                val channel = AppSettings.updateChannel.value

                val allEntries = fetchAllReleases(abis, prefix, isTv)
                if (allEntries != null) {
                    _releases.value = allEntries
                } else if (_releases.value.isEmpty()) {
                    _lastHistoryError.value = "Couldn't load release history. Check your connection."
                }

                val pool = _releases.value.filter { entry ->
                    if (isTv) !entry.isPrerelease
                    else channel == UpdateChannel.ALL || !entry.isPrerelease
                }
                val best = pool.firstOrNull { it.relation == ReleaseRelation.UPDATE }
                val skipped = AppSettings.skippedUpdateVersion.value

                if (best != null && (manual || best.versionKey != skipped)) {
                    val info = best.toUpdateInfo()
                    _available.value = info
                    if (context != null &&
                        info.apkUrl != null &&
                        (AppSettings.autoUpdateEnabled.value || manual) &&
                        best.versionKey != skipped &&
                        _download.value !is DownloadState.Ready &&
                        downloadJob?.isActive != true
                    ) {
                        startDownload(context.applicationContext, info = info, autoInstall = AppSettings.autoUpdateEnabled.value && !manual)
                    }
                    true
                } else {
                    if (manual || best == null) _available.value = null
                    false
                }
            }.getOrDefault(false)
        } finally {
            _checking.value = false
        }
    }

    private fun fetchAllReleases(
        abis: List<String>,
        prefix: String,
        isTv: Boolean,
    ): List<ReleaseEntry>? {
        val collected = mutableListOf<ReleaseEntry>()
        var anySuccess = false
        for (repo in RELEASE_REPOS) {
            val raw = runCatching {
                val req = Request.Builder().url(recentReleasesUrl(repo, perPage = 25)).build()
                Http.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body.string()
                }
            }.getOrNull() ?: continue
            val releases = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: continue
            anySuccess = true
            for (el in releases) {
                val release = el as? JsonObject ?: continue
                if (release["draft"]?.jsonPrimitive?.contentOrNull == "true") continue
                val htmlUrl = release["html_url"]?.jsonPrimitive?.contentOrNull ?: continue
                val tagName = release["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val isPrerelease = release["prerelease"]?.jsonPrimitive?.contentOrNull == "true"
                val publishedAt = release["published_at"]?.jsonPrimitive?.contentOrNull
                val asset = selectUpdateApk(release, abis, prefix)
                if (isTv && asset == null) continue

                val meta = if (!isTv && asset != null) readUpdateJson(release) else null
                val metaVersion = meta?.get("version")?.jsonPrimitive?.contentOrNull
                val metaBuild = meta?.get("build")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                val metaNotes = meta?.get("notes")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

                val parsedName = asset?.let { parseAssetVersionAndBuild(it.name, prefix) } ?: (null to 0)
                val version = metaVersion
                    ?: parsedName.first
                    ?: tagName.removePrefix("v").takeIf { it.firstOrNull()?.isDigit() == true }
                    ?: continue
                val build = metaBuild ?: parsedName.second
                val enrichedAsset = asset?.let {
                    if (it.sha256 == null || it.size == null) {
                        it.copy(
                            sha256 = it.sha256 ?: meta?.get("sha256")?.jsonPrimitive?.contentOrNull?.takeIf { h -> h.length == 64 },
                            size = it.size ?: meta?.get("size")?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                        )
                    } else it
                }
                val relation = classifyRelation(version, build, BuildConfig.VERSION_NAME, BuildConfig.CI_BUILD_NUMBER)
                collected.add(
                    ReleaseEntry(
                        version = version,
                        buildNumber = build,
                        tagName = tagName,
                        releaseUrl = htmlUrl,
                        apkUrl = enrichedAsset?.url,
                        apkSha256 = enrichedAsset?.sha256,
                        apkSize = enrichedAsset?.size,
                        notes = metaNotes ?: release["body"]?.jsonPrimitive?.contentOrNull,
                        publishedAt = publishedAt,
                        isPrerelease = isPrerelease,
                        relation = relation,
                    ),
                )
            }
        }
        if (!anySuccess) return null
        return collected
            .distinctBy { "${it.version}|${it.buildNumber}|${it.tagName}" }
            .sortedWith { a, b -> compareBuilds(b.version, b.buildNumber, a.version, a.buildNumber) }
    }

    private fun readUpdateJson(release: JsonObject): JsonObject? = runCatching {
        val url = release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull {
                it["name"]?.jsonPrimitive?.contentOrNull == "update.json" &&
                    it["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
            }
            ?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
            ?: return@runCatching null
        val req = Request.Builder().url(url).build()
        val raw = Http.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.string()
        } ?: return@runCatching null
        json.parseToJsonElement(raw) as? JsonObject
    }.getOrNull()

    private fun parseAssetVersionAndBuild(name: String, prefix: String): Pair<String?, Int> {
        val withoutPrefix = if (name.startsWith(prefix, ignoreCase = true)) name.substring(prefix.length) else name
        val stem = withoutPrefix.removeSuffix(".apk").substringBefore('_').removePrefix("v")
        val buildPart = Regex("-b(\\d+)$").find(stem)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val versionPart = stem.replace(Regex("-b\\d+$"), "").takeIf { it.firstOrNull()?.isDigit() == true }
        return versionPart to buildPart
    }

    internal fun newest(candidates: List<Candidate?>): Candidate? {
        var best: Candidate? = null
        for (candidate in candidates) {
            if (candidate == null) continue
            if (best == null || isNewerBuild(candidate.version, candidate.buildNumber, best.version, best.buildNumber)) best = candidate
        }
        return best
    }

    internal fun findTvUpdate(
        releases: JsonArray,
        supportedAbis: List<String>,
        prefix: String,
    ): Candidate? {
        var best: Candidate? = null
        for (release in releases.filterIsInstance<JsonObject>()) {
            if (release["draft"]?.jsonPrimitive?.contentOrNull == "true") continue
            if (release["prerelease"]?.jsonPrimitive?.contentOrNull == "true") continue
            val asset = selectUpdateApk(release, supportedAbis, prefix) ?: continue
            val version = asset.name.substring(prefix.length)
                .dropLast(".apk".length)
                .substringBefore('_')
                .removePrefix("v")
            if (version.firstOrNull()?.isDigit() != true) continue
            if (best == null || isNewer(version, best.version)) {
                best = Candidate(release, version, asset)
            }
        }
        return best
    }

    suspend fun clearCache(context: Context) = withContext(Dispatchers.IO) {
        if (downloadJob?.isActive == true || _download.value is DownloadState.Ready) return@withContext
        File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach {
            if (!it.name.endsWith(PARTIAL_SUFFIX)) it.delete()
        }
        refreshSavedBackups(context.applicationContext)
    }

    internal fun selectUpdateApk(
        release: JsonObject,
        supportedAbis: List<String>,
        prefix: String,
    ): UpdateAsset? {
        val apks = release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { asset ->
                val name = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val ours = name.startsWith(prefix, ignoreCase = true) &&
                    name.endsWith(".apk", ignoreCase = true) &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
                if (!ours) return@mapNotNull null
                val digest = asset["digest"]?.jsonPrimitive?.contentOrNull
                    ?.removePrefix("sha256:")
                    ?.takeIf { it.length == 64 }
                val size = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                UpdateAsset(name, url, digest, size)
            }
            .orEmpty()

        supportedAbis.forEach { abi ->
            apks.firstOrNull { it.name.substringBeforeLast('.').endsWith("_$abi", ignoreCase = true) }
                ?.let { return it }
        }
        return apks.firstOrNull { asset ->
            val base = asset.name.substringBeforeLast('.')
            val afterPrefix = if (base.startsWith(prefix, ignoreCase = true)) base.substring(prefix.length) else base
            afterPrefix.none { it == '_' }
        }
    }

    /** Starts a download for [info] (defaults to the current [available] update). */
    fun startDownload(
        context: Context,
        info: UpdateInfo? = _available.value,
        autoInstall: Boolean = false,
    ) {
        val targetInfo = info ?: return
        if (downloadJob?.isActive == true && _activeDownloadKey.value == targetInfo.versionKey) return
        val appContext = context.applicationContext
        val previous = downloadJob
        if (previous?.isActive == true) {
            cancelDownload()
        }
        _activeDownloadKey.value = targetInfo.versionKey
        downloadJob = downloadScope.launch {
            previous?.join()
            downloadApk(appContext, info = targetInfo, autoInstall = autoInstall)
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo? = _available.value,
        autoInstall: Boolean = false,
    ): Unit = withContext(Dispatchers.IO) {
        val targetInfo = info ?: return@withContext
        val url = targetInfo.apkUrl ?: return@withContext
        downloadCancelled = false
        _activeDownloadKey.value = targetInfo.versionKey
        _download.value = DownloadState.Downloading(0f)

        val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        val suffix = if (targetInfo.buildNumber > 0) "-b${targetInfo.buildNumber}" else ""
        val target = File(dir, "comet-${targetInfo.version}$suffix.apk")
        val partial = File(dir, target.name + PARTIAL_SUFFIX)
        dir.listFiles()?.forEach { if (it != partial && it != target) it.delete() }

        var attempt = 0
        while (true) {
            try {
                if (!transfer(url, partial)) {
                    _download.value = DownloadState.Idle
                    _activeDownloadKey.value = null
                    return@withContext
                }
                val failure = verifyDownload(targetInfo.apkSize, targetInfo.apkSha256, partial)
                if (failure != null) {
                    partial.delete()
                    _download.value = DownloadState.Failed(failure)
                    return@withContext
                }
                val archive = runCatching {
                    context.packageManager.getPackageArchiveInfo(partial.absolutePath, 0)
                }.getOrNull()
                if (!isExpectedPackage(archive?.packageName, context.packageName)) {
                    partial.delete()
                    _download.value = DownloadState.Failed("Downloaded APK is not ${context.packageName}")
                    return@withContext
                }
                if (!verifySigningCertMatch(context, partial)) {
                    partial.delete()
                    _download.value = DownloadState.Failed("APK signature doesn't match the installed app")
                    return@withContext
                }
                if (!partial.renameTo(target)) throw IOException("Couldn't save the downloaded update")
                val installedCode = currentInstalledVersionCode(context)
                val targetCode = archive?.let { archiveVersionCode(it) } ?: installedCode
                if (autoInstall && targetCode <= installedCode) {
                    // Prevents an infinite update loop when a published tag/filename
                    // reports a higher version than the APK's embedded versionCode.
                    skipVersion(targetInfo.versionKey)
                    _download.value = DownloadState.Failed(
                        "Update v${targetInfo.version} matches or is older than installed build ($targetCode <= $installedCode); skipped to avoid a loop.",
                    )
                    return@withContext
                }
                _download.value = DownloadState.Ready(target)
                if (autoInstall) {
                    withContext(Dispatchers.Main) {
                        runCatching { installApk(context, target) }
                    }
                }
                return@withContext
            } catch (e: CancellationException) {
                _download.value = DownloadState.Idle
                _activeDownloadKey.value = null
                throw e
            } catch (e: IOException) {
                if (downloadCancelled) {
                    _download.value = DownloadState.Idle
                    _activeDownloadKey.value = null
                    return@withContext
                }
                if (++attempt > MAX_RETRIES) {
                    _download.value = DownloadState.Failed(e.message ?: "Download failed")
                    return@withContext
                }
                delay(RETRY_BASE_DELAY_MS shl (attempt - 1))
            } catch (e: Exception) {
                _download.value = if (downloadCancelled) {
                    _activeDownloadKey.value = null
                    DownloadState.Idle
                } else {
                    DownloadState.Failed(e.message ?: "Download failed")
                }
                return@withContext
            }
        }
    }

    private fun isTransient(code: Int) =
        code == 408 || code == 425 || code == 429 || code >= 500

    internal fun transfer(url: String, partial: File): Boolean {
        val have = partial.length()
        val request = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        val call = Http.client.newCall(request)
        activeCall = call
        try {
            if (downloadCancelled) return false
            call.execute().use { response ->
                if (response.code == 416) {
                    val size = response.header("Content-Range")?.substringAfter("/")?.toLongOrNull()
                    if (size == have) return true
                    partial.delete()
                    throw IOException("Download restarted")
                }
                if (isTransient(response.code)) throw IOException("Download failed: HTTP ${response.code}")
                check(response.isSuccessful) { "Download failed: HTTP ${response.code}" }
                val body = response.body

                val resumed = response.code == 206 && have > 0
                if (resumed) {
                    val start = response.header("Content-Range")
                        ?.removePrefix("bytes ")?.substringBefore("-")?.toLongOrNull()
                    if (start != have) {
                        partial.delete()
                        throw IOException("Server resumed from the wrong place")
                    }
                }
                val offset = if (resumed) have else 0L
                val remaining = body.contentLength().takeIf { it > 0 }
                val total = remaining?.let { it + offset }

                var written = offset
                body.byteStream().use { input ->
                    FileOutputStream(partial, resumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (downloadCancelled) return false
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            written += read
                            total?.let {
                                _download.value =
                                    DownloadState.Downloading((written.toFloat() / it).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                if (total != null && written != total) throw IOException("Connection closed early")
            }
        } finally {
            activeCall = null
        }
        return true
    }

    fun cancelDownload() {
        downloadCancelled = true
        activeCall?.cancel()
        downloadJob?.cancel()
        _activeDownloadKey.value = null
    }

    internal fun verifyDownload(expectedSize: Long?, expectedSha256: String?, file: File): String? {
        if (expectedSize != null && file.length() != expectedSize) {
            return "Downloaded APK size does not match the release"
        }
        if (expectedSha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
            if (!expectedSha256.equals(actual, ignoreCase = true)) return "Downloaded APK failed its SHA-256 check"
        }
        return null
    }

    /** Compares APK archive signing certs against the currently installed app. */
    private fun verifySigningCertMatch(context: Context, apkFile: File): Boolean = runCatching {
        val pm = context.packageManager
        val installedDigests = installedCertDigests(pm, context.packageName)
        if (installedDigests.isEmpty()) return@runCatching true
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return@runCatching false
        val archiveDigests = certDigestsOf(archiveInfo)
        archiveDigests.isNotEmpty() && archiveDigests.intersect(installedDigests).isNotEmpty()
    }.getOrDefault(false)

    private fun installedCertDigests(pm: PackageManager, pkg: String): Set<String> {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = pm.getPackageInfo(pkg, flags)
        return certDigestsOf(info)
    }

    private fun certDigestsOf(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()
        return sigs.mapTo(HashSet()) { sig ->
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }

    fun resetDownload() {
        _download.value = DownloadState.Idle
        _activeDownloadKey.value = null
    }

    /**
     * Saves a local JSON safety snapshot of settings and listening history,
     * keeping only the latest [MAX_SAVED_DATA_BACKUPS] snapshots.
     */
    suspend fun saveSafetyDataBackup(context: Context): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, DATA_BACKUP_SUBDIR).apply { mkdirs() }
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .format(Instant.now().atZone(ZoneId.systemDefault()))
            val outFile = File(dir, "pre-update-${BuildConfig.VERSION_NAME}-$stamp.json")
            FileOutputStream(outFile).use { out ->
                Backup.writeTo(out, pretty = false)
            }
            dir.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_SAVED_DATA_BACKUPS)
                ?.forEach { it.delete() }
            val now = System.currentTimeMillis()
            context.getSharedPreferences(HEALTH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_BACKUP_MS, now)
                .apply()
            _lastBackupAtMs.value = now
            outFile
        }
    }

    /**
     * Saves a local copy of the currently installed APK so the user can roll
     * back even offline or if a newer release is broken/removed from GitHub.
     */
    suspend fun saveCurrentApkSnapshot(context: Context): Result<SavedApkBackup> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(context.applicationInfo.sourceDir)
            require(src.isFile && src.canRead()) { "Installed APK couldn't be read" }
            val dir = File(context.filesDir, APK_BACKUP_SUBDIR).apply { mkdirs() }
            val free = dir.usableSpace
            require(free >= src.length() + MIN_FREE_SPACE_BUFFER_BYTES) {
                "Not enough storage to keep a rollback APK snapshot"
            }
            val suffix = if (BuildConfig.CI_BUILD_NUMBER > 0) "-b${BuildConfig.CI_BUILD_NUMBER}" else ""
            val dest = File(dir, "previous-${BuildConfig.VERSION_NAME}$suffix.apk")
            if (!dest.isFile || dest.length() != src.length()) {
                val temp = File(dir, dest.name + PARTIAL_SUFFIX)
                src.inputStream().use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                }
                if (!temp.renameTo(dest)) {
                    temp.delete()
                    throw IOException("Couldn't save rollback APK snapshot")
                }
            }
            pruneSavedApks(dir, keepNewest = dest)
            refreshSavedBackups(context.applicationContext)
            _savedBackups.value.firstOrNull { it.file.absolutePath == dest.absolutePath }
                ?: SavedApkBackup(
                    file = dest,
                    version = BuildConfig.VERSION_NAME,
                    versionCode = currentInstalledVersionCode(context),
                    sizeBytes = dest.length(),
                    savedAtMs = dest.lastModified(),
                    isCurrentCopy = true,
                )
        }
    }

    suspend fun refreshSavedBackups(context: Context) = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, APK_BACKUP_SUBDIR)
        if (!dir.isDirectory) {
            _savedBackups.value = emptyList()
            return@withContext
        }
        val items = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".apk") }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { file ->
                val archive = runCatching {
                    context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                }.getOrNull() ?: return@mapNotNull null
                val verCode = archiveVersionCode(archive)
                val verName = archive.versionName ?: file.nameWithoutExtension
                SavedApkBackup(
                    file = file,
                    version = verName,
                    versionCode = verCode,
                    sizeBytes = file.length(),
                    savedAtMs = file.lastModified(),
                    isCurrentCopy = file.name.startsWith("previous-"),
                )
            }.orEmpty()
        _savedBackups.value = items
    }

    suspend fun deleteBackup(context: Context, backup: SavedApkBackup) = withContext(Dispatchers.IO) {
        backup.file.delete()
        refreshSavedBackups(context.applicationContext)
    }

    private fun pruneSavedApks(dir: File, keepNewest: File? = null) {
        val all = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".apk") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        if (all.size <= MAX_SAVED_APKS) return
        all.filter { it != keepNewest }
            .drop((MAX_SAVED_APKS - if (keepNewest != null) 1 else 0).coerceAtLeast(0))
            .forEach { it.delete() }
    }

    /**
     * Copies a verified APK into public Downloads so it remains accessible
     * after uninstalling the current version during a rollback.
     */
    suspend fun exportApkToDownloads(context: Context, file: File, displayName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(file.isFile) { "APK file is missing" }
                val safeName = if (displayName.endsWith(".apk", ignoreCase = true)) displayName else "$displayName.apk"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Comet Backups")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IOException("Couldn't create Downloads entry")
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    } ?: throw IOException("Couldn't write APK to Downloads")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                    "Downloads/Comet Backups/$safeName"
                } else {
                    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                    val dest = File(dir, safeName)
                    file.inputStream().use { input ->
                        FileOutputStream(dest).use { out -> input.copyTo(out) }
                    }
                    dest.absolutePath
                }
            }
        }

    fun openUninstallPrompt(context: Context) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /**
     * Hands a verified APK to the system installer.
     *
     * Before installing an upgrade, saves a safety data snapshot + a copy of
     * the currently installed APK in the background so rollback stays possible.
     * If [file] has a lower versionCode than the installed app and
     * [allowDowngradeAttempt] is false, opens [rollbackPrompt] with a guided
     * uninstall-and-reinstall flow instead of letting Android silently reject it.
     */
    fun installApk(context: Context, file: File, allowDowngradeAttempt: Boolean = false) {
        val archive = runCatching { context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) }.getOrNull()
        if (!isExpectedPackage(archive?.packageName, context.packageName)) {
            file.delete()
            _download.value = DownloadState.Failed("Downloaded APK is not ${context.packageName}")
            return
        }
        if (!verifySigningCertMatch(context, file)) {
            _download.value = DownloadState.Failed("APK signature doesn't match the installed app")
            return
        }

        val installedCode = currentInstalledVersionCode(context)
        val targetCode = archive?.let { archiveVersionCode(it) } ?: installedCode
        if (!allowDowngradeAttempt && targetCode < installedCode) {
            _rollbackPrompt.value = RollbackPrompt(
                file = file,
                targetVersion = archive?.versionName ?: file.nameWithoutExtension,
                targetVersionCode = targetCode,
                installedVersion = BuildConfig.VERSION_NAME,
                installedVersionCode = installedCode,
            )
            return
        }

        // Snapshot safety data & current working APK before upgrading.
        if (targetCode >= installedCode) {
            downloadScope.launch {
                runCatching { saveSafetyDataBackup(context.applicationContext) }
                runCatching { saveCurrentApkSnapshot(context.applicationContext) }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val opened = runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            if (opened) return
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        @Suppress("DEPRECATION")
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        runCatching { context.startActivity(installIntent) }.onFailure {
            _download.value = DownloadState.Failed(it.message ?: "Couldn't launch package installer")
        }
    }

    private fun currentInstalledVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        archiveVersionCode(info)
    }.getOrDefault(BuildConfig.VERSION_CODE.toLong())

    private fun archiveVersionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()

    internal fun isExpectedPackage(archivePackage: String?, ownPackage: String): Boolean =
        archivePackage != null && archivePackage == ownPackage

    private data class ParsedVersion(val parts: List<Int>, val isPreRelease: Boolean)

    private fun parseVersion(raw: String): ParsedVersion {
        val dash = raw.indexOf('-')
        val base = if (dash >= 0) raw.substring(0, dash) else raw
        return ParsedVersion(base.split(".").map { it.toIntOrNull() ?: 0 }, dash >= 0)
    }

    internal fun classifyRelation(
        candidateVersion: String,
        candidateBuild: Int,
        currentVersion: String,
        currentBuild: Int,
    ): ReleaseRelation = when {
        compareBuilds(candidateVersion, candidateBuild, currentVersion, currentBuild) > 0 -> ReleaseRelation.UPDATE
        compareBuilds(candidateVersion, candidateBuild, currentVersion, currentBuild) < 0 -> ReleaseRelation.ROLLBACK
        else -> ReleaseRelation.CURRENT
    }

    private fun compareBuilds(
        aVersion: String,
        aBuild: Int,
        bVersion: String,
        bBuild: Int,
    ): Int {
        if (isNewer(aVersion, bVersion)) return 1
        if (isNewer(bVersion, aVersion)) return -1
        return aBuild.compareTo(bBuild)
    }

    private fun isNewerBuild(
        latestVersion: String,
        latestBuild: Int,
        currentVersion: String,
        currentBuild: Int,
    ): Boolean = compareBuilds(latestVersion, latestBuild, currentVersion, currentBuild) > 0

    private fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest)
        val c = parseVersion(current)
        for (i in 0 until maxOf(l.parts.size, c.parts.size)) {
            val a = l.parts.getOrElse(i) { 0 }
            val b = c.parts.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return c.isPreRelease && !l.isPreRelease
    }
}
