package com.partofcosmos.lookout

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.capture.TopDotOverlayController
import com.partofcosmos.lookout.capture.RecorderUiState
import com.partofcosmos.lookout.protocol.InstantStartResult
import com.partofcosmos.lookout.protocol.LinkedProgram
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.LookoutProgram
import com.partofcosmos.lookout.protocol.ProgramPairingManager
import com.partofcosmos.lookout.protocol.SavedSession
import com.partofcosmos.lookout.protocol.SessionHistoryStore
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.ui.CodingWorkspaceApp
import com.partofcosmos.lookout.ui.CodingWorkspaceRegistry
import com.partofcosmos.lookout.ui.ConstellationMeshBackground
import com.partofcosmos.lookout.ui.InAppVideoPlayerDialog
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.LookoutPalette
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

private enum class AppTab { STUDIO, APPS, LIBRARY, CONNECT }
private enum class CaptureSource { SCREEN, REAR_CAMERA, FRONT_CAMERA }
private enum class ScreenCaptureScope { FULL_SCREEN, SINGLE_APP }
private enum class AppFilter { DEV_AND_PINNED, PINNED_ONLY, ALL_APPS }

private data class WebSheetRequest(val title: String, val url: String)
private data class VideoPlayerRequest(
    val title: String,
    val uri: Uri,
    val subtitle: String,
    val localFile: File? = null,
    val externalUrl: String? = null
)

class MainActivity : ComponentActivity() {

    private val incomingUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        handleIncomingIntent(intent)

        setContent {
            val darkScheme = darkColorScheme(
                primary = LookoutPalette.Crimson,
                onPrimary = Color.White,
                secondary = LookoutPalette.Cyan,
                background = LookoutPalette.BgCanvas,
                surface = LookoutPalette.BgElevated,
                onBackground = LookoutPalette.InkPrimary,
                onSurface = LookoutPalette.InkPrimary
            )
            MaterialTheme(colorScheme = darkScheme) {
                LookoutRootApp(
                    incomingUriFlow = incomingUri,
                    onConsumeIncomingUri = { incomingUri.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataStr = intent?.dataString ?: return
        incomingUri.value = dataStr
    }
}

@Composable
private fun LookoutRootApp(
    incomingUriFlow: MutableStateFlow<String?>,
    onConsumeIncomingUri: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder by LookoutCaptureService.state.collectAsState()
    val pendingUri by incomingUriFlow.collectAsState()

    val api = remember { LookoutApiClient() }
    val pairingManager = remember { ProgramPairingManager(context) }
    val historyStore = remember { SessionHistoryStore(context) }
    val topDotController = remember { TopDotOverlayController(context.applicationContext) }
    var topDotEnabled by remember {
        mutableStateOf(TopDotOverlayController.isEnabled(context) && Settings.canDrawOverlays(context))
    }
    val updater = remember { GitHubAutoUpdater() }

    var activeTab by remember { mutableStateOf(AppTab.STUDIO) }
    var selectedSource by remember { mutableStateOf(CaptureSource.SCREEN) }
    var screenScope by remember { mutableStateOf(ScreenCaptureScope.FULL_SCREEN) }
    var localIntervalSec by remember { mutableIntStateOf(5) }
    var sessionInput by remember { mutableStateOf("") }
    var verifiedToken by remember { mutableStateOf<String?>(null) }
    var activeProgramName by remember { mutableStateOf("Lapse") }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    var programs by remember { mutableStateOf<List<LookoutProgram>>(emptyList()) }
    var linkedPrograms by remember { mutableStateOf(pairingManager.getLinkedPrograms()) }
    var savedSessions by remember { mutableStateOf(historyStore.list()) }
    var allApps by remember { mutableStateOf<List<CodingWorkspaceApp>>(emptyList()) }
    var availableRelease by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }

    var webSheet by remember { mutableStateOf<WebSheetRequest?>(null) }
    var lightboxFrame by remember { mutableStateOf<ByteArray?>(null) }
    var videoPlayer by remember { mutableStateOf<VideoPlayerRequest?>(null) }

    var pendingScreenToken by remember { mutableStateOf<String?>(null) }
    var pendingLaunchPackage by remember { mutableStateOf<String?>(null) }
    var pendingCameraAction by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    fun showToast(msg: String) {
        toastMessage = msg
    }

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure { showToast("Could not open link: ${it.message}") }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        showToast("Copied $label")
    }

    fun shareFile(file: File, mimeType: String, chooserTitle: String) {
        if (!file.exists()) {
            showToast("File not available yet")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
        }.onFailure {
            showToast("Share failed: ${it.message}")
        }
    }

    fun shareLatestFrame() {
        val path = recorder.latestFramePath
        val file = if (!path.isNullOrBlank()) File(path) else File(context.cacheDir, "local_sessions/latest_frame.jpg")
        shareFile(file, "image/jpeg", "Share Lookout Frame")
    }

    fun openVideoInApp(videoTarget: String, title: String, frames: Int, fps: Int = 0, durationSec: Float = 0f) {
        val isLocalFilePath = !videoTarget.startsWith("http://") && !videoTarget.startsWith("https://")
        if (isLocalFilePath) {
            val file = File(videoTarget.removePrefix("file://"))
            if (!file.exists()) {
                showToast("Local MP4 file no longer exists")
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sub = buildString {
                if (frames > 0) append("$frames frames")
                if (fps > 0) append(" \u00B7 ${fps}fps")
                if (durationSec > 0f) append(" \u00B7 %.1fs".format(durationSec))
                append(" \u00B7 LOOPING")
            }
            videoPlayer = VideoPlayerRequest(
                title = title,
                uri = uri,
                subtitle = sub,
                localFile = file
            )
        } else {
            val sub = buildString {
                if (frames > 0) append("$frames frames \u00B7 ")
                append("CLOUD MP4 \u00B7 LOOPING")
            }
            videoPlayer = VideoPlayerRequest(
                title = title,
                uri = Uri.parse(videoTarget),
                subtitle = sub,
                externalUrl = videoTarget
            )
        }
    }

    fun launchWorkspacePackage(pkg: String) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        } else {
            showToast("App not installed: $pkg")
        }
    }

    fun reloadInstalledApps() {
        scope.launch {
            allApps = withContext(Dispatchers.IO) {
                CodingWorkspaceRegistry.discoverWorkspaces(context)
            }
        }
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val token = pendingScreenToken
        val launchPkg = pendingLaunchPackage
        pendingScreenToken = null
        pendingLaunchPackage = null

        if (result.resultCode == Activity.RESULT_OK && result.data != null && token != null) {
            val intent = Intent(context, LookoutCaptureService::class.java).apply {
                action = LookoutCaptureService.ACTION_START_SCREEN
                putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
                putExtra(LookoutCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(LookoutCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
            }
            ContextCompat.startForegroundService(context, intent)
            val scopeLabel = if (screenScope == ScreenCaptureScope.FULL_SCREEN) "Full Screen" else "Single App"
            val modeLabel = if (LookoutApiClient.isLocalToken(token)) "Local (${localIntervalSec}s)" else activeProgramName
            showToast("$scopeLabel live \u00B7 $modeLabel")
            if (!launchPkg.isNullOrBlank()) {
                scope.launch {
                    delay(350L)
                    launchWorkspacePackage(launchPkg)
                }
            }
        } else {
            showToast("Screen capture permission cancelled")
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingCameraAction
        pendingCameraAction = null
        if (granted && pending != null) {
            val (token, useFront) = pending
            val intent = Intent(context, LookoutCaptureService::class.java).apply {
                action = LookoutCaptureService.ACTION_START_CAMERA
                putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
                putExtra(LookoutCaptureService.EXTRA_USE_FRONT_CAMERA, useFront)
                putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
            }
            ContextCompat.startForegroundService(context, intent)
            showToast("Camera timelapse live")
        } else if (!granted) {
            showToast("Camera permission denied")
        }
    }

    fun launchCaptureWithToken(token: String, launchPkgAfter: String? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        when (selectedSource) {
            CaptureSource.SCREEN -> {
                pendingScreenToken = token
                pendingLaunchPackage = launchPkgAfter
                val mpm = context.getSystemService(MediaProjectionManager::class.java)
                val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val config = if (screenScope == ScreenCaptureScope.FULL_SCREEN) {
                        MediaProjectionConfig.createConfigForDefaultDisplay()
                    } else {
                        MediaProjectionConfig.createConfigForUserChoice()
                    }
                    mpm.createScreenCaptureIntent(config)
                } else {
                    mpm.createScreenCaptureIntent()
                }
                mediaProjectionLauncher.launch(captureIntent)
            }
            CaptureSource.REAR_CAMERA, CaptureSource.FRONT_CAMERA -> {
                val useFront = selectedSource == CaptureSource.FRONT_CAMERA
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    val intent = Intent(context, LookoutCaptureService::class.java).apply {
                        action = LookoutCaptureService.ACTION_START_CAMERA
                        putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
                        putExtra(LookoutCaptureService.EXTRA_USE_FRONT_CAMERA, useFront)
                        putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
                    }
                    ContextCompat.startForegroundService(context, intent)
                    showToast("Camera timelapse live")
                } else {
                    pendingCameraAction = token to useFront
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }

    fun startLocalOfflineSession(launchPkgAfter: String? = null) {
        val localToken = LookoutApiClient.generateLocalToken()
        verifiedToken = localToken
        activeProgramName = "Local Studio"
        launchCaptureWithToken(localToken, launchPkgAfter)
    }

    fun verifyAndLoadSession(rawInput: String, programName: String = activeProgramName) {
        val token = LookoutApiClient.extractToken(rawInput)
        if (token == null) {
            showToast("Invalid Lookout session link or token")
            return
        }
        if (LookoutApiClient.isLocalToken(token)) {
            verifiedToken = token
            activeProgramName = "Local Studio"
            return
        }
        scope.launch {
            isBusy = true
            runCatching { api.getSession(token) }
                .onSuccess { info ->
                    verifiedToken = token
                    activeProgramName = programName
                    LookoutCaptureService.updateFromExternalSession(token, info)
                    savedSessions = historyStore.upsert(token, programName, info)
                    showToast("Session ready (${info.status.raw.uppercase()})")
                }
                .onFailure { err ->
                    showToast("Session lookup failed: ${err.message}")
                }
            isBusy = false
        }
    }

    fun refreshActiveSessionStatus() {
        val token = recorder.token.ifBlank { verifiedToken.orEmpty() }
        if (token.isBlank() || LookoutApiClient.isLocalToken(token)) return
        scope.launch {
            isBusy = true
            runCatching {
                val info = api.getSessionStatus(token)
                val videoUrl = info.videoUrl ?: if (info.status == SessionLifecycleStatus.COMPLETE) {
                    runCatching { api.getVideoUrl(token) }.getOrNull()
                } else null
                info.copy(videoUrl = videoUrl ?: info.videoUrl)
            }.onSuccess { updated ->
                LookoutCaptureService.updateFromExternalSession(token, updated)
                savedSessions = historyStore.upsert(token, activeProgramName, updated)
                showToast(
                    when (updated.status) {
                        SessionLifecycleStatus.COMPLETE -> "Cloud timelapse ready!"
                        SessionLifecycleStatus.COMPILING -> "Still compiling on server..."
                        SessionLifecycleStatus.FAILED -> "Server compilation failed"
                        else -> "Status: ${updated.status.raw.uppercase()}"
                    }
                )
            }.onFailure { err ->
                showToast("Refresh failed: ${err.message}")
            }
            isBusy = false
        }
    }

    fun handlePairCallback(callbackRaw: String) {
        scope.launch {
            isBusy = true
            val res = pairingManager.completePairing(callbackRaw)
            res.onSuccess { linked ->
                linkedPrograms = pairingManager.getLinkedPrograms()
                webSheet = null
                showToast("Paired ${linked.displayName} \u2014 Instant Start ready")
            }.onFailure { err ->
                showToast("Pairing failed: ${err.message}")
            }
            isBusy = false
        }
    }

    fun triggerInstantStart(program: LookoutProgram, launchPkgAfter: String? = null) {
        scope.launch {
            isBusy = true
            when (val res = pairingManager.instantStartSession(program, api)) {
                is InstantStartResult.Started -> {
                    verifiedToken = res.sessionToken
                    activeProgramName = program.displayName
                    LookoutCaptureService.updateFromExternalSession(res.sessionToken, res.sessionInfo)
                    savedSessions = historyStore.upsert(res.sessionToken, program.displayName, res.sessionInfo)
                    launchCaptureWithToken(res.sessionToken, launchPkgAfter)
                }
                is InstantStartResult.NeedsRePair -> {
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    if (program.isLinkable) {
                        val pairUri = pairingManager.beginPairing(program)
                        webSheet = WebSheetRequest("Connect ${program.displayName}", pairUri.toString())
                    } else {
                        showToast(res.reason)
                    }
                }
                is InstantStartResult.Failed -> {
                    showToast(res.message)
                }
            }
            isBusy = false
        }
    }

    fun startRecordingForWorkspace(pkg: String? = null) {
        val currentToken = recorder.token.ifBlank { verifiedToken.orEmpty() }
        val isActiveOrPaused = recorder.status == SessionLifecycleStatus.ACTIVE ||
            recorder.status == SessionLifecycleStatus.PAUSED
        if (isActiveOrPaused && pkg != null) {
            launchWorkspacePackage(pkg)
            return
        }
        val firstLinked = programs.firstOrNull { pairingManager.isLinked(it.name) }
        when {
            currentToken.isNotBlank() && recorder.status == SessionLifecycleStatus.PENDING -> {
                launchCaptureWithToken(currentToken, pkg)
            }
            firstLinked != null -> {
                triggerInstantStart(firstLinked, pkg)
            }
            else -> {
                startLocalOfflineSession(pkg)
            }
        }
    }

    // Boot discovery: installed apps, Lookout programs, GitHub releases
    LaunchedEffect(Unit) {
        launch {
            allApps = withContext(Dispatchers.IO) {
                CodingWorkspaceRegistry.discoverWorkspaces(context)
            }
        }
        launch {
            runCatching { pairingManager.fetchPrograms() }
                .onSuccess { programs = it }
        }
        launch {
            runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                .onSuccess { availableRelease = it }
        }
    }

    // Persist session updates to Library automatically (including local MP4 path!)
    LaunchedEffect(recorder.token, recorder.status, recorder.screenshotCount, recorder.compiledVideoUrl, recorder.localMp4Path) {
        if (recorder.token.isNotBlank() && recorder.status != SessionLifecycleStatus.IDLE) {
            savedSessions = historyStore.upsert(
                token = recorder.token,
                programName = if (recorder.isLocalMode) "Local Studio" else activeProgramName,
                info = com.partofcosmos.lookout.protocol.SessionInfo(
                    status = recorder.status,
                    trackedSeconds = recorder.trackedSeconds,
                    screenshotCount = recorder.screenshotCount,
                    videoUrl = recorder.compiledVideoUrl ?: recorder.localMp4Path,
                    redirectUrl = recorder.redirectUrl
                )
            )
        }
    }

    LaunchedEffect(pendingUri) {
        val uri = pendingUri ?: return@LaunchedEffect
        onConsumeIncomingUri()
        if (ProgramPairingManager.parsePairCallback(uri) != null) {
            handlePairCallback(uri)
        } else if (LookoutApiClient.extractToken(uri) != null) {
            sessionInput = uri
            activeTab = AppTab.STUDIO
            verifyAndLoadSession(uri)
        }
    }

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(4_500L)
            toastMessage = null
        }
    }

    val accentColor = when (recorder.status) {
        SessionLifecycleStatus.ACTIVE -> LookoutPalette.Crimson
        SessionLifecycleStatus.PAUSED -> LookoutPalette.Amber
        SessionLifecycleStatus.COMPLETE -> LookoutPalette.Mint
        else -> LookoutPalette.Cyan
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ConstellationMeshBackground(accentColor = accentColor)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            LaunchedEffect(topDotEnabled, recorder.status, recorder.displaySeconds, recorder.screenshotCount) {
                if (topDotEnabled && Settings.canDrawOverlays(context)) {
                    topDotController.showOrUpdate(recorder)
                } else {
                    topDotController.hide()
                }
            }

            YumaTopHeader(
                topDotEnabled = topDotEnabled,
                onToggleTopDot = {
                    if (!Settings.canDrawOverlays(context)) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                        showToast("Grant 'Appear on top' then tap DOT again")
                    } else {
                        val next = !topDotEnabled
                        TopDotOverlayController.setEnabled(context, next)
                        topDotEnabled = next
                        if (next) {
                            topDotController.showOrUpdate(recorder)
                            showToast("Top Dot Controller ON — tap dot to expand")
                        } else {
                            topDotController.hide()
                            showToast("Top Dot Controller OFF")
                        }
                    }
                },
                status = recorder.status,
                linkedCount = linkedPrograms.size,
                isLocalMode = recorder.isLocalMode,
                orientationLabel = recorder.orientationLabel,
                onAvatarClick = { activeTab = AppTab.CONNECT }
            )

            val bannerText = toastMessage ?: recorder.lastError
            if (!bannerText.isNullOrBlank()) {
                val isError = toastMessage == null && recorder.lastError != null
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isError) LookoutPalette.CrimsonDim else LookoutPalette.CyanDim,
                    border = BorderStroke(
                        1.dp,
                        if (isError) LookoutPalette.Crimson.copy(alpha = 0.55f)
                        else LookoutPalette.Cyan.copy(alpha = 0.45f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = bannerText,
                            color = LookoutPalette.InkPrimary,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (toastMessage != null) {
                            Text(
                                text = "Dismiss",
                                color = LookoutPalette.Cyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(start = 10.dp)
                                    .clickable { toastMessage = null }
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when (activeTab) {
                    AppTab.STUDIO -> StudioTab(
                        recorder = recorder,
                        selectedSource = selectedSource,
                        onSelectSource = { selectedSource = it },
                        screenScope = screenScope,
                        onSelectScreenScope = { screenScope = it },
                        localIntervalSec = localIntervalSec,
                        onSelectLocalInterval = { localIntervalSec = it },
                        programs = programs,
                        linkedPrograms = linkedPrograms,
                        quickApps = allApps.filter { it.isPinned || it.isDevPriority }.take(6),
                        isBusy = isBusy,
                        onInstantStart = { prog -> triggerInstantStart(prog) },
                        onStartLocal = { startLocalOfflineSession() },
                        onStartVerified = {
                            val tok = verifiedToken ?: recorder.token
                            if (tok.isNotBlank()) launchCaptureWithToken(tok)
                        },
                        onPause = { LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_PAUSE) },
                        onResume = { LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_RESUME) },
                        onStop = { LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP) },
                        onRefreshStatus = { refreshActiveSessionStatus() },
                        onOpenLightbox = { lightboxFrame = it },
                        onShareFrame = { shareLatestFrame() },
                        onWatchMp4 = { target ->
                            openVideoInApp(
                                videoTarget = target,
                                title = if (recorder.isLocalMode) "Local Timelapse" else "Lookout Timelapse",
                                frames = recorder.screenshotCount,
                                fps = recorder.encodedFps,
                                durationSec = recorder.encodedDurationSec
                            )
                        },
                        onSaveMp4ToGallery = { path ->
                            scope.launch {
                                val ok = LocalTimelapseEncoder.saveMp4ToGallery(
                                    context,
                                    File(path),
                                    "Lookout_${recorder.token.takeLast(6)}"
                                )
                                showToast(if (ok) "Saved MP4 to Movies/Lookout" else "Could not save to Gallery")
                            }
                        },
                        onOpenPublishSheet = { url -> webSheet = WebSheetRequest("Publish Timelapse", url) },
                        onCopyLink = { copyToClipboard("Timelapse URL", it) },
                        onRecordAndLaunchApp = { app -> startRecordingForWorkspace(app.packageName) },
                        onGoToConnect = { activeTab = AppTab.CONNECT },
                        onGoToAllApps = { activeTab = AppTab.APPS }
                    )

                    AppTab.APPS -> AllAppsWorkspaceTab(
                        apps = allApps,
                        recorder = recorder,
                        hasLinkedCloud = linkedPrograms.isNotEmpty(),
                        onRecordAndLaunch = { app -> startRecordingForWorkspace(app.packageName) },
                        onStartLocalRecordAndLaunch = { app -> startLocalOfflineSession(app.packageName) },
                        onLaunchOnly = { app -> launchWorkspacePackage(app.packageName) },
                        onTogglePin = { app ->
                            CodingWorkspaceRegistry.togglePin(context, app.packageName)
                            reloadInstalledApps()
                            showToast(if (app.isPinned) "Unpinned ${app.displayName}" else "Pinned ${app.displayName} to Studio")
                        },
                        onRefreshApps = {
                            reloadInstalledApps()
                            showToast("Refreshed installed apps")
                        }
                    )

                    AppTab.LIBRARY -> LibraryTab(
                        sessions = savedSessions,
                        onOpenVideo = { s, url ->
                            openVideoInApp(
                                videoTarget = url,
                                title = "${s.programName} #${s.token.takeLast(6).uppercase()}",
                                frames = s.screenshotCount
                            )
                        },
                        onPublish = { url -> webSheet = WebSheetRequest("Publish Timelapse", url) },
                        onCopyUrl = { copyToClipboard("Video URL", it) },
                        onDelete = { token ->
                            savedSessions = historyStore.remove(token)
                            showToast("Removed from Library")
                        }
                    )

                    AppTab.CONNECT -> ConnectTab(
                        programs = programs,
                        linkedPrograms = linkedPrograms,
                        sessionInput = sessionInput,
                        onSessionInputChange = { sessionInput = it },
                        isBusy = isBusy,
                        availableRelease = availableRelease,
                        updateDownloading = updateDownloading,
                        onPairProgram = { prog ->
                            val uri = pairingManager.beginPairing(prog)
                            webSheet = WebSheetRequest("Pair ${prog.displayName}", uri.toString())
                        },
                        onOpenWebProgram = { prog ->
                            webSheet = WebSheetRequest(prog.displayName, prog.newSessionUrl)
                        },
                        onUnlinkProgram = { name ->
                            scope.launch {
                                pairingManager.unlinkProgram(name)
                                linkedPrograms = pairingManager.getLinkedPrograms()
                                showToast("Unlinked $name")
                            }
                        },
                        onLoadManualSession = {
                            verifyAndLoadSession(sessionInput, "Manual Session")
                            activeTab = AppTab.STUDIO
                        },
                        topDotEnabled = topDotEnabled,
                        onToggleTopDot = {
                            if (!Settings.canDrawOverlays(context)) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                showToast("Grant 'Appear on top' then tap again")
                            } else {
                                val next = !topDotEnabled
                                TopDotOverlayController.setEnabled(context, next)
                                topDotEnabled = next
                                if (next) {
                                    topDotController.showOrUpdate(recorder)
                                    showToast("Top Cutout Dot ON \u2014 tap dot to expand")
                                } else {
                                    topDotController.hide()
                                    showToast("Top Cutout Dot OFF")
                                }
                            }
                        },
                        onStartLocalStudio = {
                            startLocalOfflineSession()
                            activeTab = AppTab.STUDIO
                        },
                        onInstallUpdate = { rel ->
                            scope.launch {
                                updateDownloading = true
                                val ok = runCatching { updater.downloadAndTriggerInstall(context, rel) }.isSuccess
                                updateDownloading = false
                                if (!ok) showToast("Update download failed")
                            }
                        }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(116.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xCC06090B),
                            Color(0xF506090B)
                        )
                    )
                )
        )

        YumaFloatingNavDock(
            activeTab = activeTab,
            hasLinked = linkedPrograms.isNotEmpty(),
            onSelectTab = { activeTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    webSheet?.let { req ->
        InAppWebSheet(
            title = req.title,
            initialUrl = req.url,
            onPairCallback = { cb -> handlePairCallback(cb) },
            onSessionLink = { link ->
                webSheet = null
                sessionInput = link
                verifyAndLoadSession(link)
                activeTab = AppTab.STUDIO
            },
            onOpenExternal = { ext -> openExternalUrl(ext) },
            onDismiss = { webSheet = null }
        )
    }

    lightboxFrame?.let { bytes ->
        FullScreenFrameLightbox(
            jpegBytes = bytes,
            onShare = { shareLatestFrame() },
            onDismiss = { lightboxFrame = null }
        )
    }

    videoPlayer?.let { vp ->
        InAppVideoPlayerDialog(
            title = vp.title,
            videoUri = vp.uri,
            subtitle = vp.subtitle,
            canSaveToGallery = vp.localFile != null,
            onSaveToGallery = vp.localFile?.let { f ->
                {
                    scope.launch {
                        val ok = LocalTimelapseEncoder.saveMp4ToGallery(
                            context,
                            f,
                            "Lookout_${System.currentTimeMillis()}"
                        )
                        showToast(if (ok) "Saved to Movies/Lookout" else "Gallery save failed")
                    }
                }
            },
            onShareVideo = vp.localFile?.let { f ->
                { shareFile(f, "video/mp4", "Share Lookout Timelapse") }
            },
            onOpenExternal = vp.externalUrl?.let { ext -> { openExternalUrl(ext) } },
            onDismiss = { videoPlayer = null }
        )
    }
}

@Composable
private fun YumaTopHeader(
    topDotEnabled: Boolean,
    onToggleTopDot: () -> Unit,
    status: SessionLifecycleStatus,
    linkedCount: Int,
    isLocalMode: Boolean,
    orientationLabel: String,
    onAvatarClick: () -> Unit
) {
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
    }
    val (statusLabel, statusColor, statusBg) = when (status) {
        SessionLifecycleStatus.ACTIVE -> Triple("LIVE", LookoutPalette.Crimson, LookoutPalette.CrimsonDim)
        SessionLifecycleStatus.PAUSED -> Triple("PAUSED", LookoutPalette.Amber, LookoutPalette.AmberDim)
        SessionLifecycleStatus.COMPILING, SessionLifecycleStatus.STOPPED ->
            Triple("COMPILING", LookoutPalette.Cyan, LookoutPalette.CyanDim)
        SessionLifecycleStatus.COMPLETE -> Triple("READY", LookoutPalette.Mint, LookoutPalette.MintDim)
        else -> Triple("IDLE", LookoutPalette.InkSecondary, LookoutPalette.BgSurface)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = greeting,
                    color = LookoutPalette.InkPrimary,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )

            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    isLocalMode -> "Lookout \u00B7 Local Studio \u00B7 $orientationLabel"
                    linkedCount > 0 -> "Lookout \u00B7 Paired ($linkedCount) \u00B7 Auto-Rotate"
                    else -> "Lookout \u00B7 Full-Screen Timelapse Studio"
                },
                color = LookoutPalette.InkSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = statusBg,
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.6.dp,
                        brush = Brush.linearGradient(
                            listOf(LookoutPalette.Cyan, LookoutPalette.Crimson)
                        ),
                        shape = CircleShape
                    )
                    .clickable(onClick = onAvatarClick)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.lookout_mascot),
                    contentDescription = "Lookout Mascot",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun StudioTab(
    recorder: RecorderUiState,
    selectedSource: CaptureSource,
    onSelectSource: (CaptureSource) -> Unit,
    screenScope: ScreenCaptureScope,
    onSelectScreenScope: (ScreenCaptureScope) -> Unit,
    localIntervalSec: Int,
    onSelectLocalInterval: (Int) -> Unit,
    programs: List<LookoutProgram>,
    linkedPrograms: List<LinkedProgram>,
    quickApps: List<CodingWorkspaceApp>,
    isBusy: Boolean,
    onInstantStart: (LookoutProgram) -> Unit,
    onStartLocal: () -> Unit,
    onStartVerified: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onRefreshStatus: () -> Unit,
    onOpenLightbox: (ByteArray) -> Unit,
    onShareFrame: () -> Unit,
    onWatchMp4: (String) -> Unit,
    onSaveMp4ToGallery: (String) -> Unit,
    onOpenPublishSheet: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onRecordAndLaunchApp: (CodingWorkspaceApp) -> Unit,
    onGoToConnect: () -> Unit,
    onGoToAllApps: () -> Unit
) {
    val isLive = recorder.status == SessionLifecycleStatus.ACTIVE
    val isPaused = recorder.status == SessionLifecycleStatus.PAUSED
    val isRecording = isLive || isPaused
    val isPostStop = recorder.status == SessionLifecycleStatus.STOPPED ||
        recorder.status == SessionLifecycleStatus.COMPILING ||
        recorder.status == SessionLifecycleStatus.COMPLETE ||
        recorder.status == SessionLifecycleStatus.FAILED

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Primary Studio Monitor Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = LookoutPalette.GlassCard,
                border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            val telemetryLine = buildString {
                                append(recorder.status.raw.uppercase())
                                append(" \u00B7 ")
                                append(if (recorder.isLocalMode) "LOCAL ${recorder.localIntervalSec}s" else recorder.mode.name)
                                recorder.lastUploadLatencyMs?.let { append(" \u00B7 ${it}ms") }
                            }
                            Text(
                                text = telemetryLine,
                                color = LookoutPalette.InkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = SessionTimerRatchet.formatDuration(recorder.displaySeconds),
                                color = LookoutPalette.InkPrimary,
                                fontSize = 42.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = (-1).sp
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = LookoutPalette.BgSurface,
                            border = BorderStroke(
                                1.5.dp,
                                if (isLive) LookoutPalette.Crimson.copy(alpha = 0.7f) else LookoutPalette.BorderHairline
                            ),
                            modifier = Modifier.size(62.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = if (isLive) "${recorder.nextCaptureRemainingSec}s" else "--",
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "NEXT",
                                    color = LookoutPalette.InkMuted,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    val previewBitmap = remember(recorder.latestPreviewJpeg) {
                        recorder.latestPreviewJpeg?.let { bytes ->
                            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 330.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF050709))
                            .border(1.dp, LookoutPalette.BorderHairline, RoundedCornerShape(16.dp))
                            .clickable(enabled = recorder.latestPreviewJpeg != null) {
                                recorder.latestPreviewJpeg?.let(onOpenLightbox)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap,
                                contentDescription = "Live Full Screen Capture",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 210.dp, max = 330.dp)
                            )
                            if (recorder.latestFrameWidth > 0 && recorder.latestFrameHeight > 0) {
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(10.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xB306090B)
                                ) {
                                    Text(
                                        text = "${recorder.latestFrameWidth}\u00D7${recorder.latestFrameHeight} \u00B7 ${recorder.orientationLabel}",
                                        color = LookoutPalette.Cyan,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp),
                                shape = CircleShape,
                                color = Color(0xB306090B)
                            ) {
                                Icon(
                                    imageVector = LookoutIcons.ExpandFull,
                                    contentDescription = "Fullscreen Preview",
                                    tint = LookoutPalette.InkPrimary,
                                    modifier = Modifier
                                        .padding(7.dp)
                                        .size(16.dp)
                                )
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = LookoutIcons.ScreenDisplay,
                                    contentDescription = null,
                                    tint = LookoutPalette.Cyan.copy(alpha = 0.7f),
                                    modifier = Modifier.size(34.dp)
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Full-Screen Auto-Rotate Monitor",
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Adapts live between portrait & landscape and stitches playable MP4s.",
                                    color = LookoutPalette.InkSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    if (recorder.recentFrames.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(recorder.recentFrames) { index, frameBytes ->
                                val thumb = remember(frameBytes) {
                                    runCatching { BitmapFactory.decodeByteArray(frameBytes, 0, frameBytes.size)?.asImageBitmap() }.getOrNull()
                                }
                                if (thumb != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 58.dp, height = 84.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF050709))
                                            .border(
                                                width = if (index == 0) 1.5.dp else 1.dp,
                                                color = if (index == 0) LookoutPalette.Cyan else LookoutPalette.BorderHairline,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable { onOpenLightbox(frameBytes) }
                                    ) {
                                        Image(
                                            bitmap = thumb,
                                            contentDescription = "Captured frame",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatTile(
                            label = "FRAMES",
                            value = recorder.screenshotCount.toString(),
                            modifier = Modifier.weight(1f)
                        )
                        StatTile(
                            label = if (recorder.isLocalMode) "RECORDED" else "CREDITED",
                            value = "${recorder.trackedSeconds}s",
                            modifier = Modifier.weight(1f)
                        )
                        StatTile(
                            label = "SESSION",
                            value = if (recorder.token.isBlank()) "\u2014" else recorder.token.takeLast(6).uppercase(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 2. Capture Source, Scope & Local Cadence Controls
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SourceChip(
                            label = "Screen",
                            icon = LookoutIcons.ScreenDisplay,
                            selected = selectedSource == CaptureSource.SCREEN,
                            enabled = !isRecording,
                            onClick = { onSelectSource(CaptureSource.SCREEN) },
                            modifier = Modifier.weight(1f)
                        )
                        SourceChip(
                            label = "Rear Cam",
                            icon = LookoutIcons.CameraLens,
                            selected = selectedSource == CaptureSource.REAR_CAMERA,
                            enabled = !isRecording,
                            onClick = { onSelectSource(CaptureSource.REAR_CAMERA) },
                            modifier = Modifier.weight(1f)
                        )
                        SourceChip(
                            label = "Front Cam",
                            icon = LookoutIcons.CameraLens,
                            selected = selectedSource == CaptureSource.FRONT_CAMERA,
                            enabled = !isRecording,
                            onClick = { onSelectSource(CaptureSource.FRONT_CAMERA) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (selectedSource == CaptureSource.SCREEN) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ScopeToggleChip(
                            label = "Entire Screen (Default)",
                            selected = screenScope == ScreenCaptureScope.FULL_SCREEN,
                            enabled = !isRecording,
                            onClick = { onSelectScreenScope(ScreenCaptureScope.FULL_SCREEN) },
                            modifier = Modifier.weight(1f)
                        )
                        ScopeToggleChip(
                            label = "Single App",
                            selected = screenScope == ScreenCaptureScope.SINGLE_APP,
                            enabled = !isRecording,
                            onClick = { onSelectScreenScope(ScreenCaptureScope.SINGLE_APP) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Local Studio capture cadence selector
                if (!isRecording) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Local Speed:",
                            color = LookoutPalette.InkSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        listOf(2, 5, 10, 30).forEach { sec ->
                            ScopeToggleChip(
                                label = "${sec}s",
                                selected = localIntervalSec == sec,
                                enabled = true,
                                onClick = { onSelectLocalInterval(sec) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // 3. Primary Action Controls
        item {
            if (isRecording) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = if (isPaused) onResume else onPause,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = LookoutPalette.BgElevated,
                            contentColor = LookoutPalette.InkPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                    ) {
                        Icon(
                            imageVector = if (isPaused) LookoutIcons.Play else LookoutIcons.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isPaused) "Resume" else "Pause",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }

                    Button(
                        onClick = onStop,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                    ) {
                        Icon(
                            imageVector = LookoutIcons.StopSquare,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (recorder.isLocalMode) "Stop & Render MP4" else "Stop & Compile",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                val primaryLinkedProgram = programs.firstOrNull { p ->
                    linkedPrograms.any { it.program == p.name }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (recorder.status == SessionLifecycleStatus.PENDING && recorder.token.isNotBlank()) {
                        Button(
                            onClick = onStartVerified,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                        ) {
                            Icon(LookoutIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Start Loaded Session", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    } else if (primaryLinkedProgram != null) {
                        Button(
                            onClick = { onInstantStart(primaryLinkedProgram) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                        ) {
                            Icon(LookoutIcons.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isBusy) "Starting ${primaryLinkedProgram.displayName}..."
                                else "Instant Record (${primaryLinkedProgram.displayName})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    } else {
                        Button(
                            onClick = onGoToConnect,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                        ) {
                            Icon(LookoutIcons.PlugConnect, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Connect Lapse / Server", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }

                    OutlinedButton(
                        onClick = onStartLocal,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = LookoutPalette.CyanDim.copy(alpha = 0.55f),
                            contentColor = LookoutPalette.InkPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(
                            LookoutIcons.RecordLens,
                            contentDescription = null,
                            tint = LookoutPalette.Cyan,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Record Locally (${localIntervalSec}s \u00B7 On-Device MP4)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }

        // 4. Compilation, Built-In MP4 Player & Publish Panel
        if (isPostStop && recorder.token.isNotBlank()) {
            item {
                CompilationStatusCard(
                    recorder = recorder,
                    isBusy = isBusy,
                    onRefreshStatus = onRefreshStatus,
                    onPublish = { url -> onOpenPublishSheet(url) },
                    onWatchMp4 = onWatchMp4,
                    onSaveMp4ToGallery = onSaveMp4ToGallery,
                    onCopyVideo = { onCopyLink(it) },
                    onShareFrame = onShareFrame
                )
            }
        }

        // 5. Yuma-style 2-Column Quick Record & Launch Grid (Pinned + Dev Apps with real icons!)
        if (quickApps.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Quick Record & Launch",
                            color = LookoutPalette.InkPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "All Apps \u2192",
                            color = LookoutPalette.Cyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(onClick = onGoToAllApps)
                        )
                    }
                    val rows = quickApps.chunked(2)
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { app ->
                                YumaCompactWorkspaceTile(
                                    app = app,
                                    onClick = { onRecordAndLaunchApp(app) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompilationStatusCard(
    recorder: RecorderUiState,
    isBusy: Boolean,
    onRefreshStatus: () -> Unit,
    onPublish: (String) -> Unit,
    onWatchMp4: (String) -> Unit,
    onSaveMp4ToGallery: (String) -> Unit,
    onCopyVideo: (String) -> Unit,
    onShareFrame: () -> Unit
) {
    val isComplete = recorder.status == SessionLifecycleStatus.COMPLETE
    val isCompiling = recorder.status == SessionLifecycleStatus.COMPILING ||
        recorder.status == SessionLifecycleStatus.STOPPED ||
        recorder.isCompilingPollActive
    val isShortCloudClip = !recorder.isLocalMode && (recorder.screenshotCount < 2 || recorder.trackedSeconds < 60)

    // Prefer local stitched MP4 when present so Watch MP4 ALWAYS loops smoothly in-app!
    val playableMp4 = recorder.localMp4Path ?: recorder.compiledVideoUrl

    val borderCol = when {
        isComplete || playableMp4 != null -> LookoutPalette.Mint.copy(alpha = 0.5f)
        recorder.status == SessionLifecycleStatus.FAILED -> LookoutPalette.Crimson.copy(alpha = 0.55f)
        else -> LookoutPalette.Cyan.copy(alpha = 0.45f)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = LookoutPalette.GlassCard,
        border = BorderStroke(1.dp, borderCol)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isCompiling && !isComplete && !recorder.isLocalMode) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = LookoutPalette.Cyan
                        )
                    } else {
                        Icon(
                            imageVector = LookoutIcons.CheckCircle,
                            contentDescription = null,
                            tint = if (isComplete || playableMp4 != null) LookoutPalette.Mint else LookoutPalette.Amber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = when {
                                recorder.isLocalMode && playableMp4 != null -> "MP4 Ready (${recorder.screenshotCount} frames \u00B7 %.1fs)".format(recorder.encodedDurationSec)
                                recorder.isLocalMode -> "Local Session Saved (${recorder.screenshotCount} frames)"
                                isComplete -> "Timelapse Compiled & Ready"
                                recorder.status == SessionLifecycleStatus.FAILED -> "Cloud Compilation Failed"
                                else -> "Compiling on Cloud Server..."
                            },
                            color = LookoutPalette.InkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (recorder.encodedFps > 0) {
                            Text(
                                text = "On-device H.264 MP4 rendered @ ${recorder.encodedFps}fps",
                                color = LookoutPalette.Cyan,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            if (isShortCloudClip) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = LookoutPalette.AmberDim,
                    border = BorderStroke(1.dp, LookoutPalette.Amber.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Short cloud clip (${recorder.screenshotCount} frame(s), ${recorder.trackedSeconds}s credited). Lapse needs 60s+ to compile on cloud, but your local MP4 is ready below.",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Primary Watch MP4 button (opens looping In-App Video Player!)
            if (!playableMp4.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onWatchMp4(playableMp4) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Mint),
                        modifier = Modifier
                            .weight(1.2f)
                            .height(48.dp)
                    ) {
                        Icon(LookoutIcons.Play, contentDescription = null, tint = Color(0xFF04140D), modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Watch MP4", color = Color(0xFF04140D), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    if (!recorder.localMp4Path.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onSaveMp4ToGallery(recorder.localMp4Path) },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, LookoutPalette.Mint.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Save Gallery", color = LookoutPalette.Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (!recorder.isLocalMode) {
                if (isComplete && !recorder.redirectUrl.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onPublish(recorder.redirectUrl) },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Icon(LookoutIcons.ExternalLink, contentDescription = null, tint = LookoutPalette.Cyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Publish to Lapse (In-App)", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRefreshStatus,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Icon(LookoutIcons.Refresh, contentDescription = null, tint = LookoutPalette.Cyan, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh Cloud", color = LookoutPalette.Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        if (!recorder.redirectUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onPublish(recorder.redirectUrl) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Text("Lapse Panel", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!recorder.compiledVideoUrl.isNullOrBlank() && recorder.compiledVideoUrl.startsWith("http")) {
                    OutlinedButton(
                        onClick = { onCopyVideo(recorder.compiledVideoUrl) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkSecondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Copy Cloud Link", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                    }
                }
                OutlinedButton(
                    onClick = onShareFrame,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(LookoutIcons.Share, contentDescription = null, tint = LookoutPalette.Cyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Share Frame", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun AllAppsWorkspaceTab(
    apps: List<CodingWorkspaceApp>,
    recorder: RecorderUiState,
    hasLinkedCloud: Boolean,
    onRecordAndLaunch: (CodingWorkspaceApp) -> Unit,
    onStartLocalRecordAndLaunch: (CodingWorkspaceApp) -> Unit,
    onLaunchOnly: (CodingWorkspaceApp) -> Unit,
    onTogglePin: (CodingWorkspaceApp) -> Unit,
    onRefreshApps: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AppFilter.DEV_AND_PINNED) }

    val filteredApps = remember(apps, searchQuery, filter) {
        val q = searchQuery.trim().lowercase()
        apps.filter { app ->
            val matchesQuery = q.isBlank() ||
                app.displayName.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q) ||
                app.category.lowercase().contains(q)
            val matchesFilter = when {
                q.isNotBlank() -> true // Searching searches ALL installed apps!
                filter == AppFilter.DEV_AND_PINNED -> app.isPinned || app.isDevPriority
                filter == AppFilter.PINNED_ONLY -> app.isPinned
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Record Any App (${apps.size})",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Pin any code editor, browser, or creative app to Studio.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onRefreshApps) {
                    Icon(LookoutIcons.Refresh, contentDescription = "Refresh", tint = LookoutPalette.Cyan)
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = { Text("Search all installed apps (Termux, Code Studio, Chrome...)", color = LookoutPalette.InkMuted, fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LookoutPalette.Cyan,
                    unfocusedBorderColor = LookoutPalette.BorderHairline,
                    focusedTextColor = LookoutPalette.InkPrimary,
                    unfocusedTextColor = LookoutPalette.InkPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ScopeToggleChip(
                    label = "Code & Dev",
                    selected = filter == AppFilter.DEV_AND_PINNED,
                    enabled = true,
                    onClick = { filter = AppFilter.DEV_AND_PINNED },
                    modifier = Modifier.weight(1f)
                )
                ScopeToggleChip(
                    label = "Pinned",
                    selected = filter == AppFilter.PINNED_ONLY,
                    enabled = true,
                    onClick = { filter = AppFilter.PINNED_ONLY },
                    modifier = Modifier.weight(1f)
                )
                ScopeToggleChip(
                    label = "All Apps",
                    selected = filter == AppFilter.ALL_APPS,
                    enabled = true,
                    onClick = { filter = AppFilter.ALL_APPS },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (filteredApps.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Text(
                        text = if (filter == AppFilter.PINNED_ONLY) "No pinned apps yet. Tap Pin on any app under All Apps or Code & Dev."
                        else "No matching apps found.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(filteredApps, key = { it.packageName }) { app ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(
                        1.dp,
                        if (app.isPinned) LookoutPalette.Cyan.copy(alpha = 0.45f) else LookoutPalette.BorderHairline
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (app.iconBitmap != null) {
                                Image(
                                    bitmap = app.iconBitmap,
                                    contentDescription = app.displayName,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(app.accentColor.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(LookoutIcons.CodeTerminal, contentDescription = null, tint = app.accentColor, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.displayName,
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${app.category} \u00B7 ${app.packageName}",
                                    color = LookoutPalette.InkMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(onClick = { onTogglePin(app) }) {
                                Text(
                                    text = if (app.isPinned) "Pinned" else "Pin",
                                    color = if (app.isPinned) LookoutPalette.Cyan else LookoutPalette.InkSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onRecordAndLaunch(app) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                                modifier = Modifier
                                    .weight(1.3f)
                                    .height(40.dp)
                            ) {
                                Icon(LookoutIcons.RecordLens, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (recorder.status == SessionLifecycleStatus.ACTIVE) "Switch App"
                                    else if (hasLinkedCloud) "Record & Open"
                                    else "Local Record & Open",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (hasLinkedCloud && recorder.status != SessionLifecycleStatus.ACTIVE) {
                                OutlinedButton(
                                    onClick = { onStartLocalRecordAndLaunch(app) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .weight(0.9f)
                                        .height(40.dp)
                                ) {
                                    Text("Local MP4", color = LookoutPalette.Cyan, fontSize = 12.sp)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onLaunchOnly(app) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                    modifier = Modifier
                                        .weight(0.8f)
                                        .height(40.dp)
                                ) {
                                    Text("Open", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    sessions: List<SavedSession>,
    onOpenVideo: (SavedSession, String) -> Unit,
    onPublish: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "Session Library",
                color = LookoutPalette.InkPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        if (sessions.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Text(
                        text = "Your cloud and local MP4 timelapses appear here automatically.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(sessions, key = { it.token }) { s ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "${s.programName} \u00B7 #${s.token.takeLast(6).uppercase()}",
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${s.screenshotCount} frames \u00B7 ${SessionTimerRatchet.formatDuration(s.trackedSeconds)} \u00B7 ${s.status.raw.uppercase()}",
                                    color = LookoutPalette.InkSecondary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            TextButton(onClick = { onDelete(s.token) }) {
                                Text("Remove", color = LookoutPalette.InkMuted, fontSize = 12.sp)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!s.videoUrl.isNullOrBlank()) {
                                Button(
                                    onClick = { onOpenVideo(s, s.videoUrl) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Mint),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Watch MP4", color = Color(0xFF04140D), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                if (s.videoUrl.startsWith("http")) {
                                    OutlinedButton(
                                        onClick = { onCopyUrl(s.videoUrl) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("Copy", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                                    }
                                }
                            }
                            if (s.status == SessionLifecycleStatus.COMPLETE && !s.redirectUrl.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { onPublish(s.redirectUrl) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.5f)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Publish", color = LookoutPalette.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectTab(
    programs: List<LookoutProgram>,
    linkedPrograms: List<LinkedProgram>,
    sessionInput: String,
    onSessionInputChange: (String) -> Unit,
    isBusy: Boolean,
    availableRelease: ReleaseUpdate?,
    updateDownloading: Boolean,
    onPairProgram: (LookoutProgram) -> Unit,
    onOpenWebProgram: (LookoutProgram) -> Unit,
    onUnlinkProgram: (String) -> Unit,
    onLoadManualSession: () -> Unit,
    topDotEnabled: Boolean,
    onToggleTopDot: () -> Unit,
    onStartLocalStudio: () -> Unit,
    onInstallUpdate: (ReleaseUpdate) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (availableRelease != null) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.MintDim,
                    border = BorderStroke(1.dp, LookoutPalette.Mint.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Update Available: ${availableRelease.versionTag}", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Tap to download and install the latest APK.", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { onInstallUpdate(availableRelease) },
                            enabled = !updateDownloading,
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Mint)
                        ) {
                            Text(if (updateDownloading) "Downloading..." else "Install", color = Color(0xFF04140D), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Controls & Connected Programs",
                color = LookoutPalette.InkPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = LookoutPalette.GlassCard,
                border = BorderStroke(
                    1.dp,
                    if (topDotEnabled) LookoutPalette.Mint.copy(alpha = 0.5f) else LookoutPalette.BorderHairline
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Top Cutout Dot Controller",
                            color = LookoutPalette.InkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Tiny pulsing dot at the top camera cutout. Tap to drop down Pause, Stop & Studio over any app.",
                            color = LookoutPalette.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = onToggleTopDot,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (topDotEnabled) LookoutPalette.Mint else LookoutPalette.BgSurface,
                            contentColor = if (topDotEnabled) Color.Black else LookoutPalette.InkPrimary
                        )
                    ) {
                        Text(if (topDotEnabled) "ON" else "OFF", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = LookoutPalette.GlassCard,
                border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Local Offline Studio", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("No account needed. Renders playable H.264 MP4s on-device.", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onStartLocalStudio,
                        colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Cyan),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Start", color = Color(0xFF041318), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        items(programs, key = { it.name }) { prog ->
            val linked = linkedPrograms.any { it.program == prog.name }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = LookoutPalette.GlassCard,
                border = BorderStroke(1.dp, if (linked) LookoutPalette.Mint.copy(alpha = 0.45f) else LookoutPalette.BorderHairline)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(prog.displayName, color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            text = if (linked) "Paired \u00B7 1-Tap Instant Start Active"
                            else if (prog.isLinkable) "Supports Instant PKCE Pairing"
                            else "Web Session Launch",
                            color = if (linked) LookoutPalette.Mint else LookoutPalette.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (linked) {
                        OutlinedButton(
                            onClick = { onUnlinkProgram(prog.name) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LookoutPalette.BorderStrong)
                        ) {
                            Text("Unlink", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                        }
                    } else if (prog.isLinkable) {
                        Button(
                            onClick = { onPairProgram(prog) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson)
                        ) {
                            Text("Pair", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onOpenWebProgram(prog) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LookoutPalette.BorderStrong)
                        ) {
                            Text("Open", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = LookoutPalette.GlassCard,
                border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Manual Session Link or Token", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    OutlinedTextField(
                        value = sessionInput,
                        onValueChange = onSessionInputChange,
                        singleLine = true,
                        placeholder = { Text("https://lookout.hackclub.com/session?token=...", color = LookoutPalette.InkMuted, fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LookoutPalette.Cyan,
                            unfocusedBorderColor = LookoutPalette.BorderHairline,
                            focusedTextColor = LookoutPalette.InkPrimary,
                            unfocusedTextColor = LookoutPalette.InkPrimary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onLoadManualSession,
                        enabled = !isBusy && sessionInput.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Cyan),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Load Session", color = Color(0xFF041318), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun YumaFloatingNavDock(
    activeTab: AppTab,
    hasLinked: Boolean,
    onSelectTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = LookoutPalette.GlassDock,
        border = BorderStroke(1.dp, LookoutPalette.BorderStrong.copy(alpha = 0.7f)),
        shadowElevation = 14.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavDockItem(
                label = "Studio",
                icon = LookoutIcons.RecordLens,
                selected = activeTab == AppTab.STUDIO,
                accent = LookoutPalette.Crimson,
                onClick = { onSelectTab(AppTab.STUDIO) },
                modifier = Modifier.weight(1f)
            )
            NavDockItem(
                label = "Apps",
                icon = LookoutIcons.CodeTerminal,
                selected = activeTab == AppTab.APPS,
                accent = LookoutPalette.Cyan,
                onClick = { onSelectTab(AppTab.APPS) },
                modifier = Modifier.weight(1f)
            )
            NavDockItem(
                label = "Library",
                icon = LookoutIcons.Filmstrip,
                selected = activeTab == AppTab.LIBRARY,
                accent = LookoutPalette.Mint,
                onClick = { onSelectTab(AppTab.LIBRARY) },
                modifier = Modifier.weight(1f)
            )
            NavDockItem(
                label = "Connect",
                icon = LookoutIcons.PlugConnect,
                selected = activeTab == AppTab.CONNECT,
                accent = if (hasLinked) LookoutPalette.Mint else LookoutPalette.Amber,
                onClick = { onSelectTab(AppTab.CONNECT) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun NavDockItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) accent else LookoutPalette.InkSecondary,
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                color = if (selected) LookoutPalette.InkPrimary else LookoutPalette.InkSecondary,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun YumaCompactWorkspaceTile(
    app: CodingWorkspaceApp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = LookoutPalette.GlassCard,
        border = BorderStroke(
            1.dp,
            if (app.isPinned) LookoutPalette.Cyan.copy(alpha = 0.4f) else LookoutPalette.BorderHairline
        )
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (app.iconBitmap != null) {
                Image(
                    bitmap = app.iconBitmap,
                    contentDescription = app.displayName,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(app.accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(LookoutIcons.CodeTerminal, contentDescription = null, tint = app.accentColor, modifier = Modifier.size(17.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.displayName,
                    color = LookoutPalette.InkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Record & Open",
                    color = LookoutPalette.Cyan,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = LookoutPalette.BgElevated,
        border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                color = LookoutPalette.InkMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = value,
                color = LookoutPalette.InkPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) LookoutPalette.BgSurfaceHover else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.5f)) else null
    ) {
        Row(
            modifier = Modifier.padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) LookoutPalette.Cyan else LookoutPalette.InkSecondary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = if (selected) LookoutPalette.InkPrimary else LookoutPalette.InkSecondary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ScopeToggleChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LookoutPalette.CyanDim else LookoutPalette.BgElevated,
        border = BorderStroke(
            1.dp,
            if (selected) LookoutPalette.Cyan.copy(alpha = 0.6f) else LookoutPalette.BorderHairline
        )
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) LookoutPalette.InkPrimary else LookoutPalette.InkSecondary,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FullScreenFrameLightbox(
    jpegBytes: ByteArray,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    val bmp = remember(jpegBytes) {
        runCatching { BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)?.asImageBitmap() }.getOrNull()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5040608))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Full Frame",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 56.dp, horizontal = 8.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Full Capture Preview", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onShare) {
                        Text("Share", color = LookoutPalette.Cyan, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = LookoutPalette.InkSecondary)
                    }
                }
            }
        }
    }
}
