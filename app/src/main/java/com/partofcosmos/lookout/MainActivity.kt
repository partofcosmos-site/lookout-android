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
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.capture.RecorderUiState
import com.partofcosmos.lookout.protocol.CaptureMode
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
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.LookoutPalette
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

private enum class AppTab { STUDIO, CODE, LIBRARY, CONNECT }
private enum class CaptureSource { SCREEN, REAR_CAMERA, FRONT_CAMERA }
private enum class ScreenCaptureScope { FULL_SCREEN, SINGLE_APP }

private data class WebSheetRequest(val title: String, val url: String)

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
    val updater = remember { GitHubAutoUpdater() }

    var activeTab by remember { mutableStateOf(AppTab.STUDIO) }
    var selectedSource by remember { mutableStateOf(CaptureSource.SCREEN) }
    var screenScope by remember { mutableStateOf(ScreenCaptureScope.FULL_SCREEN) }
    var sessionInput by remember { mutableStateOf("") }
    var verifiedToken by remember { mutableStateOf<String?>(null) }
    var activeProgramName by remember { mutableStateOf("Lapse") }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    var programs by remember { mutableStateOf<List<LookoutProgram>>(emptyList()) }
    var linkedPrograms by remember { mutableStateOf(pairingManager.getLinkedPrograms()) }
    var savedSessions by remember { mutableStateOf(historyStore.list()) }
    var codingWorkspaces by remember { mutableStateOf(CodingWorkspaceRegistry.discoverWorkspaces(context)) }
    var availableRelease by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }

    var webSheet by remember { mutableStateOf<WebSheetRequest?>(null) }
    var lightboxFrame by remember { mutableStateOf<ByteArray?>(null) }

    // Pending actions waiting for permissions / MediaProjection consent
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

    fun shareLatestFrame() {
        val path = recorder.latestFramePath
        val file = if (!path.isNullOrBlank()) File(path) else File(context.cacheDir, "local_sessions/latest_frame.jpg")
        if (!file.exists()) {
            showToast("No captured frame saved yet")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share Lookout Frame"))
        }.onFailure {
            showToast("Share failed: ${it.message}")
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
            }
            ContextCompat.startForegroundService(context, intent)
            val scopeLabel = if (screenScope == ScreenCaptureScope.FULL_SCREEN) "Full Screen" else "Single App"
            val modeLabel = if (LookoutApiClient.isLocalToken(token)) "Local Studio" else activeProgramName
            showToast("$scopeLabel recording live ($modeLabel)")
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
                        SessionLifecycleStatus.COMPLETE -> "Timelapse ready to publish!"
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
                showToast("Paired ${linked.displayName} — Instant Start ready")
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
                // Zero-friction fallback: start Local Studio immediately!
                startLocalOfflineSession(pkg)
            }
        }
    }

    // Load programs & check GitHub updates on boot
    LaunchedEffect(Unit) {
        launch {
            runCatching { pairingManager.fetchPrograms() }
                .onSuccess { programs = it }
        }
        launch {
            runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                .onSuccess { availableRelease = it }
        }
    }

    // Persist session updates to Library automatically
    LaunchedEffect(recorder.token, recorder.status, recorder.screenshotCount, recorder.compiledVideoUrl) {
        if (recorder.token.isNotBlank() && recorder.status != SessionLifecycleStatus.IDLE) {
            savedSessions = historyStore.upsert(
                token = recorder.token,
                programName = if (recorder.isLocalMode) "Local Studio" else activeProgramName,
                info = com.partofcosmos.lookout.protocol.SessionInfo(
                    status = recorder.status,
                    trackedSeconds = recorder.trackedSeconds,
                    screenshotCount = recorder.screenshotCount,
                    videoUrl = recorder.compiledVideoUrl,
                    redirectUrl = recorder.redirectUrl
                )
            )
        }
    }

    // Consume incoming deep-links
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

    // Auto-dismiss transient toast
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
        // Yuma-inspired Obsidian Constellation Wireframe Background
        ConstellationMeshBackground(accentColor = accentColor)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Yuma-style Top Bar with Time Greeting + Cyberpunk Anime Girl Mascot Avatar
            YumaTopHeader(
                status = recorder.status,
                linkedCount = linkedPrograms.size,
                isLocalMode = recorder.isLocalMode,
                onAvatarClick = { activeTab = AppTab.CONNECT }
            )

            // Non-clipped inline toast / error banner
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

            // Tab Content with generous bottom clearance (132.dp) above floating dock
            Box(modifier = Modifier.weight(1f)) {
                when (activeTab) {
                    AppTab.STUDIO -> StudioTab(
                        recorder = recorder,
                        selectedSource = selectedSource,
                        onSelectSource = { selectedSource = it },
                        screenScope = screenScope,
                        onSelectScreenScope = { screenScope = it },
                        programs = programs,
                        linkedPrograms = linkedPrograms,
                        installedWorkspaces = codingWorkspaces.filter { it.installed },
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
                        onOpenPublishSheet = { url -> webSheet = WebSheetRequest("Publish Timelapse", url) },
                        onOpenExternal = { openExternalUrl(it) },
                        onCopyLink = { copyToClipboard("Timelapse URL", it) },
                        onRecordAndLaunchApp = { app -> startRecordingForWorkspace(app.packageName) },
                        onGoToConnect = { activeTab = AppTab.CONNECT }
                    )

                    AppTab.CODE -> CodeWorkspacesTab(
                        workspaces = codingWorkspaces,
                        recorder = recorder,
                        hasLinkedCloud = linkedPrograms.isNotEmpty(),
                        onRecordAndLaunch = { app -> startRecordingForWorkspace(app.packageName) },
                        onLaunchOnly = { app -> launchWorkspacePackage(app.packageName) },
                        onStartLocalRecordAndLaunch = { app -> startLocalOfflineSession(app.packageName) },
                        onRefreshApps = {
                            codingWorkspaces = CodingWorkspaceRegistry.discoverWorkspaces(context)
                            showToast("Refreshed installed code editors")
                        }
                    )

                    AppTab.LIBRARY -> LibraryTab(
                        sessions = savedSessions,
                        onOpenVideo = { openExternalUrl(it) },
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

        // Yuma-style Floating Frosted Glass Pill Navigation Dock
        YumaFloatingNavDock(
            activeTab = activeTab,
            libraryCount = savedSessions.size,
            hasLinked = linkedPrograms.isNotEmpty(),
            onSelectTab = { activeTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    // In-App WebView Sheet for PKCE Pairing & Lapse Publish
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

    // Full-Screen Uncropped Lightbox Preview Modal
    lightboxFrame?.let { bytes ->
        FullScreenFrameLightbox(
            jpegBytes = bytes,
            onShare = { shareLatestFrame() },
            onDismiss = { lightboxFrame = null }
        )
    }
}

@Composable
private fun YumaTopHeader(
    status: SessionLifecycleStatus,
    linkedCount: Int,
    isLocalMode: Boolean,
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
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = LookoutPalette.BgSurface,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        color = LookoutPalette.Cyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    isLocalMode -> "Lookout • Local Offline Studio"
                    linkedCount > 0 -> "Lookout • Cloud Paired ($linkedCount) • Full Screen"
                    else -> "Lookout • Code & Screen Timelapse Studio"
                },
                color = LookoutPalette.InkSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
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

            // Cyberpunk Anime Girl Mascot Avatar (Yuma-style top-right badge)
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
    programs: List<LookoutProgram>,
    linkedPrograms: List<LinkedProgram>,
    installedWorkspaces: List<CodingWorkspaceApp>,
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
    onOpenPublishSheet: (String) -> Unit,
    onOpenExternal: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onRecordAndLaunchApp: (CodingWorkspaceApp) -> Unit,
    onGoToConnect: () -> Unit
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
        // 1. Primary Studio Monitor Card (Uncropped ContentScale.Fit + Tap to Expand)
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
                                append(" • ")
                                append(if (recorder.isLocalMode) "LOCAL" else recorder.mode.name)
                                recorder.lastUploadLatencyMs?.let { append(" • ${it}ms") }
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

                        // Next capture countdown ring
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

                    // Uncropped Full-Screen Preview Monitor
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
                            // Top-left resolution pill
                            if (recorder.latestFrameWidth > 0 && recorder.latestFrameHeight > 0) {
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(10.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xB306090B)
                                ) {
                                    Text(
                                        text = "${recorder.latestFrameWidth}×${recorder.latestFrameHeight} • FULL",
                                        color = LookoutPalette.Cyan,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            // Top-right expand hint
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
                                    text = "Full-Screen Monitor Standby",
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Captures your entire mobile screen edge-to-edge with zero black frames.",
                                    color = LookoutPalette.InkSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    // Live Filmstrip (Uncropped thumbnails, zero black frames)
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

                    // 3 Telemetry Stat Tiles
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
                            value = if (recorder.token.isBlank()) "—" else recorder.token.takeLast(6).uppercase(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 2. Capture Source & Full-Screen vs Single-App Scope Selector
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
            }
        }

        // 3. Primary Action Controls (Start / Pause-Resume-Stop / Local Offline)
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
                            text = if (recorder.isLocalMode) "Finish Local" else "Stop & Compile",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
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

                    // Always-available Local Offline Studio Mode button (works without Lapse!)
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
                        Text("Record Locally (Offline • Instant 10s)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }

        // 4. Honest Compilation & Publish Panel (Zero 3-minute stuck spinner!)
        if (isPostStop && recorder.token.isNotBlank()) {
            item {
                CompilationStatusCard(
                    recorder = recorder,
                    isBusy = isBusy,
                    onRefreshStatus = onRefreshStatus,
                    onPublish = { url -> onOpenPublishSheet(url) },
                    onOpenVideo = { onOpenExternal(it) },
                    onCopyVideo = { onCopyLink(it) },
                    onShareFrame = onShareFrame
                )
            }
        }

        // 5. Yuma-style 2-Column Quick-Launch Coding Workspaces Grid
        if (installedWorkspaces.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Quick Record & Code",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val rows = installedWorkspaces.take(6).chunked(2)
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
    onOpenVideo: (String) -> Unit,
    onCopyVideo: (String) -> Unit,
    onShareFrame: () -> Unit
) {
    val isComplete = recorder.status == SessionLifecycleStatus.COMPLETE
    val isCompiling = recorder.status == SessionLifecycleStatus.COMPILING ||
        recorder.status == SessionLifecycleStatus.STOPPED ||
        recorder.isCompilingPollActive
    val isShortCloudClip = !recorder.isLocalMode && (recorder.screenshotCount < 2 || recorder.trackedSeconds < 60)

    val borderCol = when {
        isComplete -> LookoutPalette.Mint.copy(alpha = 0.5f)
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
                            tint = if (isComplete) LookoutPalette.Mint else LookoutPalette.Amber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = when {
                            recorder.isLocalMode -> "Local Session Saved (${recorder.screenshotCount} frames)"
                            isComplete -> "Timelapse Compiled & Ready"
                            recorder.status == SessionLifecycleStatus.FAILED -> "Compilation Failed"
                            else -> "Compiling on Server..."
                        },
                        color = LookoutPalette.InkPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isShortCloudClip) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = LookoutPalette.AmberDim,
                    border = BorderStroke(1.dp, LookoutPalette.Amber.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Short clip (${recorder.screenshotCount} frame(s), ${recorder.trackedSeconds}s credited). Lapse needs 2+ frames (~60s+) to render a cloud video. For quick captures, use Local Offline mode.",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (!recorder.isLocalMode) {
                if (isComplete && !recorder.redirectUrl.isNullOrBlank()) {
                    Button(
                        onClick = { onPublish(recorder.redirectUrl) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Mint),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(LookoutIcons.ExternalLink, contentDescription = null, tint = Color(0xFF04140D), modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Publish to Lapse (In-App)", color = Color(0xFF04140D), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onRefreshStatus,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Cyan),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(LookoutIcons.Refresh, contentDescription = null, tint = Color(0xFF041318), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh Status", color = Color(0xFF041318), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        if (!recorder.redirectUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onPublish(recorder.redirectUrl) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Text("Open Anyway", color = LookoutPalette.InkSecondary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!recorder.compiledVideoUrl.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onOpenVideo(recorder.compiledVideoUrl) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Watch MP4", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { onCopyVideo(recorder.compiledVideoUrl) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkSecondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Copy Link", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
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
private fun CodeWorkspacesTab(
    workspaces: List<CodingWorkspaceApp>,
    recorder: RecorderUiState,
    hasLinkedCloud: Boolean,
    onRecordAndLaunch: (CodingWorkspaceApp) -> Unit,
    onLaunchOnly: (CodingWorkspaceApp) -> Unit,
    onStartLocalRecordAndLaunch: (CodingWorkspaceApp) -> Unit,
    onRefreshApps: () -> Unit
) {
    val installed = workspaces.filter { it.installed }
    val suggested = workspaces.filterNot { it.installed }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Android Code Editors",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "1-tap full-screen timelapse recording while coding on mobile.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onRefreshApps) {
                    Icon(LookoutIcons.Refresh, contentDescription = "Refresh", tint = LookoutPalette.Cyan)
                }
            }
        }

        if (installed.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Text(
                        text = "No supported code editors detected yet. Install Termux, Android Code Studio, Code Editor, or Replit and tap refresh.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(installed, key = { it.packageName }) { app ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = LookoutPalette.GlassCard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(app.accentColor.copy(alpha = 0.16f))
                                    .border(1.dp, app.accentColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = LookoutIcons.CodeTerminal,
                                    contentDescription = null,
                                    tint = app.accentColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.displayName,
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${app.category} • ${app.packageName}",
                                    color = LookoutPalette.InkMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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
                                    .height(42.dp)
                            ) {
                                Icon(LookoutIcons.RecordLens, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (recorder.status == SessionLifecycleStatus.ACTIVE) "Switch to Editor"
                                    else if (hasLinkedCloud) "Record & Launch"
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
                                        .height(42.dp)
                                ) {
                                    Text("Offline", color = LookoutPalette.Cyan, fontSize = 12.sp)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onLaunchOnly(app) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                    modifier = Modifier
                                        .weight(0.8f)
                                        .height(42.dp)
                                ) {
                                    Text("Open", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (suggested.isNotEmpty()) {
            item {
                Text(
                    text = "Also Supported on Android",
                    color = LookoutPalette.InkSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            items(suggested, key = { it.packageName }) { app ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = LookoutPalette.BgElevated.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(app.displayName, color = LookoutPalette.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(app.category, color = LookoutPalette.InkMuted, fontSize = 11.sp)
                        }
                        Text("Not installed", color = LookoutPalette.InkMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    sessions: List<SavedSession>,
    onOpenVideo: (String) -> Unit,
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
                        text = "Your cloud and local coding timelapses appear here automatically.",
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
                                    text = "${s.programName} • #${s.token.takeLast(6).uppercase()}",
                                    color = LookoutPalette.InkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${s.screenshotCount} frames • ${SessionTimerRatchet.formatDuration(s.trackedSeconds)} • ${s.status.raw.uppercase()}",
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
                            if (s.status == SessionLifecycleStatus.COMPLETE && !s.redirectUrl.isNullOrBlank()) {
                                Button(
                                    onClick = { onPublish(s.redirectUrl) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Mint),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Publish", color = Color(0xFF04140D), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (!s.videoUrl.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { onOpenVideo(s.videoUrl) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Watch MP4", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                                }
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
                text = "Connected Servers & Programs",
                color = LookoutPalette.InkPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Local Offline Studio Card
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
                        Text("No Lapse account needed. Captures full-screen frames locally every 10s.", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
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
                            text = if (linked) "Paired • 1-Tap Instant Start Active"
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

        // Manual Session Link / Token Paste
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
    libraryCount: Int,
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
                label = "Code",
                icon = LookoutIcons.CodeTerminal,
                selected = activeTab == AppTab.CODE,
                accent = LookoutPalette.Cyan,
                onClick = { onSelectTab(AppTab.CODE) },
                modifier = Modifier.weight(1f)
            )
            NavDockItem(
                label = if (libraryCount > 0) "Library" else "Library",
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
        border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(app.accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = LookoutIcons.CodeTerminal,
                    contentDescription = null,
                    tint = app.accentColor,
                    modifier = Modifier.size(17.dp)
                )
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
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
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
