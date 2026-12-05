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
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.partofcosmos.lookout.capture.LookoutCaptureService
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
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LookoutPalette
import androidx.compose.ui.graphics.Brush
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class StudioTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", LookoutIcons.RecordLens),
    SESSIONS("Sessions", LookoutIcons.Filmstrip),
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
            val lookoutColors = darkColorScheme(
                primary = LookoutPalette.Crimson,
                onPrimary = Color.White,
                secondary = LookoutPalette.Amber,
                background = LookoutPalette.BgCanvas,
                surface = LookoutPalette.BgElevated,
                surfaceVariant = LookoutPalette.BgSurface,
                onBackground = LookoutPalette.InkPrimary,
                onSurface = LookoutPalette.InkPrimary,
                onSurfaceVariant = LookoutPalette.InkSecondary,
                outline = LookoutPalette.BorderHairline,
                error = LookoutPalette.Crimson
            )
            MaterialTheme(colorScheme = lookoutColors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = LookoutPalette.BgCanvas
                ) {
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

    fun setBanner(msg: String, isError: Boolean = false) {
        bannerMessage = msg
        bannerIsError = isError
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        setBanner("Copied $label to clipboard")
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
            setBanner("Camera permission required to record desk/hardware timelapse", isError = true)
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
            setBanner("Screen timelapse running in Credit Mode")
        } else {
            setBanner("Screen capture cancelled", isError = true)
        }
    }

    fun launchCaptureForToken(token: String) {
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
            context.startActivity(Intent(Intent.ACTION_VIEW, pairUri))
            setBanner("Approve Lookout Android in ${program.displayName} â€” you'll return automatically")
        }.onFailure {
            setBanner("Pairing failed: ${it.message}", isError = true)
        }
    }

    fun triggerInstantStart(program: LookoutProgram, autoBeginCapture: Boolean = true) {
        scope.launch {
            isStartingInstant = true
            setBanner("Starting fresh ${program.displayName} session...")
            when (val res = pairingManager.instantStartSession(program, api)) {
                is InstantStartResult.Started -> {
                    tokenInput = res.sessionToken
                    LookoutCaptureService.updateFromExternalSession(res.sessionToken, res.sessionInfo)
                    savedSessions = historyStore.upsert(res.sessionToken, program.displayName, res.sessionInfo)
                    currentTab = StudioTab.STUDIO
                    setBanner("${program.displayName} session ready")
                    if (autoBeginCapture) {
                        launchCaptureForToken(res.sessionToken)
                    }
                }
                is InstantStartResult.NeedsRePair -> {
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    setBanner("${res.reason} â€” opening ${program.displayName} login")
                    startPairingFlow(program)
                }
                is InstantStartResult.Failed -> {
                    setBanner(res.message, isError = true)
                }
            }
            isStartingInstant = false
        }
    }

    // Boot: permissions, program registry, and GitHub update check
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

    // Persist live service telemetry into session history whenever status/count updates
    LaunchedEffect(state.token, state.status, state.screenshotCount, state.compiledVideoUrl) {
        val activeTok = state.token
        if (!activeTok.isNullOrBlank()) {
            savedSessions = historyStore.upsert(
                token = activeTok,
                programName = "Lapse",
                info = com.partofcosmos.lookout.protocol.SessionInfo(
                    status = state.status,
                    trackedSeconds = state.trackedSeconds,
                    screenshotCount = state.screenshotCount,
                    videoUrl = state.compiledVideoUrl,
                    redirectUrl = state.redirectUrl
                )
            )
        }
    }

    // Handle lookout://pair?code=...&state=... PKCE callback
    LaunchedEffect(incomingPairCallback) {
        if (incomingPairCallback.isNotBlank()) {
            incomingPairCallbackFlow.value = ""
            setBanner("Completing account link...")
            pairingManager.completePairing(incomingPairCallback)
                .onSuccess { linked ->
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    setBanner("${linked.displayName} linked! Instant Start is ready.")
                    val matched = programs.firstOrNull { it.name == linked.program } ?: FALLBACK_LAPSE
                    triggerInstantStart(matched, autoBeginCapture = false)
                }
                .onFailure { err ->
                    setBanner("Linking failed: ${err.message}", isError = true)
                }
        }
    }

    // Handle lookout://session or https://lookout.hackclub.com/session?token=...
    LaunchedEffect(incomingToken) {
        if (incomingToken.isNotBlank()) {
            tokenInput = incomingToken
            incomingTokenFlow.value = ""
            currentTab = StudioTab.STUDIO
            runCatching { api.getSession(incomingToken) }
                .onSuccess { info ->
                    LookoutCaptureService.updateFromExternalSession(incomingToken, info)
                    savedSessions = historyStore.upsert(incomingToken, "Lapse", info)
                    setBanner("Session loaded (${info.status.raw} â€¢ ${info.trackedSeconds}s)")
                }
                .onFailure { setBanner("Session token ready (lookup: ${it.message})", isError = true) }
        }
    }

    if (showShortStopDialog) {
        AlertDialog(
            onDismissRequest = { showShortStopDialog = false },
            containerColor = LookoutPalette.BgElevated,
            title = { Text("Stop under 1 minute?", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Lookout requires at least 1 credited capture (~60s) to compile a timelapse video.",
                    color = LookoutPalette.InkSecondary
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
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

    val primaryProgram = programs.firstOrNull { it.isLinkable } ?: FALLBACK_LAPSE
    val isPrimaryLinked = linkedPrograms.any { it.program == primaryProgram.name }
    val isRecordingOrPaused = state.status == SessionLifecycleStatus.ACTIVE || state.status == SessionLifecycleStatus.PAUSED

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
                val extracted = LookoutApiClient.extractToken(sessionUrl)
                if (!extracted.isNullOrBlank()) {
                    incomingTokenFlow.value = extracted
                }
            },
            onOpenExternal = { externalUrl ->
                activeWebSheet = null
                openUrl(externalUrl)
            },
            onDismiss = { activeWebSheet = null }
        )
    }

    Scaffold(
        containerColor = LookoutPalette.BgCanvas,
        topBar = {
            StudioTopBar(
                isActive = state.status == SessionLifecycleStatus.ACTIVE,
                isPaused = state.status == SessionLifecycleStatus.PAUSED,
                isLinked = isPrimaryLinked,
                hasUpdate = availableUpdate != null,
                onUpdateTap = { currentTab = StudioTab.CONNECT }
            )
        },
        bottomBar = {
            StudioBottomNav(
                selected = currentTab,
                sessionCount = savedSessions.size,
                isLinked = isPrimaryLinked,
                onSelect = { currentTab = it }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF11111A), LookoutPalette.BgCanvas)))
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            AnimatedVisibility(visible = bannerMessage != null) {
                bannerMessage?.let { msg ->
                    StatusBanner(
                        message = msg,
                        isError = bannerIsError,
                        onDismiss = { bannerMessage = null }
                    )
                }
            }

            when (currentTab) {
                StudioTab.STUDIO -> {
                    StudioRecorderView(
                        state = state,
                        captureSource = captureSource,
                        onSelectSource = { captureSource = it },
                        loadedToken = LookoutApiClient.extractToken(tokenInput) ?: state.token,
                        primaryProgram = primaryProgram,
                        isPrimaryLinked = isPrimaryLinked,
                        isStartingInstant = isStartingInstant,
                        isRecordingOrPaused = isRecordingOrPaused,
                        onSignInPrimary = { startPairingFlow(primaryProgram) },
                        onInstantStartPrimary = { triggerInstantStart(primaryProgram, autoBeginCapture = true) },
                        onStartLoadedToken = { tok -> launchCaptureForToken(tok) },
                        onPauseResume = {
                            val action = if (state.status == SessionLifecycleStatus.PAUSED) {
                                LookoutCaptureService.ACTION_RESUME
                            } else {
                                LookoutCaptureService.ACTION_PAUSE
                            }
                            LookoutCaptureService.sendCommand(context, action)
                        },
                        onStop = {
                            if (state.trackedSeconds < 60 && state.screenshotCount < 1) {
                                showShortStopDialog = true
                            } else {
                                LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                            }
                        },
                        onOpenUrl = ::openUrl,
                        onCopyLink = { label, url -> copyToClipboard(label, url) },
                        onGoConnect = { currentTab = StudioTab.CONNECT }
                    )
                }

                StudioTab.SESSIONS -> {
                    SessionsGalleryView(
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
                                        setBanner("Loaded ${s.programName} session (${info.status.raw})")
                                    }
                                    .onFailure { setBanner("Couldn't refresh session: ${it.message}", isError = true) }
                            }
                        },
                        onRefreshSession = { s ->
                            scope.launch {
                                runCatching { api.getSession(s.token) }
                                    .onSuccess { info ->
                                        savedSessions = historyStore.upsert(s.token, s.programName, info)
                                        setBanner("Session synced: ${info.status.raw} (${info.trackedSeconds}s)")
                                    }
                                    .onFailure { setBanner("Refresh failed: ${it.message}", isError = true) }
                            }
                        },
                        onOpenUrl = ::openUrl,
                        onCopyLink = { label, url -> copyToClipboard(label, url) },
                        onStartNew = {
                            if (isPrimaryLinked) triggerInstantStart(primaryProgram, autoBeginCapture = true)
                            else startPairingFlow(primaryProgram)
                        }
                    )
                }

                StudioTab.CONNECT -> {
                    ConnectAccountsView(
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
                        onOpenWebProgram = { p -> openUrl(p.newSessionUrl) },
                        onPasteClipboard = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                            if (clip.isNotBlank()) {
                                tokenInput = clip
                                setBanner("Pasted link from clipboard")
                            } else {
                                setBanner("Clipboard is empty", isError = true)
                            }
                        },
                        onVerifyManualToken = {
                            if (ProgramPairingManager.parsePairCallback(tokenInput) != null) {
                                incomingPairCallbackFlow.value = tokenInput.trim()
                                tokenInput = ""
                                return@ConnectAccountsView
                            }
                            val tok = LookoutApiClient.extractToken(tokenInput)
                            if (tok == null) {
                                setBanner("Paste a valid Lookout session URL or 64-char token", isError = true)
                            } else {
                                scope.launch {
                                    runCatching { api.getSession(tok) }
                                        .onSuccess { info ->
                                            LookoutCaptureService.updateFromExternalSession(tok, info)
                                            savedSessions = historyStore.upsert(tok, "Lookout", info)
                                            currentTab = StudioTab.STUDIO
                                            setBanner("Session verified (${info.status.raw} â€¢ ${info.trackedSeconds}s)")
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
                                            if (update != null) "Update available: ${update.versionTag}"
                                            else "You're on the latest release (v${BuildConfig.VERSION_NAME})"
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
                                    .onSuccess { setBanner("Android installer opened for ${update.versionTag}") }
                                    .onFailure { setBanner("Download failed: ${it.message}", isError = true) }
                                isUpdating = false
                            }
                        },
                        onOpenRepo = { openUrl("https://github.com/partofcosmos-site/lookout-android") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StudioTopBar(
    isActive: Boolean,
    isPaused: Boolean,
    isLinked: Boolean,
    hasUpdate: Boolean,
    onUpdateTap: () -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "rec_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rec_alpha"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(LookoutPalette.BgCanvas)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isActive) LookoutPalette.Crimson else LookoutPalette.BgSurface)
                    .border(1.dp, if (isActive) LookoutPalette.Crimson else LookoutPalette.BorderHairline, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = LookoutIcons.RecordLens,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "LOOKOUT",
                        color = LookoutPalette.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 1.4.sp
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        color = LookoutPalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
                Text(
                    text = if (isLinked) "Lapse Connected â€¢ Plug & Play" else "Hack Club Android Studio",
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
                    border = BorderStroke(1.dp, LookoutPalette.Amber.copy(alpha = 0.5f)),
                    modifier = Modifier.clickable(onClick = onUpdateTap)
                ) {
                    Text(
                        text = "UPDATE",
                        color = LookoutPalette.Amber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            val (pillBg, dotColor, pillLabel) = when {
                isActive -> Triple(LookoutPalette.CrimsonDim, LookoutPalette.Crimson, "REC")
                isPaused -> Triple(LookoutPalette.AmberDim, LookoutPalette.Amber, "PAUSED")
                isLinked -> Triple(LookoutPalette.EmeraldDim, LookoutPalette.Emerald, "LINKED")
                else -> Triple(LookoutPalette.BgSurface, LookoutPalette.InkMuted, "IDLE")
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = pillBg,
                border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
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
                        text = pillLabel,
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
private fun StudioBottomNav(
    selected: StudioTab,
    sessionCount: Int,
    isLinked: Boolean,
    onSelect: (StudioTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LookoutPalette.BgElevated)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = LookoutPalette.BorderHairline, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            StudioTab.entries.forEach { tab ->
                val isSelected = tab == selected
                val tint = if (isSelected) LookoutPalette.InkPrimary else LookoutPalette.InkMuted
                val pillBg = if (isSelected) LookoutPalette.BgSurfaceHover else Color.Transparent
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(pillBg)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (isSelected && tab == StudioTab.STUDIO) LookoutPalette.Crimson else tint,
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
                        text = if (tab == StudioTab.SESSIONS && sessionCount > 0) "${tab.label} ($sessionCount)" else tab.label,
                        color = tint,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(message: String, isError: Boolean, onDismiss: () -> Unit) {
    val bg = if (isError) LookoutPalette.CrimsonDim else LookoutPalette.BgSurface
    val border = if (isError) LookoutPalette.Crimson.copy(alpha = 0.5f) else LookoutPalette.BorderHairline
    val fg = if (isError) Color(0xFFFFB4BE) else LookoutPalette.InkPrimary

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onDismiss)
    ) {
        Text(
            text = message,
            color = fg,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun StudioRecorderView(
    state: com.partofcosmos.lookout.capture.RecorderUiState,
    captureSource: CaptureSourceChoice,
    onSelectSource: (CaptureSourceChoice) -> Unit,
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
    onCopyLink: (String, String) -> Unit,
    onGoConnect: () -> Unit
) {
    val previewBitmap = remember(state.latestPreviewJpeg) {
        state.latestPreviewJpeg?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    // 1. Hero Telemetry & Viewfinder Card
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = LookoutPalette.BgElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (state.status == SessionLifecycleStatus.ACTIVE) {
                LookoutPalette.Crimson.copy(alpha = 0.65f)
            } else {
                LookoutPalette.BorderHairline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${state.status.raw.uppercase()} â€¢ ${if (state.mode == CaptureMode.SCREEN) "SCREEN" else "CAMERA"}",
                    color = if (state.status == SessionLifecycleStatus.ACTIVE) LookoutPalette.Crimson else LookoutPalette.InkSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
                if (!loadedToken.isNullOrBlank()) {
                    Text(
                        text = "#${loadedToken.take(8)}",
                        color = LookoutPalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            }

            // Tabular Monospace Timer
            Text(
                text = SessionTimerRatchet.formatDuration(state.displaySeconds),
                color = LookoutPalette.InkPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 48.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1).sp
            )

            // Dual Metric Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "CONFIRMED FRAMES",
                    value = state.screenshotCount.toString(),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "SERVER CREDITED",
                    value = "${state.trackedSeconds}s",
                    modifier = Modifier.weight(1f)
                )
            }

            // Live 16:9 Viewfinder / Preview Monitor
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(LookoutPalette.BgCanvas)
                    .border(1.dp, LookoutPalette.BorderHairline, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = "Latest captured frame",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = captureSource.icon,
                            contentDescription = null,
                            tint = LookoutPalette.InkMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = if (isRecordingOrPaused) "Awaiting next frame upload..." else "Live capture monitor ready",
                            color = LookoutPalette.InkMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            state.lastError?.let { err ->
                Text(
                    text = err,
                    color = Color(0xFFFF9AA8),
                    fontSize = 12.sp
                )
            }
        }
    }

    // 2. Capture Source Segmented Selector (only editable when idle)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = LookoutPalette.BgElevated,
        border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            CaptureSourceChoice.entries.forEach { option ->
                val selected = captureSource == option
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) LookoutPalette.BgSurfaceHover else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) LookoutPalette.BorderStrong else Color.Transparent,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable(enabled = !isRecordingOrPaused) { onSelectSource(option) }
                        .padding(vertical = 10.dp, horizontal = 6.dp),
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

    // 3. Primary Plug-and-Play Controls
    if (isRecordingOrPaused) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onPauseResume,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                contentPadding = PaddingValues(vertical = 15.dp),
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
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                contentPadding = PaddingValues(vertical = 15.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = LookoutIcons.StopSquare,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Stop & Compile", fontWeight = FontWeight.SemiBold)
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
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(LookoutIcons.RecordLens, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Start ${captureSource.label} Timelapse", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                if (isPrimaryLinked) {
                    OutlinedButton(
                        enabled = !isStartingInstant,
                        onClick = onInstantStartPrimary,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(LookoutIcons.Bolt, contentDescription = null, tint = LookoutPalette.Amber, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(7.dp))
                        Text("New ${primaryProgram.displayName} Session", color = LookoutPalette.InkPrimary)
                    }
                }
            } else if (isPrimaryLinked) {
                Button(
                    enabled = !isStartingInstant,
                    onClick = onInstantStartPrimary,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isStartingInstant) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Creating ${primaryProgram.displayName} Session...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(LookoutIcons.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Instant Start â€¢ ${primaryProgram.displayName} (${captureSource.label})",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            } else {
                // First-run Plug-and-Play Sign-in CTA
                Button(
                    onClick = onSignInPrimary,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(LookoutIcons.PlugConnect, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sign in with ${primaryProgram.displayName}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                OutlinedButton(
                    onClick = onGoConnect,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                    contentPadding = PaddingValues(vertical = 13.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Or paste a session URL / token", color = LookoutPalette.InkSecondary)
                }
            }
        }
    }

    // 4. Compiled Timelapse / Share Result Card (solves Hack Club Lookout #273!)
    if (state.compiledVideoUrl != null || state.redirectUrl != null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = LookoutPalette.EmeraldDim,
            border = BorderStroke(1.dp, LookoutPalette.Emerald.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(LookoutIcons.CheckCircle, contentDescription = null, tint = LookoutPalette.Emerald, modifier = Modifier.size(18.dp))
                    Text("Timelapse Ready", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    state.compiledVideoUrl?.let { videoUrl ->
                        Button(
                            onClick = { onOpenUrl(videoUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Emerald),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.ExternalLink, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Watch", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onCopyLink("Timelapse link", state.redirectUrl ?: videoUrl) },
                            border = BorderStroke(1.dp, LookoutPalette.Emerald.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkPrimary, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Link", color = LookoutPalette.InkPrimary)
                        }
                    }
                }
                state.redirectUrl?.let { redirect ->
                    OutlinedButton(
                        onClick = { onOpenUrl(redirect) },
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open Program Submission", color = LookoutPalette.InkPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(LookoutPalette.BgSurface)
            .border(1.dp, LookoutPalette.BorderHairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            color = LookoutPalette.InkMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            color = LookoutPalette.InkPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun SessionsGalleryView(
    sessions: List<SavedSession>,
    activeToken: String?,
    onLoadSession: (SavedSession) -> Unit,
    onRefreshSession: (SavedSession) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopyLink: (String, String) -> Unit,
    onStartNew: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Recent Sessions", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        TextButton(onClick = onStartNew) {
            Text("+ New Session", color = LookoutPalette.Crimson, fontWeight = FontWeight.SemiBold)
        }
    }

    if (sessions.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = LookoutPalette.BgElevated,
            border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(LookoutIcons.Filmstrip, contentDescription = null, tint = LookoutPalette.InkMuted, modifier = Modifier.size(30.dp))
                Text("No sessions yet", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    "Connect Lapse or paste a Lookout session link to start tracking timelapses.",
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
            shape = RoundedCornerShape(14.dp),
            color = LookoutPalette.BgElevated,
            border = BorderStroke(
                1.dp,
                if (isCurrent) LookoutPalette.Crimson.copy(alpha = 0.6f) else LookoutPalette.BorderHairline
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${session.programName} â€¢ #${session.token.take(8)}",
                            color = LookoutPalette.InkPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "${SessionTimerRatchet.formatDuration(session.trackedSeconds)} tracked â€¢ ${session.screenshotCount} captures",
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
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        IconButton(onClick = { onRefreshSession(session) }) {
                            Icon(LookoutIcons.Refresh, contentDescription = "Refresh", tint = LookoutPalette.InkSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onLoadSession(session) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Load", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                    }
                    val shareLink = session.redirectUrl ?: session.videoUrl
                    if (shareLink != null) {
                        OutlinedButton(
                            onClick = { onCopyLink("Lapse link", shareLink) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Copy, contentDescription = null, tint = LookoutPalette.InkPrimary, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Copy", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                        }
                    }
                    session.videoUrl?.let { vUrl ->
                        Button(
                            onClick = { onOpenUrl(vUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.BgSurfaceHover),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Watch", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectAccountsView(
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
    Text("Connected Programs", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    Text(
        "Link your Hack Club Lapse account once via PKCE pairing for 1-tap instant timelapsesâ€”no token pasting required.",
        color = LookoutPalette.InkSecondary,
        fontSize = 12.sp
    )

    programs.forEach { prog ->
        val linked = linkedPrograms.any { it.program == prog.name }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = LookoutPalette.BgElevated,
            border = BorderStroke(
                1.dp,
                if (linked) LookoutPalette.Emerald.copy(alpha = 0.45f) else LookoutPalette.BorderHairline
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(prog.displayName, color = LookoutPalette.InkPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = if (linked) "Paired â€¢ 1-Tap Instant Start active" else "Supports PKCE instant device login",
                            color = if (linked) LookoutPalette.Emerald else LookoutPalette.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (linked) {
                        Icon(LookoutIcons.CheckCircle, contentDescription = null, tint = LookoutPalette.Emerald, modifier = Modifier.size(20.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (linked) {
                        Button(
                            onClick = { onInstantStartProgram(prog) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Instant Start", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { onUnlinkProgram(prog) },
                            border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Unlink", color = LookoutPalette.InkSecondary)
                        }
                    } else if (prog.isLinkable) {
                        Button(
                            onClick = { onPairProgram(prog) },
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(LookoutIcons.PlugConnect, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sign in & Link ${prog.displayName}", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onOpenWebProgram(prog) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Open ${prog.displayName}", color = LookoutPalette.InkPrimary)
                        }
                    }
                }
            }
        }
    }

    // Manual Session Fallback
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = LookoutPalette.BgElevated,
        border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Manual Session URL or Token", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            OutlinedTextField(
                value = tokenInput,
                onValueChange = onTokenChange,
                placeholder = { Text("https://lookout.hackclub.com/session?token=...", color = LookoutPalette.InkMuted, fontSize = 12.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LookoutPalette.Crimson,
                    unfocusedBorderColor = LookoutPalette.BorderHairline,
                    focusedTextColor = LookoutPalette.InkPrimary,
                    unfocusedTextColor = LookoutPalette.InkPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPasteClipboard,
                    border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Paste", color = LookoutPalette.InkPrimary)
                }
                Button(
                    onClick = onVerifyManualToken,
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.BgSurfaceHover),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Load Session", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    // FOSS Auto-Updater & Repo Card
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = LookoutPalette.BgElevated,
        border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Lookout Android v${BuildConfig.VERSION_NAME}", color = LookoutPalette.InkPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("100% FOSS â€¢ GitHub Releases Auto-Updater", color = LookoutPalette.InkSecondary, fontSize = 12.sp)
                }
                TextButton(onClick = onOpenRepo) {
                    Text("GitHub", color = LookoutPalette.Sky, fontSize = 12.sp)
                }
            }

            if (availableUpdate != null) {
                Button(
                    enabled = !isUpdating,
                    onClick = { onInstallUpdate(availableUpdate) },
                    colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Amber),
                    shape = RoundedCornerShape(10.dp),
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
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Check for Updates", color = LookoutPalette.InkPrimary)
                }
            }
        }
    }
}
