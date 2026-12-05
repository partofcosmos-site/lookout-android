package com.partofcosmos.lookout

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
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
import com.partofcosmos.lookout.protocol.SessionInfo
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.LookoutPalette
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class StudioTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", LookoutIcons.RecordLens),
    SESSIONS("Library", LookoutIcons.Filmstrip),
    CONNECT("Connect", LookoutIcons.PlugConnect)
}

private enum class CaptureSourceChoice(val label: String, val icon: ImageVector) {
    SCREEN("Screen", LookoutIcons.ScreenDisplay),
    REAR_CAM("Rear Cam", LookoutIcons.CameraLens),
    FRONT_CAM("Front Cam", LookoutIcons.CameraLens)
}

private val FALLBACK_LAPSE = LookoutProgram(
    name = "lapse",
    displayName = "Lapse",
    newSessionUrl = "https://lapse.hackclub.com/timelapse/create",
    iconUrl = "https://cdn.hackclub.com/019f9de4-30b3-7097-9e10-fe17241fd2cc/lapse.png",
    pairUrl = "https://api.lapse.hackclub.com/lookout/pair",
    startUrl = "https://api.lapse.hackclub.com/lookout/start"
)

class MainActivity : ComponentActivity() {

    private val incomingTokenFlow = MutableStateFlow("")
    private val incomingPairCallbackFlow = MutableStateFlow("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        handleIncomingIntent(intent)

        setContent {
            val oledColors = darkColorScheme(
                primary = LookoutPalette.Crimson,
                onPrimary = Color.White,
                secondary = LookoutPalette.Amber,
                background = Color.Black,
                surface = Color(0xFF101016),
                surfaceVariant = Color(0xFF181822),
                onBackground = LookoutPalette.InkPrimary,
                onSurface = LookoutPalette.InkPrimary,
                onSurfaceVariant = LookoutPalette.InkSecondary,
                outline = Color(0xFF262634),
                error = LookoutPalette.Crimson
            )
            MaterialTheme(colorScheme = oledColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    LookoutStudioApp(
                        incomingTokenFlow = incomingTokenFlow,
                        incomingPairCallbackFlow = incomingPairCallbackFlow
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val raw = intent?.data?.toString() ?: return
        if (ProgramPairingManager.parsePairCallback(raw) != null) {
            incomingPairCallbackFlow.value = raw
            return
        }
        val extracted = LookoutApiClient.extractToken(raw)
        if (!extracted.isNullOrBlank()) {
            incomingTokenFlow.value = extracted
        }
    }
}

@Composable
private fun LookoutStudioApp(
    incomingTokenFlow: MutableStateFlow<String>,
    incomingPairCallbackFlow: MutableStateFlow<String>
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val api = remember { LookoutApiClient() }
    val updater = remember { GitHubAutoUpdater() }
    val pairingManager = remember { ProgramPairingManager(context) }
    val historyStore = remember { SessionHistoryStore(context) }

    val state by LookoutCaptureService.state.collectAsState()
    val incomingToken by incomingTokenFlow.collectAsState()
    val incomingPairCallback by incomingPairCallbackFlow.collectAsState()

    var currentTab by remember { mutableStateOf(StudioTab.STUDIO) }
    var captureSource by remember { mutableStateOf(CaptureSourceChoice.SCREEN) }
    var tokenInput by remember { mutableStateOf("") }
    var programs by remember { mutableStateOf(listOf(FALLBACK_LAPSE)) }
    var linkedPrograms by remember { mutableStateOf(pairingManager.getLinkedPrograms()) }
    var savedSessions by remember { mutableStateOf(historyStore.list()) }
    var isStartingInstant by remember { mutableStateOf(false) }
    var pendingCaptureToken by remember { mutableStateOf<String?>(null) }
    var showShortStopDialog by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var bannerMessage by remember { mutableStateOf<String?>(null) }
    var bannerIsError by remember { mutableStateOf(false) }
    var activeWebSheet by remember { mutableStateOf<Pair<String, String>?>(null) }
    var inspectedFrameIndex by remember { mutableStateOf<Int?>(null) }

    fun setBanner(msg: String, isError: Boolean = false) {
        bannerMessage = msg
        bannerIsError = isError
    }

    fun copyToClipboard(label: String, text: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        setBanner("Copied $label")
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            setBanner("Couldn't open link: ${it.message}", isError = true)
        }
    }

    fun startCameraService(token: String, front: Boolean) {
        val svcIntent = Intent(context, LookoutCaptureService::class.java).apply {
            action = LookoutCaptureService.ACTION_START_CAMERA
            putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
            putExtra(LookoutCaptureService.EXTRA_USE_FRONT_CAMERA, front)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svcIntent)
        } else {
            context.startService(svcIntent)
        }
        setBanner("Camera timelapse running (${if (front) "front" else "rear"} lens)")
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val token = pendingCaptureToken ?: LookoutApiClient.extractToken(tokenInput)
        pendingCaptureToken = null
        if (granted && !token.isNullOrBlank()) {
            startCameraService(token, captureSource == CaptureSourceChoice.FRONT_CAM)
        } else {
            setBanner("Camera permission required for desk timelapse", isError = true)
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val token = pendingCaptureToken ?: LookoutApiClient.extractToken(tokenInput)
        pendingCaptureToken = null
        if (result.resultCode == Activity.RESULT_OK && result.data != null && !token.isNullOrBlank()) {
            val svcIntent = Intent(context, LookoutCaptureService::class.java).apply {
                action = LookoutCaptureService.ACTION_START_SCREEN
                putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
                putExtra(LookoutCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(LookoutCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
            setBanner("Screen timelapse live in Credit Mode")
        } else {
            setBanner("Screen capture cancelled", isError = true)
        }
    }

    fun launchCaptureForToken(token: String) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        inspectedFrameIndex = null
        pendingCaptureToken = token
        when (captureSource) {
            CaptureSourceChoice.SCREEN -> {
                val mpm = context.getSystemService(MediaProjectionManager::class.java)
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
            CaptureSourceChoice.REAR_CAM, CaptureSourceChoice.FRONT_CAM -> {
                val front = captureSource == CaptureSourceChoice.FRONT_CAM
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    pendingCaptureToken = null
                    startCameraService(token, front)
                } else {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }

    fun startPairingFlow(program: LookoutProgram) {
        runCatching {
            val pairUri = pairingManager.beginPairing(program)
            activeWebSheet = "Sign in with ${program.displayName}" to pairUri.toString()
            setBanner("Sign in and tap Link — Lookout connects automatically")
        }.onFailure {
            setBanner("Pairing failed: ${it.message}", isError = true)
        }
    }

    fun triggerInstantStart(program: LookoutProgram, autoBeginCapture: Boolean = true) {
        scope.launch {
            isStartingInstant = true
            setBanner("Creating fresh ${program.displayName} session...")
            when (val res = pairingManager.instantStartSession(program, api)) {
                is InstantStartResult.Started -> {
                    tokenInput = res.sessionToken
                    LookoutCaptureService.updateFromExternalSession(res.sessionToken, res.sessionInfo)
                    savedSessions = historyStore.upsert(res.sessionToken, program.displayName, res.sessionInfo)
                    currentTab = StudioTab.STUDIO
                    setBanner("${program.displayName} session live")
                    if (autoBeginCapture) {
                        launchCaptureForToken(res.sessionToken)
                    }
                }
                is InstantStartResult.NeedsRePair -> {
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    setBanner("${res.reason} — opening ${program.displayName} login")
                    startPairingFlow(program)
                }
                is InstantStartResult.Failed -> {
                    setBanner(res.message, isError = true)
                }
            }
            isStartingInstant = false
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        launch {
            runCatching { pairingManager.fetchPrograms() }
                .onSuccess { fetched -> if (fetched.isNotEmpty()) programs = fetched }
        }
        launch {
            runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                .onSuccess { update -> availableUpdate = update }
        }
    }

    LaunchedEffect(state.token, state.status, state.screenshotCount, state.compiledVideoUrl) {
        val activeTok = state.token
        if (activeTok.isNotBlank()) {
            savedSessions = historyStore.upsert(
                token = activeTok,
                programName = "Lapse",
                info = SessionInfo(
                    status = state.status,
                    trackedSeconds = state.trackedSeconds,
                    screenshotCount = state.screenshotCount,
                    videoUrl = state.compiledVideoUrl,
                    redirectUrl = state.redirectUrl
                )
            )
        }
    }

    LaunchedEffect(incomingPairCallback) {
        val callback = incomingPairCallback
        if (callback.isNotBlank()) {
            incomingPairCallbackFlow.value = ""
            scope.launch {
                setBanner("Completing Lapse PKCE link...")
                pairingManager.completePairing(callback)
                    .onSuccess { linked ->
                        linkedPrograms = pairingManager.getLinkedPrograms()
                        setBanner("${linked.displayName} linked — 1-Tap Instant Start ready")
                        val matched = programs.firstOrNull { it.name == linked.program } ?: FALLBACK_LAPSE
                        triggerInstantStart(matched, autoBeginCapture = false)
                    }
                    .onFailure { err ->
                        setBanner("Linking failed: ${err.message}", isError = true)
                    }
            }
        }
    }

    LaunchedEffect(incomingToken) {
        val token = incomingToken
        if (token.isNotBlank()) {
            tokenInput = token
            incomingTokenFlow.value = ""
            currentTab = StudioTab.STUDIO
            scope.launch {
                runCatching { api.getSession(token) }
                    .onSuccess { info ->
                        LookoutCaptureService.updateFromExternalSession(token, info)
                        savedSessions = historyStore.upsert(token, "Lapse", info)
                        setBanner("Session loaded (${info.status.raw} • ${info.trackedSeconds}s)")
                    }
                    .onFailure { setBanner("Session token ready (${it.message})", isError = true) }
            }
        }
    }

    if (showShortStopDialog) {
        AlertDialog(
            onDismissRequest = { showShortStopDialog = false },
            containerColor = Color(0xFF14141D),
            shape = RoundedCornerShape(24.dp),
            title = { Text("Stop under 1 minute?", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Lookout requires at least 1 credited capture (~60s) to compile a timelapse video.",
                    color = LookoutPalette.InkSecondary
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    shape = RoundedCornerShape(999.dp),
                    onClick = {
                        showShortStopDialog = false
                        LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                    }
                ) { Text("Stop anyway") }
            },
            dismissButton = {
                TextButton(onClick = { showShortStopDialog = false }) {
                    Text("Keep recording", color = LookoutPalette.InkPrimary)
                }
            }
        )
    }

    activeWebSheet?.let { (sheetTitle, sheetUrl) ->
        InAppWebSheet(
            title = sheetTitle,
            initialUrl = sheetUrl,
            onPairCallback = { callbackUrl ->
                activeWebSheet = null
                incomingPairCallbackFlow.value = callbackUrl
            },
            onSessionLink = { sessionUrl ->
                activeWebSheet = null
                LookoutApiClient.extractToken(sessionUrl)?.let { incomingTokenFlow.value = it }
            },
            onOpenExternal = { externalUrl ->
                activeWebSheet = null
                openUrl(externalUrl)
            },
            onDismiss = { activeWebSheet = null }
        )
    }

    val primaryProgram = programs.firstOrNull { it.isLinkable } ?: FALLBACK_LAPSE
    val isPrimaryLinked = linkedPrograms.any { it.program == primaryProgram.name }
    val isRecordingOrPaused = state.status == SessionLifecycleStatus.ACTIVE || state.status == SessionLifecycleStatus.PAUSED

    // Metrolist-style ambient dynamic glow tint responding to live recorder state
    val ambientGlow by animateColorAsState(
        targetValue = when (state.status) {
            SessionLifecycleStatus.ACTIVE -> LookoutPalette.Crimson.copy(alpha = 0.24f)
            SessionLifecycleStatus.PAUSED -> LookoutPalette.Amber.copy(alpha = 0.20f)
            SessionLifecycleStatus.COMPLETE -> LookoutPalette.Emerald.copy(alpha = 0.20f)
            else -> if (isPrimaryLinked) Color(0xFF1F2D4A).copy(alpha = 0.28f) else Color(0xFF281822).copy(alpha = 0.22f)
        },
        animationSpec = tween(700),
        label = "ambient_glow"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Soft ambient top radial wash (Metrolist signature atmosphere)
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ambientGlow, Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.16f),
                    radius = size.width * 0.95f
                ),
                radius = size.width * 0.95f,
                center = Offset(size.width * 0.5f, size.height * 0.16f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            ExpressiveTopBar(
                isActive = state.status == SessionLifecycleStatus.ACTIVE,
                isPaused = state.status == SessionLifecycleStatus.PAUSED,
                isLinked = isPrimaryLinked,
                hasUpdate = availableUpdate != null,
                onUpdateTap = { currentTab = StudioTab.CONNECT }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AnimatedVisibility(visible = bannerMessage != null) {
                    bannerMessage?.let { msg ->
                        ExpressiveToastBanner(
                            message = msg,
                            isError = bannerIsError,
                            onDismiss = { bannerMessage = null }
                        )
                    }
                }

                when (currentTab) {
                    StudioTab.STUDIO -> {
                        ExpressiveStudioView(
                            state = state,
                            captureSource = captureSource,
                            onSelectSource = { captureSource = it },
                            inspectedFrameIndex = inspectedFrameIndex,
                            onInspectFrame = { idx ->
                                inspectedFrameIndex = if (inspectedFrameIndex == idx) null else idx
                            },
                            loadedToken = LookoutApiClient.extractToken(tokenInput) ?: state.token.takeIf { it.isNotBlank() },
                            primaryProgram = primaryProgram,
                            isPrimaryLinked = isPrimaryLinked,
                            isStartingInstant = isStartingInstant,
                            isRecordingOrPaused = isRecordingOrPaused,
                            onSignInPrimary = { startPairingFlow(primaryProgram) },
                            onInstantStartPrimary = { triggerInstantStart(primaryProgram, autoBeginCapture = true) },
                            onStartLoadedToken = { tok -> launchCaptureForToken(tok) },
                            onPauseResume = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val action = if (state.status == SessionLifecycleStatus.PAUSED) {
                                    LookoutCaptureService.ACTION_RESUME
                                } else {
                                    LookoutCaptureService.ACTION_PAUSE
                                }
                                LookoutCaptureService.sendCommand(context, action)
                            },
                            onStop = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (state.trackedSeconds < 60 && state.screenshotCount < 1) {
                                    showShortStopDialog = true
                                } else {
                                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                                }
                            },
                            onOpenUrl = ::openUrl,
                            onOpenPublishSheet = { url -> activeWebSheet = "Publish to Lapse" to url },
                            onCopyLink = { label, url -> copyToClipboard(label, url) },
                            onGoConnect = { currentTab = StudioTab.CONNECT }
                        )
                    }

                    StudioTab.SESSIONS -> {
                        ExpressiveLibraryView(
                            sessions = savedSessions,
                            activeToken = state.token,
                            onLoadSession = { s ->
                                tokenInput = s.token
                                currentTab = StudioTab.STUDIO
                                scope.launch {
                                    runCatching { api.getSession(s.token) }
                                        .onSuccess { info ->
                                            LookoutCaptureService.updateFromExternalSession(s.token, info)
                                            savedSessions = historyStore.upsert(s.token, s.programName, info)
                                            setBanner("Loaded ${s.programName} (${info.status.raw})")
                                        }
                                        .onFailure { setBanner("Refresh failed: ${it.message}", isError = true) }
                                }
                            },
                            onRefreshSession = { s ->
                                scope.launch {
                                    runCatching { api.getSession(s.token) }
                                        .onSuccess { info ->
                                            savedSessions = historyStore.upsert(s.token, s.programName, info)
                                            setBanner("Synced ${s.programName}: ${info.trackedSeconds}s")
                                        }
                                        .onFailure { setBanner("Refresh failed: ${it.message}", isError = true) }
                                }
                            },
                            onOpenUrl = ::openUrl,
                            onOpenPublishSheet = { url -> activeWebSheet = "Publish to Lapse" to url },
                            onCopyLink = { label, url -> copyToClipboard(label, url) },
                            onStartNew = {
                                if (isPrimaryLinked) triggerInstantStart(primaryProgram, autoBeginCapture = true)
                                else startPairingFlow(primaryProgram)
                            }
                        )
                    }

                    StudioTab.CONNECT -> {
                        ExpressiveConnectView(
                            programs = programs,
                            linkedPrograms = linkedPrograms,
                            tokenInput = tokenInput,
                            onTokenChange = { tokenInput = it },
                            availableUpdate = availableUpdate,
                            isUpdating = isUpdating,
                            onPairProgram = ::startPairingFlow,
                            onInstantStartProgram = { p -> triggerInstantStart(p, autoBeginCapture = true) },
                            onUnlinkProgram = { p ->
                                scope.launch {
                                    pairingManager.unlinkProgram(p.name)
                                    linkedPrograms = pairingManager.getLinkedPrograms()
                                    setBanner("Unlinked ${p.displayName}")
                                }
                            },
                            onOpenWebProgram = { p -> activeWebSheet = p.displayName to p.newSessionUrl },
                            onPasteClipboard = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                                if (clip.isNotBlank()) {
                                    tokenInput = clip
                                    setBanner("Pasted from clipboard")
                                } else {
                                    setBanner("Clipboard is empty", isError = true)
                                }
                            },
                            onVerifyManualToken = {
                                if (ProgramPairingManager.parsePairCallback(tokenInput) != null) {
                                    incomingPairCallbackFlow.value = tokenInput.trim()
                                    tokenInput = ""
                                    return@ExpressiveConnectView
                                }
                                val tok = LookoutApiClient.extractToken(tokenInput)
                                if (tok == null) {
                                    setBanner("Paste a valid Lookout session URL, token, or lookout://pair link", isError = true)
                                } else {
                                    scope.launch {
                                        runCatching { api.getSession(tok) }
                                            .onSuccess { info ->
                                                LookoutCaptureService.updateFromExternalSession(tok, info)
                                                savedSessions = historyStore.upsert(tok, "Lookout", info)
                                                currentTab = StudioTab.STUDIO
                                                setBanner("Session verified (${info.status.raw} • ${info.trackedSeconds}s)")
                                            }
                                            .onFailure { setBanner("Lookup failed: ${it.message}", isError = true) }
                                    }
                                }
                            },
                            onCheckUpdates = {
                                scope.launch {
                                    setBanner("Checking GitHub Releases...")
                                    runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                                        .onSuccess { update ->
                                            availableUpdate = update
                                            setBanner(
                                                if (update != null) "Update ready: ${update.versionTag}"
                                                else "Up to date (v${BuildConfig.VERSION_NAME})"
                                            )
                                        }
                                        .onFailure { setBanner("Update check failed: ${it.message}", isError = true) }
                                }
                            },
                            onInstallUpdate = { update ->
                                scope.launch {
                                    isUpdating = true
                                    setBanner("Downloading ${update.versionTag}...")
                                    runCatching { updater.downloadAndTriggerInstall(context, update) }
                                        .onSuccess { setBanner("Installer opened for ${update.versionTag}") }
                                        .onFailure { setBanner("Install failed: ${it.message}", isError = true) }
                                    isUpdating = false
                                }
                            },
                            onOpenRepo = { openUrl("https://github.com/partofcosmos-site/lookout-android") }
                        )
                    }
                }

                // Clearance for floating Metrolist pill nav bar
                Spacer(modifier = Modifier.height(96.dp))
            }
        }

        // Detached Floating Metrolist-Style Pill Navigation Bar
        FloatingPillNavBar(
            selected = currentTab,
            sessionCount = savedSessions.size,
            isLinked = isPrimaryLinked,
            onSelect = { tab ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentTab = tab
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )
    }
}

@Composable
private fun ExpressiveTopBar(
    isActive: Boolean,
    isPaused: Boolean,
    isLinked: Boolean,
    hasUpdate: Boolean,
    onUpdateTap: () -> Unit
) {
    val pulse = rememberInfiniteTransition(label = "rec_pulse")
    val pulseAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "rec_alpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isActive) LookoutPalette.Crimson else Color(0xFF171722))
                    .border(1.dp, if (isActive) LookoutPalette.Crimson else Color(0xFF2B2B3C), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(LookoutIcons.RecordLens, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = "Lookout",
                        color = LookoutPalette.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        letterSpacing = (-0.3).sp
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFF1A1A26)
                    ) {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            color = LookoutPalette.InkSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = if (isLinked) "Lapse Paired • Instant Start" else "Hack Club Timelapse Studio",
                    color = LookoutPalette.InkSecondary,
                    fontSize = 11.sp
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasUpdate) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = LookoutPalette.AmberDim,
                    border = BorderStroke(1.dp, LookoutPalette.Amber.copy(alpha = 0.55f)),
                    modifier = Modifier.clickable(onClick = onUpdateTap)
                ) {
                    Text(
                        text = "UPDATE",
                        color = LookoutPalette.Amber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }

            val (pillBg, dotColor, label) = when {
                isActive -> Triple(LookoutPalette.CrimsonDim, LookoutPalette.Crimson, "LIVE")
                isPaused -> Triple(LookoutPalette.AmberDim, LookoutPalette.Amber, "PAUSED")
                isLinked -> Triple(LookoutPalette.EmeraldDim, LookoutPalette.Emerald, "LINKED")
                else -> Triple(Color(0xFF161620), LookoutPalette.InkMuted, "READY")
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = pillBg,
                border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .alpha(if (isActive) pulseAlpha else 1f)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = label,
                        color = dotColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingPillNavBar(
    selected: StudioTab,
    sessionCount: Int,
    isLinked: Boolean,
    onSelect: (StudioTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = Color(0xEE14141E),
        border = BorderStroke(1.dp, Color(0xFF2D2D3F)),
        shadowElevation = 18.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioTab.entries.forEach { tab ->
                val active = tab == selected
                val capsuleBg by animateColorAsState(
                    targetValue = if (active) Color(0xFF282838) else Color.Transparent,
                    animationSpec = tween(220),
                    label = "nav_bg"
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(capsuleBg)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = when {
                                active && tab == StudioTab.STUDIO -> LookoutPalette.Crimson
                                active -> LookoutPalette.InkPrimary
                                else -> LookoutPalette.InkMuted
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        if (tab == StudioTab.CONNECT && isLinked) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(LookoutPalette.Emerald)
                            )
                        }
                    }
                    Text(
                        text = if (tab == StudioTab.SESSIONS && sessionCount > 0) "${tab.label} · $sessionCount" else tab.label,
                        color = if (active) LookoutPalette.InkPrimary else LookoutPalette.InkSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpressiveToastBanner(message: String, isError: Boolean, onDismiss: () -> Unit) {
    val bg = if (isError) LookoutPalette.CrimsonDim else Color(0xFF171723)
    val border = if (isError) LookoutPalette.Crimson.copy(alpha = 0.55f) else Color(0xFF2B2B3C)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onDismiss)
    ) {
        Text(
            text = message,
            color = if (isError) Color(0xFFFFBCC6) else LookoutPalette.InkPrimary,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)
        )
    }
}

@Composable
private fun ExpressiveStudioView(
    state: RecorderUiState,
    captureSource: CaptureSourceChoice,
    onSelectSource: (CaptureSourceChoice) -> Unit,
    inspectedFrameIndex: Int?,
    onInspectFrame: (Int) -> Unit,
    loadedToken: String?,
    primaryProgram: LookoutProgram,
    isPrimaryLinked: Boolean,
    isStartingInstant: Boolean,
    isRecordingOrPaused: Boolean,
    onSignInPrimary: () -> Unit,
    onInstantStartPrimary: () -> Unit,
    onStartLoadedToken: (String) -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenPublishSheet: (String) -> Unit,
    onCopyLink: (String, String) -> Unit,
    onGoConnect: () -> Unit
) {
    val activeBytes = remember(state.latestPreviewJpeg, state.recentFrames, inspectedFrameIndex) {
        if (inspectedFrameIndex != null && inspectedFrameIndex in state.recentFrames.indices) {
            state.recentFrames[inspectedFrameIndex]
        } else {
            state.latestPreviewJpeg
        }
    }
    val previewBitmap = remember(activeBytes) {
        activeBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    val ringProgress by animateFloatAsState(
        targetValue = if (state.status == SessionLifecycleStatus.ACTIVE) {
            (1f - (state.nextCaptureRemainingSec / 60f)).coerceIn(0f, 1f)
        } else 0f,
        animationSpec = tween(500),
        label = "capture_ring"
    )

    // 1. Hero Cinema Viewfinder & Telemetry Card (24dp expressive corners)
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0xFF101018),
        border = BorderStroke(
            width = 1.dp,
            color = if (state.status == SessionLifecycleStatus.ACTIVE) {
                LookoutPalette.Crimson.copy(alpha = 0.6f)
            } else {
                Color(0xFF242434)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Top telemetry row: Timer + Live Next-Frame Countdown Ring
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = buildString {
                            append(state.status.raw.uppercase())
                            append(" • ")
                            append(if (state.mode == CaptureMode.SCREEN) "SCREEN" else "CAMERA")
                            state.lastUploadLatencyMs?.let { append(" • ${it}ms") }
                        },
                        color = if (state.status == SessionLifecycleStatus.ACTIVE) LookoutPalette.Crimson else LookoutPalette.InkSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = SessionTimerRatchet.formatDuration(state.displaySeconds),
                        color = LookoutPalette.InkPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-1.5).sp
                    )
                }

                // Live Next-Capture Countdown Ring (Beats PC Lookout!)
                Box(
                    modifier = Modifier.size(56.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawArc(
                            color = Color(0xFF232333),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
                        )
                        if (ringProgress > 0f) {
                            drawArc(
                                color = LookoutPalette.Crimson,
                                startAngle = -90f,
                                sweepAngle = 360f * ringProgress,
                                useCenter = false,
                                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (state.status == SessionLifecycleStatus.ACTIVE) "${state.nextCaptureRemainingSec}s" else "--",
                            color = LookoutPalette.InkPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "NEXT",
                            color = LookoutPalette.InkMuted,
                            fontSize = 8.sp,
                            letterSpacing = 0.7.sp
                        )
                    }
                }
            }

            // 16:9 Cinema Monitor
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF07070B))
                    .border(1.dp, Color(0xFF222231), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = "Captured frame monitor",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    if (inspectedFrameIndex != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC0A0A0E),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .clickable { onInspectFrame(inspectedFrameIndex) }
                        ) {
                            Text(
                                text = "FRAME #${state.screenshotCount - inspectedFrameIndex} • TAP LIVE",
                                color = LookoutPalette.InkPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF151520)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(captureSource.icon, contentDescription = null, tint = LookoutPalette.InkSecondary, modifier = Modifier.size(22.dp))
                        }
                        Text(
                            text = if (isRecordingOrPaused) "Capturing next frame..." else "Ready for ${captureSource.label.lowercase()} timelapse",
                            color = LookoutPalette.InkMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // Live Filmstrip Scrubber (last 12 frames — tap any thumbnail to inspect!)
            if (state.recentFrames.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(state.recentFrames) { index, bytes ->
                        val thumb = remember(bytes) {
                            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                        }
                        val selectedThumb = inspectedFrameIndex == index
                        if (thumb != null) {
                            Image(
                                bitmap = thumb,
                                contentDescription = "Frame thumbnail",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        width = if (selectedThumb) 2.dp else 1.dp,
                                        color = if (selectedThumb) LookoutPalette.Crimson else Color(0xFF292938),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onInspectFrame(index) }
                            )
                        }
                    }
                }
            }

            // Compact Bento Telemetry Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BentoStatPill(label = "FRAMES", value = state.screenshotCount.toString(), modifier = Modifier.weight(1f))
                BentoStatPill(label = "CREDITED", value = "${state.trackedSeconds}s", modifier = Modifier.weight(1f))
                BentoStatPill(
                    label = "SESSION",
                    value = loadedToken?.take(6)?.uppercase() ?: "NONE",
                    modifier = Modifier.weight(1f)
                )
            }

            state.lastError?.let { err ->
                Text(text = err, color = Color(0xFFFF98A6), fontSize = 12.sp)
            }
        }
    }

    // 2. Expressive Pill Source Switcher
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xFF12121B),
        border = BorderStroke(1.dp, Color(0xFF242434)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CaptureSourceChoice.entries.forEach { option ->
                val selected = captureSource == option
                val bg by animateColorAsState(
                    targetValue = if (selected) Color(0xFF252536) else Color.Transparent,
                    animationSpec = tween(200),
                    label = "src_bg"
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(bg)
                        .clickable(enabled = !isRecordingOrPaused) { onSelectSource(option) }
                        .padding(vertical = 11.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = option.icon,
                        contentDescription = null,
                        tint = if (selected) LookoutPalette.InkPrimary else LookoutPalette.InkMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = option.label,
                        color = if (selected) LookoutPalette.InkPrimary else LookoutPalette.InkSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    // 3. Expressive Primary Transport Controls
    if (isRecordingOrPaused) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onPauseResume,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, Color(0xFF35354A)),
                contentPadding = PaddingValues(vertical = 17.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (state.status == SessionLifecycleStatus.PAUSED) LookoutIcons.Play else LookoutIcons.Pause,
                    contentDescription = null,
                    tint = LookoutPalette.InkPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (state.status == SessionLifecycleStatus.PAUSED) "Resume" else "Pause",
                    color = LookoutPalette.InkPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = onStop,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                contentPadding = PaddingValues(vertical = 17.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(LookoutIcons.StopSquare, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Stop & Compile", fontWeight = FontWeight.Bold)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!loadedToken.isNullOrBlank() &&
                state.status != SessionLifecycleStatus.COMPLETE &&
                state.status != SessionLifecycleStatus.STOPPED
            ) {
                Button(
                    onClick = { onStartLoadedToken(loadedToken) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(LookoutIcons.RecordLens, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(modifier = Modifier.width(9.dp))
                    Text("Start ${captureSource.label} Timelapse", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                if (isPrimaryLinked) {
                    OutlinedButton(
                        enabled = !isStartingInstant,
                        onClick = onInstantStartPrimary,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, Color(0xFF282839)),
                        contentPadding = PaddingValues(vertical = 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(LookoutIcons.Bolt, contentDescription = null, tint = LookoutPalette.Amber, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(7.dp))
                        Text("Start Fresh ${primaryProgram.displayName} Session", color = LookoutPalette.InkPrimary)
                    }
                }
            } else if (isPrimaryLinked) {
                Button(
                    enabled = !isStartingInstant,
                    onClick = onInstantStartPrimary,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isStartingInstant) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Starting ${primaryProgram.displayName}...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(LookoutIcons.Bolt, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Instant Start • ${primaryProgram.displayName}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            } else {
                Button(
                    onClick = onSignInPrimary,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(LookoutIcons.PlugConnect, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(modifier = Modifier.width(9.dp))
                    Text("Sign in with ${primaryProgram.displayName}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }

                OutlinedButton(
                    onClick = onGoConnect,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color(0xFF262636)),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Paste session URL or pairing link", color = LookoutPalette.InkSecondary, fontSize = 13.sp)
                }
            }
        }
    }

    // 4. Compiled Timelapse + In-App Publish Panel Card (only after recording stops/completes)
    val showPublishCard = !isRecordingOrPaused && (
        state.compiledVideoUrl != null ||
            (state.redirectUrl != null && (state.status == SessionLifecycleStatus.COMPLETE || state.status == SessionLifecycleStatus.STOPPED))
        )
    if (showPublishCard) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = LookoutPalette.EmeraldDim,
            border = BorderStroke(1.dp, LookoutPalette.Emerald.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(LookoutIcons.CheckCircle, contentDescription = null, tint = LookoutPalette.Emerald, modifier = Modifier.size(19.dp))
                    Text("Timelapse Ready to Publish", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    state.compiledVideoUrl?.let { videoUrl ->
                        Button(
                            onClick = { onOpenUrl(videoUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Emerald),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Play, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Watch", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onCopyLink("Lapse link", state.redirectUrl ?: videoUrl) },
                            border = BorderStroke(1.dp, LookoutPalette.Emerald.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkPrimary, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Copy Link", color = LookoutPalette.InkPrimary)
                        }
                    }
                }
                state.redirectUrl?.let { redirect ->
                    Button(
                        onClick = { onOpenPublishSheet(redirect) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A2E22)),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Publish to Lapse (In-App)", color = LookoutPalette.Emerald, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun BentoStatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF171722))
            .border(1.dp, Color(0xFF252535), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(text = label, color = LookoutPalette.InkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            color = LookoutPalette.InkPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun ExpressiveLibraryView(
    sessions: List<SavedSession>,
    activeToken: String,
    onLoadSession: (SavedSession) -> Unit,
    onRefreshSession: (SavedSession) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenPublishSheet: (String) -> Unit,
    onCopyLink: (String, String) -> Unit,
    onStartNew: () -> Unit
) {
    val totalSeconds = remember(sessions) { sessions.sumOf { it.trackedSeconds } }
    val totalFrames = remember(sessions) { sessions.sumOf { it.screenshotCount } }

    // Metrolist-style Stats Hero Row
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BentoStatPill(label = "TRACKED", value = SessionTimerRatchet.formatDuration(totalSeconds), modifier = Modifier.weight(1.2f))
        BentoStatPill(label = "SESSIONS", value = sessions.size.toString(), modifier = Modifier.weight(0.8f))
        BentoStatPill(label = "FRAMES", value = totalFrames.toString(), modifier = Modifier.weight(0.8f))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Timelapse Library", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        TextButton(onClick = onStartNew) {
            Text("+ New", color = LookoutPalette.Crimson, fontWeight = FontWeight.Bold)
        }
    }

    if (sessions.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF101018),
            border = BorderStroke(1.dp, Color(0xFF242434)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(30.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(LookoutIcons.Filmstrip, contentDescription = null, tint = LookoutPalette.InkMuted, modifier = Modifier.size(32.dp))
                Text("No timelapses yet", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Sign in with Lapse on Studio or Connect to start recording in 1 tap.",
                    color = LookoutPalette.InkSecondary,
                    fontSize = 12.sp
                )
            }
        }
        return
    }

    sessions.forEach { session ->
        val isCurrent = session.token == activeToken
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF101018),
            border = BorderStroke(
                1.dp,
                if (isCurrent) LookoutPalette.Crimson.copy(alpha = 0.6f) else Color(0xFF242434)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${session.programName} • #${session.token.take(8)}",
                            color = LookoutPalette.InkPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "${SessionTimerRatchet.formatDuration(session.trackedSeconds)} • ${session.screenshotCount} frames",
                            color = LookoutPalette.InkSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = session.status.raw.uppercase(),
                            color = when (session.status) {
                                SessionLifecycleStatus.ACTIVE -> LookoutPalette.Crimson
                                SessionLifecycleStatus.COMPLETE -> LookoutPalette.Emerald
                                SessionLifecycleStatus.PAUSED -> LookoutPalette.Amber
                                else -> LookoutPalette.InkSecondary
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(onClick = { onRefreshSession(session) }) {
                            Icon(LookoutIcons.Refresh, contentDescription = "Refresh", tint = LookoutPalette.InkSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onLoadSession(session) },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, Color(0xFF333348)),
                        modifier = Modifier.weight(1f)
                    ) { Text("Load", color = LookoutPalette.InkPrimary, fontSize = 12.sp) }

                    val shareLink = session.redirectUrl ?: session.videoUrl
                    if (shareLink != null) {
                        OutlinedButton(
                            onClick = { onCopyLink("Lapse link", shareLink) },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, Color(0xFF28283A)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkPrimary, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                        }
                    }

                    if (session.redirectUrl != null) {
                        Button(
                            onClick = { onOpenPublishSheet(session.redirectUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF232334)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Publish", color = LookoutPalette.InkPrimary, fontSize = 12.sp) }
                    } else if (session.videoUrl != null) {
                        Button(
                            onClick = { onOpenUrl(session.videoUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF232334)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Watch", color = LookoutPalette.InkPrimary, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveConnectView(
    programs: List<LookoutProgram>,
    linkedPrograms: List<LinkedProgram>,
    tokenInput: String,
    onTokenChange: (String) -> Unit,
    availableUpdate: ReleaseUpdate?,
    isUpdating: Boolean,
    onPairProgram: (LookoutProgram) -> Unit,
    onInstantStartProgram: (LookoutProgram) -> Unit,
    onUnlinkProgram: (LookoutProgram) -> Unit,
    onOpenWebProgram: (LookoutProgram) -> Unit,
    onPasteClipboard: () -> Unit,
    onVerifyManualToken: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: (ReleaseUpdate) -> Unit,
    onOpenRepo: () -> Unit
) {
    Text("Connected Accounts", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    Text(
        "Built-in PKCE login intercepts lookout://pair inside the app so Android browsers never block your sign-in.",
        color = LookoutPalette.InkSecondary,
        fontSize = 12.sp
    )

    programs.forEach { prog ->
        val linked = linkedPrograms.any { it.program == prog.name }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF101018),
            border = BorderStroke(
                1.dp,
                if (linked) LookoutPalette.Emerald.copy(alpha = 0.45f) else Color(0xFF242434)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(prog.displayName, color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = if (linked) "Paired • 1-Tap Instant Start active" else "In-App PKCE login supported",
                            color = if (linked) LookoutPalette.Emerald else LookoutPalette.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (linked) {
                        Icon(LookoutIcons.CheckCircle, contentDescription = null, tint = LookoutPalette.Emerald, modifier = Modifier.size(21.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (linked) {
                        Button(
                            onClick = { onInstantStartProgram(prog) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Instant Start", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onUnlinkProgram(prog) },
                            border = BorderStroke(1.dp, Color(0xFF333348)),
                            shape = RoundedCornerShape(999.dp)
                        ) { Text("Unlink", color = LookoutPalette.InkSecondary) }
                    } else if (prog.isLinkable) {
                        Button(
                            onClick = { onPairProgram(prog) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.PlugConnect, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sign in & Link ${prog.displayName}", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onOpenWebProgram(prog) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Open ${prog.displayName}", color = LookoutPalette.InkPrimary) }
                    }
                }
            }
        }
    }

    // Manual Session or Pairing Fallback
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF101018),
        border = BorderStroke(1.dp, Color(0xFF242434)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Manual Session or Pairing Link", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            OutlinedTextField(
                value = tokenInput,
                onValueChange = onTokenChange,
                placeholder = { Text("lookout://pair?... or session URL", color = LookoutPalette.InkMuted, fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LookoutPalette.Crimson,
                    unfocusedBorderColor = Color(0xFF28283A),
                    focusedTextColor = LookoutPalette.InkPrimary,
                    unfocusedTextColor = LookoutPalette.InkPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPasteClipboard,
                    border = BorderStroke(1.dp, Color(0xFF333348)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Paste", color = LookoutPalette.InkPrimary) }
                Button(
                    onClick = onVerifyManualToken,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF242436)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Load / Link", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold) }
            }
        }
    }

    // FOSS Updates & Quick Settings Tip
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF101018),
        border = BorderStroke(1.dp, Color(0xFF242434)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Lookout Android v${BuildConfig.VERSION_NAME}", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("100% FOSS • Quick Settings Tile • Auto-Updater", color = LookoutPalette.InkSecondary, fontSize = 11.sp)
                }
                TextButton(onClick = onOpenRepo) { Text("GitHub", color = LookoutPalette.Sky, fontSize = 12.sp) }
            }

            if (availableUpdate != null) {
                Button(
                    enabled = !isUpdating,
                    onClick = { onInstallUpdate(availableUpdate) },
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Amber),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isUpdating) "Downloading APK..." else "Install ${availableUpdate.versionTag}",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onCheckUpdates,
                    border = BorderStroke(1.dp, Color(0xFF28283A)),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Check GitHub Releases", color = LookoutPalette.InkPrimary) }
            }
        }
    }
}
