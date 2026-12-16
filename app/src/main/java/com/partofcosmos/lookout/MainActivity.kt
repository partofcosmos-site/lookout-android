package com.partofcosmos.lookout

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.partofcosmos.lookout.capture.SessionStorage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.Typography
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import com.partofcosmos.lookout.ui.AuthBrowserLauncher
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.partofcosmos.lookout.capture.HackatimeTracker
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.capture.RecorderUiState
import com.partofcosmos.lookout.shizuku.ShizukuCaptureManager
import com.partofcosmos.lookout.capture.OverlayConfig
import com.partofcosmos.lookout.capture.OverlaySize
import com.partofcosmos.lookout.capture.OverlayTheme
import com.partofcosmos.lookout.capture.TopDotOverlayController
import android.content.Context
import com.partofcosmos.lookout.protocol.CodingAppRegistry
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.InstantStartResult
import com.partofcosmos.lookout.protocol.LapsePanelClient
import com.partofcosmos.lookout.protocol.LinkedProgram
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.LookoutProgram
import com.partofcosmos.lookout.protocol.ProgramPairingManager
import com.partofcosmos.lookout.protocol.SavedSession
import com.partofcosmos.lookout.protocol.SessionHistoryStore
import com.partofcosmos.lookout.protocol.SessionInfo
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.ui.HackatimeSetupDialog
import com.partofcosmos.lookout.ui.InAppVideoPlayerDialog
import com.partofcosmos.lookout.ui.VideoEditorDialog
import com.partofcosmos.lookout.ui.VideoEditorTarget
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LegalDocument
import com.partofcosmos.lookout.ui.LegalDocumentDialog
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.NativePublishDialog
import com.partofcosmos.lookout.ui.OnboardingScreen
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

// Neutral Graphite + High-Contrast Editorial tokens (Linear / Braun / iOS-Pro)
private object CalmTheme {
    val Canvas = Color(0xFF0B0B0D)
    val Surface = Color(0xFF121215)
    val SurfaceRaised = Color(0xFF19191D)
    val SurfaceHigh = Color(0xFF19191D)
    val SurfaceSubtle = Color(0xFF222227)
    val Divider = Color(0x14FFFFFF)
    val Border = Color(0x14FFFFFF)
    val BorderFocus = Color(0x29FFFFFF)
    val InkPrimary = Color(0xFFF4F4F5)
    val InkSecondary = Color(0xFFA1A1AA)
    val InkMuted = Color(0xFF7A7A85)
    val ActionPrimaryBg = Color(0xFFF4F4F5)
    val ActionPrimaryInk = Color(0xFF0B0B0D)
    val Crimson = Color(0xFFE5484D)
    val CrimsonSoft = Color(0x24E5484D)
    val Mint = Color(0xFF30A46C)
    val MintSoft = Color(0x2030A46C)
    val Amber = Color(0xFFE59400)
    val AmberSoft = Color(0x20E59400)
}

private val LookoutTypography = Typography(
    displayMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 44.sp,
        lineHeight = 48.sp,
        letterSpacing = (-1.2).sp,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum"
    )
)

private enum class MainTab(val label: String, val icon: ImageVector) {
    RECORD("Record", LookoutIcons.RecordLens),
    APPS("Apps", LookoutIcons.ScreenDisplay),
    LIBRARY("Library", LookoutIcons.Filmstrip),
    SETTINGS("Settings", LookoutIcons.SettingsGear)
}
private enum class SourceKind(val label: String) {
    SCREEN("Screen"),
    REAR("Rear"),
    FRONT("Front")
}

private data class InstalledAppEntry(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap?
)

private val FALLBACK_LAPSE = LookoutProgram(
    name = "lapse",
    displayName = "Lapse",
    newSessionUrl = "https://lapse.hackclub.com/timelapse/create",
    iconUrl = "https://cdn.hackclub.com/019f9de4-30b3-7097-9e10-fe17241fd2cc/lapse.png",
    pairUrl = "https://api.lapse.hackclub.com/lookout/pair",
    startUrl = "https://api.lapse.hackclub.com/lookout/start"
)

class MainActivity : ComponentActivity() {

    private val incomingTokenFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 4)
    private val incomingPairCallbackFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 4)
    private val incomingOverlayActionFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 4)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        handleIncomingIntent(intent)

        setContent {
            val colors = remember {
                darkColorScheme(
                    primary = CalmTheme.ActionPrimaryBg,
                    onPrimary = CalmTheme.ActionPrimaryInk,
                    background = CalmTheme.Canvas,
                    surface = CalmTheme.Surface,
                    surfaceVariant = CalmTheme.SurfaceRaised,
                    onBackground = CalmTheme.InkPrimary,
                    onSurface = CalmTheme.InkPrimary,
                    onSurfaceVariant = CalmTheme.InkSecondary,
                    outline = CalmTheme.Border
                )
            }
            MaterialTheme(colorScheme = colors, typography = LookoutTypography) {
                LookoutAppRoot(
                    incomingTokenFlow = incomingTokenFlow,
                    incomingPairCallbackFlow = incomingPairCallbackFlow,
                    incomingOverlayActionFlow = incomingOverlayActionFlow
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
        val overlayAction = intent?.getStringExtra(TopDotOverlayController.EXTRA_OVERLAY_ACTION)
        if (!overlayAction.isNullOrBlank()) {
            Log.d("LookoutOverlay", "MainActivity received EXTRA_OVERLAY_ACTION=$overlayAction")
            intent.removeExtra(TopDotOverlayController.EXTRA_OVERLAY_ACTION)
            incomingOverlayActionFlow.tryEmit("$overlayAction:${System.nanoTime()}")
        }
        val raw = intent?.data?.toString() ?: return
        if (ProgramPairingManager.parsePairCallback(raw) != null) {
            incomingPairCallbackFlow.tryEmit(raw)
            return
        }
        LookoutApiClient.extractToken(raw)?.let { incomingTokenFlow.tryEmit(it) }
    }
}

private fun drawableToBitmap(drawable: Drawable): ImageBitmap? {
    return runCatching {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap.asImageBitmap()
        }
        val w = drawable.intrinsicWidth.coerceIn(48, 128)
        val h = drawable.intrinsicHeight.coerceIn(48, 128)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bmp.asImageBitmap()
    }.getOrNull()
}

@Composable
private fun LookoutAppRoot(
    incomingTokenFlow: MutableSharedFlow<String>,
    incomingPairCallbackFlow: MutableSharedFlow<String>,
    incomingOverlayActionFlow: MutableSharedFlow<String>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { LookoutApiClient() }
    val updater = remember { GitHubAutoUpdater() }
    val pairingManager = remember { ProgramPairingManager(context) }
    val historyStore = remember { SessionHistoryStore(context) }
    val topDotController = remember { TopDotOverlayController.getInstance(context.applicationContext) }

    val state by LookoutCaptureService.state.collectAsState()

    val uiPrefs = remember { context.getSharedPreferences("lookout_ui_prefs", Context.MODE_PRIVATE) }
    var activeTab by remember { mutableStateOf(MainTab.RECORD) }
    var source by remember { mutableStateOf(SourceKind.SCREEN) }
    var recordToCloud by remember { mutableStateOf(uiPrefs.getBoolean("record_to_cloud", true)) }
    var singleAppCapture by remember { mutableStateOf(uiPrefs.getBoolean("single_app_capture", false)) }
    var localIntervalSec by remember { mutableIntStateOf(uiPrefs.getInt("local_interval_sec", 5)) }
    var programs by remember { mutableStateOf(listOf(FALLBACK_LAPSE)) }
    val haptics = LocalHapticFeedback.current
    var linkedPrograms by remember { mutableStateOf<List<LinkedProgram>>(emptyList()) }
    var savedSessions by remember { mutableStateOf<List<SavedSession>>(emptyList()) }
    var shizukuReady by remember { mutableStateOf(false) }
    var shizukuRunning by remember { mutableStateOf(false) }
    var libraryFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    val recordThumbCache = remember { LruCache<Int, ImageBitmap>(24) }
    val libraryThumbCache = remember { LruCache<String, ImageBitmap>(32) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var appSearch by remember { mutableStateOf("") }
    var manualInput by remember { mutableStateOf("") }
    var hasOverlayPerm by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var topDotEnabled by remember {
        mutableStateOf(TopDotOverlayController.isEnabled(context) && hasOverlayPerm)
    }
    val overlayEnabledFlow by TopDotOverlayController.overlayVisibleState.collectAsState()
    LaunchedEffect(overlayEnabledFlow) {
        hasOverlayPerm = Settings.canDrawOverlays(context)
        topDotEnabled = overlayEnabledFlow && hasOverlayPerm
    }
    var overlayConfig by remember {
        mutableStateOf(TopDotOverlayController.loadConfig(context))
    }

    var isBusy by remember { mutableStateOf(false) }
    var pendingToken by remember { mutableStateOf<String?>(null) }
    var pendingLaunchPkg by remember { mutableStateOf<String?>(null) }
    var inspectedFrameIdx by remember { mutableStateOf<Int?>(null) }
    var toastState by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val toastMsg = toastState?.first
    var editorTarget by remember { mutableStateOf<VideoEditorTarget?>(null) }
    var pendingEditToken by remember { mutableStateOf<String?>(null) }
    var activeLegalDoc by remember { mutableStateOf<LegalDocument?>(null) }
    LaunchedEffect(toastState) {
        val current = toastState
        if (current != null) {
            kotlinx.coroutines.delay(3200L)
            if (toastState == current) toastState = null
        }
    }
    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    LookoutCaptureService.setUiForeground(true)
                    val canOverlay = Settings.canDrawOverlays(context)
                    hasOverlayPerm = canOverlay
                    topDotEnabled = TopDotOverlayController.isEnabled(context) && canOverlay
                    scope.launch(Dispatchers.IO) {
                        val ready = runCatching { ShizukuCaptureManager.isAvailableAndGranted() }.getOrDefault(false)
                        val running = runCatching { ShizukuCaptureManager.isShizukuRunning() }.getOrDefault(false)
                        withContext(Dispatchers.Main) {
                            shizukuReady = ready
                            shizukuRunning = running
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    LookoutCaptureService.setUiForeground(false)
                }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            LookoutCaptureService.setUiForeground(false)
        }
    }
    LaunchedEffect(state.status, state.token, state.editHoldUntil, state.localMp4Path, pendingEditToken) {
        val wantTok = pendingEditToken ?: return@LaunchedEffect
        if (state.token == wantTok && state.status != SessionLifecycleStatus.ACTIVE && state.status != SessionLifecycleStatus.PAUSED) {
            val localFile = state.localMp4Path?.let { File(it) }?.takeIf { it.exists() }
            if (!state.isLocalMode && !state.editHoldUntil.isNullOrBlank()) {
                pendingEditToken = null
                editorTarget = VideoEditorTarget.CloudSession("Edit Cloud Timelapse", state.token)
            } else if (localFile != null) {
                pendingEditToken = null
                editorTarget = VideoEditorTarget.LocalFile("Edit Timelapse", localFile)
            } else if (state.status == SessionLifecycleStatus.COMPLETE || state.status == SessionLifecycleStatus.STOPPED || state.status == SessionLifecycleStatus.FAILED) {
                pendingEditToken = null
            }
        }
    }
    var onboardingDone by remember { mutableStateOf(uiPrefs.getBoolean("onboarding_done", false)) }
    var webSheet by remember { mutableStateOf<Pair<String, String>?>(null) }
    var nativePublishTarget by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var nativePublishSessionToken by remember { mutableStateOf<String?>(null) }
    var playerData by remember { mutableStateOf<Triple<String, Uri, File?>?>(null) }
    var playerPublishMeta by remember { mutableStateOf<Triple<String?, String?, String?>?>(null) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var showDisconnectLapseDialog by remember { mutableStateOf(false) }
    var showHackatimeDialog by remember { mutableStateOf(false) }
    val hackatimeLive by HackatimeTracker.liveState.collectAsState()
    val hackatimeConnected = remember(showHackatimeDialog, hackatimeLive) {
        HackatimeClient.getApiKey(context).isNotBlank()
    }
    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var isUpdating by remember { mutableStateOf(false) }

    val primaryProgram = programs.firstOrNull { it.isLinkable } ?: FALLBACK_LAPSE
    val isLinked = linkedPrograms.any { it.program == primaryProgram.name }
    val isLiveOrPaused = state.status == SessionLifecycleStatus.ACTIVE || state.status == SessionLifecycleStatus.PAUSED
    var lastControlTapMs by remember { mutableStateOf(0L) }

    fun showToast(msg: String) {
        toastState = msg to System.nanoTime()
    }

    LaunchedEffect(state.status) {
        val isIdleOrDone = state.status == SessionLifecycleStatus.IDLE ||
            state.status == SessionLifecycleStatus.COMPLETE ||
            state.status == SessionLifecycleStatus.STOPPED
        if (isIdleOrDone) {
            val pending = withContext(Dispatchers.IO) { updater.readPendingUpdate(context) }
            if (pending != null) {
                showToast("Recording finished - launching deferred update ${pending.versionTag}")
                runCatching { updater.triggerInstallIfSafe(context, File(pending.apkPath), pending.versionTag) }
            }
        }
    }

    

    fun watchSavedSession(s: SavedSession) {
        val v = s.videoUrl ?: return
        playerPublishMeta = Triple(s.token, s.panelUrl, s.redirectUrl)
        if (v.startsWith("http")) {
            playerData = Triple(s.programName, Uri.parse(v), null)
        } else {
            val f = File(v)
            if (f.exists() && f.length() > 0L) {
                playerData = Triple(s.programName, Uri.fromFile(f), f)
            } else {
                playerPublishMeta = null
                showToast("Local file no longer exists")
            }
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showToast("Copied $label")
    }

    fun openExternal(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { showToast("No browser available to open link") }
    }

    fun handleShizukuTap() {
        when {
            ShizukuCaptureManager.isAvailableAndGranted() -> {
                if (singleAppCapture) {
                    showToast("Shizuku granted \u00B7 Turn off Single-App Picker in Settings to use it")
                } else {
                    showToast("Shizuku active \u00B7 Zero-interruption capture")
                }
            }
            ShizukuCaptureManager.isShizukuRunning() -> {
                runCatching { ShizukuCaptureManager.requestPermission(1001) }
                    .onFailure { showToast("Open Shizuku app to grant permission") }
            }
            else -> {
                val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(launch) }
                        .onFailure { showToast("Could not open Shizuku app") }
                } else {
                    showToast("Install & start Shizuku for zero-interruption capture")
                }
            }
        }
    }

    fun launchAuthOrWeb(title: String, url: String) {
        val uri = Uri.parse(url)
        val res = AuthBrowserLauncher.launch(context, uri)
        if (res is AuthBrowserLauncher.LaunchResult.LaunchedCustomTab) return
        val openedExternal = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        }.getOrDefault(false)
        if (!openedExternal) {
            webSheet = title to url
        }
    }

    fun openPublish(panelUrl: String?, redirectUrl: String?, sessionToken: String? = null) {
        nativePublishSessionToken = sessionToken ?: state.token.takeIf { it.isNotBlank() }
        val token = LapsePanelClient.extractPanelToken(panelUrl)
            ?: LapsePanelClient.extractPanelToken(redirectUrl)
        when {
            token != null -> nativePublishTarget = token to (redirectUrl ?: panelUrl)
            !redirectUrl.isNullOrBlank() -> launchAuthOrWeb("Publish to Lapse", redirectUrl)
            !panelUrl.isNullOrBlank() -> launchAuthOrWeb("Publish to Lapse", panelUrl)
            else -> showToast("No Lapse publish link available yet")
        }
    }

    fun startCameraService(token: String, front: Boolean) {
        val intent = Intent(context, LookoutCaptureService::class.java).apply {
            action = LookoutCaptureService.ACTION_START_CAMERA
            putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
            putExtra(LookoutCaptureService.EXTRA_USE_FRONT_CAMERA, front)
            putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
        else context.startService(intent)
        showToast(if (front) "Front camera recording" else "Rear camera recording")
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val tok = pendingToken
        pendingToken = null
        if (granted && !tok.isNullOrBlank()) {
            startCameraService(tok, source == SourceKind.FRONT)
        } else {
            showToast("Camera permission required")
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val tok = pendingToken
        val launchPkg = pendingLaunchPkg
        pendingToken = null
        pendingLaunchPkg = null
        if (res.resultCode == Activity.RESULT_OK && res.data != null && !tok.isNullOrBlank()) {
            val intent = Intent(context, LookoutCaptureService::class.java).apply {
                action = LookoutCaptureService.ACTION_START_SCREEN
                putExtra(LookoutCaptureService.EXTRA_TOKEN, tok)
                putExtra(LookoutCaptureService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(LookoutCaptureService.EXTRA_RESULT_DATA, res.data)
                putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
            showToast("Recording started")
            if (!launchPkg.isNullOrBlank()) {
                context.packageManager.getLaunchIntentForPackage(launchPkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    runCatching { context.startActivity(it) }
                }
            }
        } else {
            if (!tok.isNullOrBlank() && !LookoutApiClient.isLocalToken(tok)) {
                if (state.token == tok && state.screenshotCount == 0) {
                    LookoutCaptureService.clearSession(context)
                }
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        SessionStorage.deleteSessionDir(context, tok)
                        historyStore.remove(tok)
                    }
                    savedSessions = updated
                }
            }
            showToast("Screen capture cancelled")
        }
    }

    fun launchCapture(token: String, launchPkg: String? = null) {
        inspectedFrameIdx = null
        pendingToken = token
        pendingLaunchPkg = launchPkg
        if (source == SourceKind.SCREEN || !launchPkg.isNullOrBlank()) {
            if (!singleAppCapture && ShizukuCaptureManager.isAvailableAndGranted()) {
                pendingToken = null
                pendingLaunchPkg = null
                val intent = Intent(context, LookoutCaptureService::class.java).apply {
                    action = LookoutCaptureService.ACTION_START_SCREEN_SHIZUKU
                    putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
                    putExtra(LookoutCaptureService.EXTRA_LOCAL_INTERVAL_SEC, localIntervalSec)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
                showToast("Recording via Shizuku")
                if (!launchPkg.isNullOrBlank()) {
                    context.packageManager.getLaunchIntentForPackage(launchPkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        runCatching { context.startActivity(it) }
                    }
                }
                return
            }
            val mpm = context.getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cfg = if (singleAppCapture) {
                    MediaProjectionConfig.createConfigForUserChoice()
                } else {
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                }
                mpm.createScreenCaptureIntent(cfg)
            } else {
                mpm.createScreenCaptureIntent()
            }
            projectionLauncher.launch(intent)
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                pendingToken = null
                startCameraService(token, source == SourceKind.FRONT)
            } else {
                camPermLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun beginPairing(program: LookoutProgram) {
        runCatching {
            val uri = pairingManager.beginPairing(program)
            launchAuthOrWeb("Sign in to ${program.displayName}", uri.toString())
        }.onFailure { showToast("Sign in failed: ${it.message}") }
    }

    fun startCloudSession(launchPkg: String? = null) {
        if (!isLinked) {
            beginPairing(primaryProgram)
            return
        }
        scope.launch {
            isBusy = true
            when (val res = pairingManager.instantStartSession(primaryProgram, api)) {
                is InstantStartResult.Started -> {
                    inspectedFrameIdx = null
                    LookoutCaptureService.clearSession(context)
                    LookoutCaptureService.updateFromExternalSession(res.sessionToken, res.sessionInfo)
                    savedSessions = withContext(Dispatchers.IO) {
                        historyStore.upsert(res.sessionToken, primaryProgram.displayName, res.sessionInfo)
                    }
                    launchCapture(res.sessionToken, launchPkg)
                }
                is InstantStartResult.NeedsRePair -> {
                    linkedPrograms = withContext(Dispatchers.IO) { pairingManager.getLinkedPrograms() }
                    beginPairing(primaryProgram)
                }
                is InstantStartResult.Failed -> showToast(res.message)
            }
            isBusy = false
        }
    }

    fun startLocalSession(launchPkg: String? = null) {
        val localTok = LookoutApiClient.generateLocalToken()
        launchCapture(localTok, launchPkg)
    }

    fun discardCurrentSession() {
        val tok = state.token
        val wasLive = isLiveOrPaused
        if (wasLive) {
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_DISCARD)
        } else {
            LookoutCaptureService.clearSession(context)
        }
        inspectedFrameIdx = null
        showToast("Session discarded")
        if (tok.isNotBlank()) {
            scope.launch {
                val updated = withContext(Dispatchers.IO) {
                    if (!wasLive) SessionStorage.deleteSessionDir(context, tok)
                    historyStore.remove(tok)
                }
                savedSessions = updated
            }
        }
    }

    // Boot tasks
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        launch(Dispatchers.IO) {
            val loadedLinks = runCatching { pairingManager.getLinkedPrograms() }.getOrDefault(emptyList())
            val rawLoaded = runCatching { historyStore.list() }.getOrDefault(emptyList())
            val liveState = LookoutCaptureService.state.value
            val liveIsActive = liveState.status == SessionLifecycleStatus.ACTIVE ||
                liveState.status == SessionLifecycleStatus.PAUSED ||
                liveState.status == SessionLifecycleStatus.COMPILING
            val activeTok = if (liveIsActive) liveState.token else ""
            var reconciled = rawLoaded
            rawLoaded.forEach { s ->
                val isStaleLive = (s.status == SessionLifecycleStatus.ACTIVE ||
                    s.status == SessionLifecycleStatus.PAUSED ||
                    s.status == SessionLifecycleStatus.PENDING) && s.token != activeTok
                if (isStaleLive) {
                    reconciled = historyStore.upsert(
                        token = s.token,
                        programName = s.programName,
                        info = SessionInfo(
                            status = SessionLifecycleStatus.STOPPED,
                            trackedSeconds = s.trackedSeconds,
                            screenshotCount = s.screenshotCount,
                            videoUrl = s.videoUrl,
                            redirectUrl = s.redirectUrl,
                            panelUrl = s.panelUrl
                        )
                    )
                }
            }
            val shizukuOk = runCatching { ShizukuCaptureManager.isAvailableAndGranted() }.getOrDefault(false)
            val shizukuUp = runCatching { ShizukuCaptureManager.isShizukuRunning() }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (linkedPrograms.isEmpty() && loadedLinks.isNotEmpty()) linkedPrograms = loadedLinks
                val byToken = linkedMapOf<String, SavedSession>()
                savedSessions.forEach { byToken[it.token] = it }
                reconciled.forEach { loaded ->
                    val existing = byToken[loaded.token]
                    if (existing == null || loaded.updatedAtMs > existing.updatedAtMs) {
                        byToken[loaded.token] = loaded
                    }
                }
                savedSessions = byToken.values.sortedByDescending { it.updatedAtMs }
                shizukuReady = shizukuOk
                shizukuRunning = shizukuUp
            }
        }
        launch {
            runCatching { pairingManager.fetchPrograms() }.onSuccess { if (it.isNotEmpty()) programs = it }
        }
        launch {
            runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }.onSuccess { availableUpdate = it }
        }
        launch {
            installedApps = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(mainIntent, 0)
                    .mapNotNull { ri ->
                        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == context.packageName) return@mapNotNull null
                        val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                        val icon = runCatching { drawableToBitmap(ri.loadIcon(pm)) }.getOrNull()
                        InstalledAppEntry(label, pkg, icon)
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase() }
            }
        }
    }

    // Sync Top Dot overlay (uses cached overlay permission to avoid 1 Hz Binder IPC)
    LaunchedEffect(topDotEnabled, hasOverlayPerm, state.status, state.displaySeconds, state.screenshotCount) {
        if (topDotEnabled && hasOverlayPerm) {
            topDotController.showOrUpdate(state)
        } else {
            topDotController.hide()
        }
    }

    // Save history updates off the Main thread
    LaunchedEffect(state.token, state.status, state.screenshotCount, state.compiledVideoUrl, state.localMp4Path, state.panelUrl, state.redirectUrl) {
        if (state.token.isNotBlank() && state.status != SessionLifecycleStatus.IDLE) {
            val updated = withContext(Dispatchers.IO) {
                historyStore.upsert(
                    token = state.token,
                    programName = if (state.isLocalMode) "Local MP4" else "Lapse",
                    info = SessionInfo(
                        status = state.status,
                        trackedSeconds = state.trackedSeconds,
                        screenshotCount = state.screenshotCount,
                        videoUrl = state.compiledVideoUrl ?: state.localMp4Path,
                        redirectUrl = state.redirectUrl,
                        panelUrl = state.panelUrl
                    )
                )
            }
            savedSessions = updated
        }
    }

    // Reconcile any stale ACTIVE/PAUSED sessions whenever recorder is IDLE or finished
    LaunchedEffect(state.status, state.token) {
        val isTerminalOrIdle = state.status == SessionLifecycleStatus.IDLE ||
            state.status == SessionLifecycleStatus.COMPLETE ||
            state.status == SessionLifecycleStatus.STOPPED ||
            state.status == SessionLifecycleStatus.FAILED
        if (isTerminalOrIdle) {
            val stale = savedSessions.filter {
                it.status == SessionLifecycleStatus.ACTIVE ||
                    it.status == SessionLifecycleStatus.PAUSED ||
                    it.status == SessionLifecycleStatus.PENDING
            }
            if (stale.isNotEmpty()) {
                val updated = withContext(Dispatchers.IO) {
                    var latest = historyStore.list()
                    stale.forEach { s ->
                        latest = historyStore.upsert(
                            token = s.token,
                            programName = s.programName,
                            info = SessionInfo(
                                status = SessionLifecycleStatus.STOPPED,
                                trackedSeconds = s.trackedSeconds,
                                screenshotCount = s.screenshotCount,
                                videoUrl = s.videoUrl,
                                redirectUrl = s.redirectUrl,
                                panelUrl = s.panelUrl
                            )
                        )
                    }
                    latest
                }
                savedSessions = updated
            }
        }
    }

    // Handle PKCE pair callback without self-cancellation
    LaunchedEffect(Unit) {
        incomingPairCallbackFlow.collect { rawPair ->
            incomingPairCallbackFlow.resetReplayCache()
            if (rawPair.isBlank()) return@collect
            isBusy = true
            pairingManager.completePairing(rawPair)
                .onSuccess { linked ->
                    linkedPrograms = withContext(Dispatchers.IO) { pairingManager.getLinkedPrograms() }
                    webSheet = null
                    showToast("Connected to ${linked.displayName}")
                }
                .onFailure { showToast("Sign in failed: ${it.message}") }
            isBusy = false
        }
    }

    // Handle deep-linked session token without self-cancellation
    LaunchedEffect(Unit) {
        incomingTokenFlow.collect { tok ->
            incomingTokenFlow.resetReplayCache()
            if (tok.isBlank()) return@collect
            activeTab = MainTab.RECORD
            runCatching { api.getSession(tok) }
                .onSuccess { info ->
                    LookoutCaptureService.updateFromExternalSession(tok, info)
                    savedSessions = withContext(Dispatchers.IO) {
                        historyStore.upsert(tok, "Lapse", info)
                    }
                    showToast("Session loaded")
                }
                .onFailure { err ->
                    showToast("Could not load session: ${err.message ?: "invalid link"}")
                }
        }
    }

    // Handle floating bar Rec / App actions without self-cancellation
    LaunchedEffect(Unit) {
        incomingOverlayActionFlow.collect { rawAction ->
            incomingOverlayActionFlow.resetReplayCache()
            if (rawAction.isBlank()) return@collect
            val action = rawAction.substringBefore(":")
            Log.d("LookoutOverlay", "LookoutAppRoot executing overlay action=$action onboardingDone=$onboardingDone isLiveOrPaused=$isLiveOrPaused")
            if (!onboardingDone) {
                uiPrefs.edit().putBoolean("onboarding_done", true).apply()
                onboardingDone = true
            }
            activeTab = MainTab.RECORD
            when (action) {
                TopDotOverlayController.OVERLAY_ACTION_START_RECORD -> {
                    if (!isLiveOrPaused && !isBusy && state.status != SessionLifecycleStatus.COMPILING) {
                        if (recordToCloud && isLinked) {
                            startCloudSession()
                        } else {
                            startLocalSession()
                        }
                    } else if (isLiveOrPaused) {
                        showToast("Recording already active")
                    }
                }
                TopDotOverlayController.OVERLAY_ACTION_OPEN_APP -> {
                    showToast("Lookout Studio")
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = CalmTheme.Surface,
            shape = RoundedCornerShape(16.dp),
            title = { Text("Discard session?", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold) },
            text = { Text("This clears the current preview and removes it from your library.", color = CalmTheme.InkSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    discardCurrentSession()
                }) { Text("Discard", color = CalmTheme.Crimson, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("Cancel", color = CalmTheme.InkSecondary) }
            }
        )
    }

    if (showDisconnectLapseDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectLapseDialog = false },
            containerColor = CalmTheme.Surface,
            shape = RoundedCornerShape(16.dp),
            title = { Text("Disconnect Hack Club Lapse?", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold) },
            text = { Text("You can reconnect anytime. Existing local and cloud sessions remain in your library.", color = CalmTheme.InkSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectLapseDialog = false
                    scope.launch {
                        val updatedLinks = withContext(Dispatchers.IO) {
                            pairingManager.unlinkProgram(primaryProgram.name)
                            pairingManager.getLinkedPrograms()
                        }
                        linkedPrograms = updatedLinks
                        showToast("Disconnected Lapse")
                    }
                }) { Text("Disconnect", color = CalmTheme.Crimson, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectLapseDialog = false }) { Text("Cancel", color = CalmTheme.InkSecondary) }
            }
        )
    }

    webSheet?.let { (title, url) ->
        InAppWebSheet(
            title = title,
            initialUrl = url,
            onPairCallback = { cb ->
                webSheet = null
                incomingPairCallbackFlow.tryEmit(cb)
            },
            onSessionLink = { link ->
                webSheet = null
                LookoutApiClient.extractToken(link)?.let { incomingTokenFlow.tryEmit(it) }
            },
            onOpenExternal = { ext ->
                webSheet = null
                openExternal(ext)
            },
            onDismiss = { webSheet = null }
        )
    }

    nativePublishTarget?.let { (panelToken, fallbackUrl) ->
        var publishedInSheet by remember(panelToken) { mutableStateOf(false) }
        val activeSessionTok = nativePublishSessionToken ?: state.token
        NativePublishDialog(
            panelToken = panelToken,
            fallbackWebUrl = fallbackUrl,
            configuredProject = HackatimeClient.getProject(context),
            sessionToken = activeSessionTok,
            lookoutApi = api,
            onPublished = { res ->
                publishedInSheet = true
                if (activeSessionTok.isNotBlank()) {
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            historyStore.markPublished(activeSessionTok, res.url)
                        }
                        savedSessions = updated
                    }
                    LookoutCaptureService.clearPublishedSessionFrames(context, activeSessionTok, res.url)
                }
                inspectedFrameIdx = null
                showToast(if (res.published) "Published to Lapse!" else "Queued for publishing on Lapse")
            },
            onOpenWebFallback = { url ->
                nativePublishTarget = null
                launchAuthOrWeb("Publish to Lapse", url)
            },
            onCopyUrl = { url -> copyText("Lapse URL", url) },
            onDismiss = {
                nativePublishTarget = null
                if (publishedInSheet && !isLiveOrPaused) {
                    inspectedFrameIdx = null
                    LookoutCaptureService.clearSession(context)
                }
            }
        )
    }

    activeLegalDoc?.let { doc ->
        LegalDocumentDialog(
            doc = doc,
            onDismiss = { activeLegalDoc = null }
        )
    }

    if (showHackatimeDialog) {
        HackatimeSetupDialog(
            installedPackages = installedApps.map { it.packageName to it.label },
            onCopyTermuxCmd = { cmd -> copyText("Termux Hackatime setup", cmd) },
            onOpenUrl = { openExternal(it) },
            onToast = { showToast(it) },
            onDismiss = { showHackatimeDialog = false }
        )
    }

    if (!onboardingDone) {
        OnboardingScreen(
            isLinked = isLinked,
            errorBanner = toastMsg,
            onSignInLapse = { beginPairing(primaryProgram) },
            onContinueToStudio = { preferCloud ->
                recordToCloud = preferCloud
                uiPrefs.edit()
                    .putBoolean("record_to_cloud", preferCloud)
                    .putBoolean("onboarding_done", true)
                    .apply()
                onboardingDone = true
            },
            onOpenLegal = { activeLegalDoc = it }
        )
        return
    }

    playerData?.let { (title, uri, localFile) ->
        InAppVideoPlayerDialog(
            title = title,
            videoUri = uri,
            subtitle = if (localFile != null) "On-device MP4 \u00B7 Looping" else "Cloud MP4 \u00B7 Looping",
            canSaveToGallery = localFile != null,
            onSaveToGallery = localFile?.let { file ->
                {
                    scope.launch {
                        val ok = LocalTimelapseEncoder.saveMp4ToGallery(context, file, "Lookout_${System.currentTimeMillis()}")
                        showToast(if (ok) "Saved to Movies/Lookout" else "Save failed")
                    }
                }
            },
            onEditVideo = when {
                localFile != null -> {
                    {
                        val meta = playerPublishMeta
                        playerData = null
                        editorTarget = VideoEditorTarget.LocalFile(
                            title = title,
                            file = localFile,
                            sessionToken = meta?.first,
                            panelUrl = meta?.second,
                            redirectUrl = meta?.third
                        )
                    }
                }
                playerPublishMeta?.first?.let { !LookoutApiClient.isLocalToken(it) } == true -> {
                    val meta = playerPublishMeta!!
                    {
                        playerData = null
                        editorTarget = VideoEditorTarget.CloudSession(
                            title = "Edit $title",
                            token = meta.first!!,
                            panelUrl = meta.second,
                            redirectUrl = meta.third
                        )
                    }
                }
                else -> null
            },
            onPublishVideo = playerPublishMeta?.takeIf { it.second != null || it.third != null }?.let { (tok, pUrl, rUrl) ->
                {
                    playerData = null
                    openPublish(pUrl, rUrl, tok)
                }
            },
            onShareVideo = localFile?.let { file ->
                {
                    runCatching {
                        val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "video/mp4"
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Share timelapse"))
                    }.onFailure { showToast("Could not share video") }
                }
            },
            onOpenExternal = if (localFile == null) {
                { openExternal(uri.toString()) }
            } else null,
            onDismiss = {
                playerData = null
                playerPublishMeta = null
            }
        )
    }

    editorTarget?.let { target ->
        VideoEditorDialog(
            target = target,
            api = api,
            onLocalExported = { exportedFile, shareAfter ->
                val tok = (target as? VideoEditorTarget.LocalFile)?.sessionToken
                val pUrl = (target as? VideoEditorTarget.LocalFile)?.panelUrl
                val rUrl = (target as? VideoEditorTarget.LocalFile)?.redirectUrl
                if (tok != null) {
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            historyStore.updateVideoUrl(tok, exportedFile.absolutePath)
                        }
                        savedSessions = updated
                    }
                }
                if (tok == null || tok == state.token) {
                    LookoutCaptureService.updateLocalMp4Path(exportedFile.absolutePath)
                }
                editorTarget = null
                if (shareAfter) {
                    runCatching {
                        val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportedFile)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "video/mp4"
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Share edited timelapse"))
                    }.onFailure { showToast("Could not share edited video") }
                } else {
                    playerPublishMeta = Triple(tok, pUrl, rUrl)
                    playerData = Triple("Edited Timelapse", Uri.fromFile(exportedFile), exportedFile)
                }
            },
            onCloudCompiled = { resp ->
                val cloudTarget = target as? VideoEditorTarget.CloudSession
                val tok = cloudTarget?.token
                val pUrl = resp.panelUrl ?: cloudTarget?.panelUrl
                val rUrl = resp.redirectUrl ?: cloudTarget?.redirectUrl
                editorTarget = null
                if (tok != null) {
                    val existing = savedSessions.firstOrNull { it.token == tok }
                    val fallbackSec = existing?.trackedSeconds ?: state.trackedSeconds
                    val fallbackCount = existing?.screenshotCount ?: state.screenshotCount
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            historyStore.upsert(
                                token = tok,
                                programName = existing?.programName ?: "Lapse",
                                info = SessionInfo(
                                    status = resp.status,
                                    trackedSeconds = fallbackSec,
                                    screenshotCount = fallbackCount,
                                    videoUrl = existing?.videoUrl,
                                    redirectUrl = rUrl,
                                    panelUrl = pUrl
                                )
                            )
                        }
                        savedSessions = updated
                    }
                }
                if (pUrl != null || rUrl != null) {
                    openPublish(pUrl, rUrl, tok)
                } else {
                    showToast(
                        if (!resp.instant) "Compiling edited timelapse on Lookout..."
                        else "Saved & compiled edited timelapse!"
                    )
                }
            },
            onPublishToLapse = { pUrl, rUrl, tok ->
                editorTarget = null
                openPublish(pUrl, rUrl, tok)
            },
            onSwitchToLocalFallback = { fallbackFile ->
                val cloudTarget = target as? VideoEditorTarget.CloudSession
                editorTarget = VideoEditorTarget.LocalFile(
                    title = cloudTarget?.title ?: "Edit Timelapse",
                    file = fallbackFile,
                    sessionToken = cloudTarget?.token,
                    panelUrl = null,
                    redirectUrl = null
                )
            },
            onShowMessage = { msg -> showToast(msg) },
            onDismiss = { editorTarget = null }
        )
    }

    val isTablet = LocalConfiguration.current.screenWidthDp >= 600
    Box(modifier = Modifier.fillMaxSize().background(CalmTheme.Canvas)) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isTablet) {
                TabletNavigationRail(
                    selected = activeTab,
                    state = state,
                    isLinked = isLinked,
                    onSelect = { tab -> if (tab != activeTab) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); activeTab = tab } }
                )
            }
            Scaffold(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                containerColor = CalmTheme.Canvas,
                topBar = {
                    MinimalTopBar(
                        tab = activeTab,
                        state = state,
                        isLinked = isLinked
                    )
                },
                bottomBar = {
                    if (!isTablet) {
                        DockedBottomBar(
                            selected = activeTab,
                            onSelect = { tab -> if (tab != activeTab) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); activeTab = tab } }
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = if (isTablet) 1220.dp else 680.dp)
                            .fillMaxSize()
                    ) {


            Crossfade(
                targetState = activeTab,
                animationSpec = tween(150),
                label = "MainTabCrossfade"
            ) { currentTab ->
            when (currentTab) {
                MainTab.RECORD -> RecordScreen(
                    isTablet = isTablet,
                    state = state,
                    source = source,
                    onSourceChange = {
                        if (it != source) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            source = it
                        }
                    },
                    recordToCloud = recordToCloud,
                    onToggleDestination = {
                        if (it != recordToCloud) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            recordToCloud = it
                            uiPrefs.edit().putBoolean("record_to_cloud", it).apply()
                        }
                    },
                    isLinked = isLinked,
                    hackatimeConnected = hackatimeConnected,
                    shizukuReady = shizukuReady,
                    shizukuRunning = shizukuRunning,
                    singleAppCapture = singleAppCapture,
                    onOpenSettings = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        activeTab = MainTab.SETTINGS
                    },
                    onTapLapse = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (isLinked) activeTab = MainTab.SETTINGS else beginPairing(primaryProgram)
                    },
                    onTapHackatime = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showHackatimeDialog = true
                    },
                    onTapShizuku = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        handleShizukuTap()
                    },
                    recentSessions = remember(savedSessions) {
                        savedSessions
                            .filter { it.screenshotCount > 0 }
                            .take(3)
                    },
                    recordThumbCache = recordThumbCache,
                    libraryThumbCache = libraryThumbCache,
                    onWatchSession = ::watchSavedSession,
                    onPublishSession = { s -> openPublish(s.panelUrl, s.redirectUrl, s.token) },
                    onViewAllLibrary = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        activeTab = MainTab.LIBRARY
                    },
                    isBusy = isBusy,
                    isLiveOrPaused = isLiveOrPaused,
                    inspectedFrameIdx = inspectedFrameIdx,
                    onInspectFrame = { idx -> inspectedFrameIdx = if (inspectedFrameIdx == idx) null else idx },
                    onStart = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (recordToCloud) startCloudSession() else startLocalSession()
                    },
                    onPauseResume = {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastControlTapMs >= 150L) {
                            lastControlTapMs = now
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val action = if (state.status == SessionLifecycleStatus.PAUSED) {
                                LookoutCaptureService.ACTION_RESUME
                            } else {
                                LookoutCaptureService.ACTION_PAUSE
                            }
                            LookoutCaptureService.sendCommand(context, action)
                        }
                    },
                    onStop = {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastControlTapMs >= 150L) {
                            lastControlTapMs = now
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                        }
                    },
                    onStopAndEdit = {
                        pendingEditToken = state.token
                        LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP_AND_EDIT)
                        showToast("Stopping & opening Studio Editor...")
                    },
                    onEdit = {
                        val localPath = state.localMp4Path
                        val localFile = localPath?.let { File(it) }?.takeIf { it.exists() }
                        if (!state.isLocalMode && state.token.isNotBlank()) {
                            editorTarget = VideoEditorTarget.CloudSession(
                                title = "Edit Cloud Timelapse",
                                token = state.token,
                                panelUrl = state.panelUrl,
                                redirectUrl = state.redirectUrl,
                                localFallbackFile = localFile
                            )
                        } else if (localFile != null) {
                            editorTarget = VideoEditorTarget.LocalFile(
                                title = "Edit Timelapse",
                                file = localFile,
                                sessionToken = state.token.takeIf { it.isNotBlank() },
                                panelUrl = state.panelUrl,
                                redirectUrl = state.redirectUrl
                            )
                        } else {
                            showToast("No editable video available yet")
                        }
                    },
                    onDiscard = { showDiscardDialog = true },
                    onWatch = {
                        val localPath = state.localMp4Path
                        val tok = state.token.takeIf { it.isNotBlank() }
                        if (!localPath.isNullOrBlank() && File(localPath).exists()) {
                            val f = File(localPath)
                            playerPublishMeta = Triple(tok, state.panelUrl, state.redirectUrl)
                            playerData = Triple("Timelapse", Uri.fromFile(f), f)
                        } else if (!state.compiledVideoUrl.isNullOrBlank()) {
                            playerPublishMeta = Triple(tok, state.panelUrl, state.redirectUrl)
                            playerData = Triple("Cloud Timelapse", Uri.parse(state.compiledVideoUrl), null)
                        }
                    },
                    onPublish = {
                        openPublish(state.panelUrl, state.redirectUrl)
                    },
                    onSaveGallery = {
                        val localPath = state.localMp4Path
                        if (!localPath.isNullOrBlank() && File(localPath).exists()) {
                            scope.launch {
                                val ok = LocalTimelapseEncoder.saveMp4ToGallery(context, File(localPath), "Lookout_${System.currentTimeMillis()}")
                                showToast(if (ok) "Saved to Movies/Lookout" else "Save failed")
                            }
                        }
                    },
                    onCopyLink = {
                        val link = state.redirectUrl ?: state.compiledVideoUrl
                        if (!link.isNullOrBlank()) copyText("Lapse link", link)
                    }
                )

                MainTab.APPS -> AppsScreen(
                    isTablet = isTablet,
                    isLiveOrPaused = isLiveOrPaused,
                    apps = installedApps,
                    search = appSearch,
                    onSearchChange = { appSearch = it },
                    onRecordApp = { pkg ->
                        if (isLiveOrPaused) {
                            val label = installedApps.firstOrNull { it.packageName == pkg }?.label ?: pkg
                            context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                                runCatching { context.startActivity(it) }
                            }
                            showToast("Opened $label \u00B7 Recording continues")
                        } else {
                            source = SourceKind.SCREEN
                            if (recordToCloud && isLinked) startCloudSession(launchPkg = pkg)
                            else startLocalSession(launchPkg = pkg)
                        }
                    }
                )

                MainTab.LIBRARY -> LibraryScreen(
                    isTablet = isTablet,
                    sessions = savedSessions,
                    activeFilter = libraryFilter,
                    onFilterChange = { libraryFilter = it },
                    thumbCache = libraryThumbCache,
                    onStartRecording = { activeTab = MainTab.RECORD },
                    onWatch = ::watchSavedSession,
                    onEdit = { s ->
                        val v = s.videoUrl
                        val localFile = if (!v.isNullOrBlank() && !v.startsWith("http")) File(v).takeIf { it.exists() } else null
                        if (!LookoutApiClient.isLocalToken(s.token) && s.publishedAtMs == null) {
                            editorTarget = VideoEditorTarget.CloudSession(
                                title = "Edit ${s.programName}",
                                token = s.token,
                                panelUrl = s.panelUrl,
                                redirectUrl = s.redirectUrl,
                                localFallbackFile = localFile
                            )
                        } else if (localFile != null) {
                            editorTarget = VideoEditorTarget.LocalFile(
                                title = "Edit ${s.programName}",
                                file = localFile,
                                sessionToken = s.token,
                                panelUrl = s.panelUrl,
                                redirectUrl = s.redirectUrl
                            )
                        } else {
                            showToast("Local video file not found")
                        }
                    },
                    onPublish = { s ->
                        openPublish(s.panelUrl, s.redirectUrl, s.token)
                    },
                    onCopy = { s ->
                        val link = s.redirectUrl ?: s.videoUrl
                        if (!link.isNullOrBlank()) copyText("link", link)
                    },
                    onDelete = { s ->
                        if (state.token == s.token) LookoutCaptureService.clearSession(context)
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                SessionStorage.deleteSessionDir(context, s.token)
                                historyStore.remove(s.token)
                            }
                            savedSessions = updated
                        }
                        showToast("Removed")
                    }
                )

                MainTab.SETTINGS -> SettingsScreen(
                    isTablet = isTablet,
                    topDotEnabled = topDotEnabled,
                    onToggleTopDot = { desired ->
                        if (desired && !Settings.canDrawOverlays(context)) {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                            showToast("Enable 'Appear on top' then toggle again")
                        } else {
                            hasOverlayPerm = Settings.canDrawOverlays(context)
                            TopDotOverlayController.setEnabled(context, desired)
                            topDotEnabled = desired
                            if (desired) topDotController.showOrUpdate(state) else topDotController.hide()
                        }
                    },
                    overlayConfig = overlayConfig,
                    onOverlayConfigChange = { updated ->
                        overlayConfig = updated
                        topDotController.applyConfig(context, updated)
                    },
                    onResetOverlayPosition = {
                        topDotController.resetPosition(context)
                        showToast("Floating bar position reset")
                    },
                    isLinked = isLinked,
                    onSignInLapse = { beginPairing(primaryProgram) },
                    shizukuReady = shizukuReady,
                    shizukuRunning = shizukuRunning,
                    onTapShizuku = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        handleShizukuTap()
                    },
                    hackatimeConnected = hackatimeConnected,
                    hackatimeTodayText = hackatimeLive.todayText,
                    onOpenHackatime = { showHackatimeDialog = true },
                    onUnlinkLapse = { showDisconnectLapseDialog = true },
                    singleAppCapture = singleAppCapture,
                    onToggleSingleApp = { enabled ->
                        singleAppCapture = enabled
                        uiPrefs.edit().putBoolean("single_app_capture", enabled).apply()
                    },
                    localIntervalSec = localIntervalSec,
                    onSelectInterval = {
                        localIntervalSec = it
                        uiPrefs.edit().putInt("local_interval_sec", it).apply()
                    },
                    manualInput = manualInput,
                    onManualInputChange = { manualInput = it },
                    onLoadManual = {
                        val trimmed = manualInput.trim()
                        val panelTok = LapsePanelClient.extractPanelToken(trimmed)
                        when {
                            ProgramPairingManager.parsePairCallback(trimmed) != null -> {
                                incomingPairCallbackFlow.tryEmit(trimmed)
                                manualInput = ""
                            }
                            panelTok != null -> {
                                openPublish(trimmed, null)
                                manualInput = ""
                            }
                            else -> {
                                val tok = LookoutApiClient.extractToken(trimmed)
                                if (tok != null) {
                                    incomingTokenFlow.tryEmit(tok)
                                    manualInput = ""
                                } else {
                                    showToast("Invalid session, publish, or pairing link")
                                }
                            }
                        }
                    },
                    availableUpdate = availableUpdate,
                    isUpdating = isUpdating,
                    onCheckUpdates = {
                        scope.launch {
                            runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                                .onSuccess {
                                    availableUpdate = it
                                    showToast(if (it != null) "Update ${it.versionTag} available" else "Up to date (v${BuildConfig.VERSION_NAME})")
                                }
                                .onFailure { showToast("Update check failed") }
                        }
                    },
                    onInstallUpdate = { upd ->
                        scope.launch {
                            isUpdating = true
                            runCatching { updater.downloadAndTriggerInstall(context, upd) }
                                .onSuccess { res ->
                                    when (res) {
                                        is GitHubAutoUpdater.InstallTriggerResult.Deferred ->
                                            showToast("Downloaded ${res.versionTag} — will install after recording stops")
                                        is GitHubAutoUpdater.InstallTriggerResult.NeedsPermission ->
                                            showToast("Allow 'Install unknown apps' to finish updating")
                                        is GitHubAutoUpdater.InstallTriggerResult.Launched -> Unit
                                    }
                                }
                                .onFailure { showToast("Download failed") }
                            isUpdating = false
                        }
                    },
                    onShowOnboarding = { onboardingDone = false },
                    onOpenLegal = { activeLegalDoc = it }
                )
            }
            }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = toastMsg != null,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                    ) {
                        toastMsg?.let { msg ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CalmTheme.SurfaceSubtle,
                                border = BorderStroke(1.dp, CalmTheme.BorderFocus),
                                modifier = Modifier
                                    .widthIn(max = 520.dp)
                                    .fillMaxWidth()
                                    .clickable { toastState = null }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = msg,
                                        color = CalmTheme.InkPrimary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                                    )
                                    Text(
                                        text = "Dismiss",
                                        color = CalmTheme.InkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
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
private fun MinimalTopBar(
    tab: MainTab,
    state: RecorderUiState,
    isLinked: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CalmTheme.Canvas)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (tab == MainTab.RECORD) "Lookout" else tab.label,
                color = CalmTheme.InkPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp
            )

            val (label, dotColor) = when (state.status) {
                SessionLifecycleStatus.ACTIVE -> "Live \u00B7 ${SessionTimerRatchet.formatDuration(state.displaySeconds)}" to CalmTheme.Crimson
                SessionLifecycleStatus.PAUSED -> "Paused \u00B7 ${SessionTimerRatchet.formatDuration(state.displaySeconds)}" to CalmTheme.Amber
                SessionLifecycleStatus.COMPILING -> "Compiling" to CalmTheme.InkSecondary
                else -> if (isLinked) "Lapse" to CalmTheme.Mint else "Local" to CalmTheme.InkMuted
            }

            Row(
                modifier = Modifier.padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = label,
                    color = if (state.status == SessionLifecycleStatus.ACTIVE) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)
    }
}

@Composable
private fun TabletNavigationRail(
    selected: MainTab,
    state: RecorderUiState,
    isLinked: Boolean,
    onSelect: (MainTab) -> Unit
) {
    Row(modifier = Modifier.fillMaxHeight().background(CalmTheme.Surface)) {
        Column(
            modifier = Modifier
                .width(80.dp)
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CalmTheme.SurfaceRaised)
                        .border(1.dp, CalmTheme.Border, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = LookoutIcons.RecordLens,
                        contentDescription = "Lookout",
                        tint = CalmTheme.Crimson,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                MainTab.entries.forEach { tab ->
                    val active = tab == selected
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) CalmTheme.SurfaceSubtle else Color.Transparent)
                            .clickable { onSelect(tab) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (active) CalmTheme.InkPrimary else CalmTheme.InkMuted,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = tab.label,
                            color = if (active) CalmTheme.InkPrimary else CalmTheme.InkMuted,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
            val dotColor = when (state.status) {
                SessionLifecycleStatus.ACTIVE -> CalmTheme.Crimson
                SessionLifecycleStatus.PAUSED -> CalmTheme.Amber
                else -> if (isLinked) CalmTheme.Mint else CalmTheme.InkMuted
            }
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(CalmTheme.Divider))
    }
}

@Composable
private fun DockedBottomBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CalmTheme.Canvas)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            MainTab.entries.forEach { tab ->
                val active = tab == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) CalmTheme.SurfaceSubtle else Color.Transparent)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (active) CalmTheme.InkPrimary else CalmTheme.InkMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = tab.label,
                        color = if (active) CalmTheme.InkPrimary else CalmTheme.InkMuted,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadinessChip(
    label: String,
    dotColor: Color,
    onClick: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = CalmTheme.Surface,
        border = BorderStroke(1.dp, CalmTheme.Border),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                color = CalmTheme.InkSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RecordScreen(
    isTablet: Boolean = false,
    state: RecorderUiState,
    source: SourceKind,
    onSourceChange: (SourceKind) -> Unit,
    recordToCloud: Boolean,
    onToggleDestination: (Boolean) -> Unit,
    isLinked: Boolean,
    hackatimeConnected: Boolean = false,
    shizukuReady: Boolean = false,
    shizukuRunning: Boolean = false,
    singleAppCapture: Boolean = false,
    onOpenSettings: () -> Unit = {},
    onTapLapse: () -> Unit = {},
    onTapHackatime: () -> Unit = {},
    onTapShizuku: () -> Unit = {},
    recentSessions: List<SavedSession> = emptyList(),
    recordThumbCache: LruCache<Int, ImageBitmap>,
    libraryThumbCache: LruCache<String, ImageBitmap>,
    onWatchSession: (SavedSession) -> Unit = {},
    onPublishSession: (SavedSession) -> Unit = {},
    onViewAllLibrary: () -> Unit = {},
    isBusy: Boolean,
    isLiveOrPaused: Boolean,
    inspectedFrameIdx: Int?,
    onInspectFrame: (Int) -> Unit,
    onStart: () -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit,
    onStopAndEdit: () -> Unit,
    onEdit: () -> Unit,
    onDiscard: () -> Unit,
    onWatch: () -> Unit,
    onPublish: () -> Unit,
    onSaveGallery: () -> Unit,
    onCopyLink: () -> Unit
) {
    val isCompiling = state.status == SessionLifecycleStatus.COMPILING
    val hasCompletedResult = !isLiveOrPaused && !isCompiling &&
        state.status != SessionLifecycleStatus.IDLE &&
        (state.localMp4Path != null || state.compiledVideoUrl != null || state.screenshotCount > 0)

    val activeBytes = remember(state.latestPreviewJpeg, state.recentFrames, inspectedFrameIdx) {
        if (inspectedFrameIdx != null && inspectedFrameIdx in state.recentFrames.indices) {
            state.recentFrames[inspectedFrameIdx]
        } else state.latestPreviewJpeg
    }
    val previewState by produceState<Pair<ImageBitmap, Pair<Int, Int>>?>(initialValue = null, key1 = activeBytes) {
        val bytes = activeBytes
        if (bytes == null) {
            value = null
        } else {
            val decoded = withContext(Dispatchers.Default) {
                runCatching {
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                    val trueW = boundsOpts.outWidth
                    val trueH = boundsOpts.outHeight
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = 2
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                    if (bmp != null) {
                        val dims = if (trueW > 0 && trueH > 0) trueW to trueH else bmp.width to bmp.height
                        bmp to dims
                    } else null
                }.getOrNull()
            }
            if (decoded != null) value = decoded
        }
    }
    val previewBmp = previewState?.first
    val previewDims = previewState?.second
    val thumbCache = recordThumbCache

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 72.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val serviceError = state.lastError
        var errorDismissed by remember(serviceError) { mutableStateOf(false) }
        if (!serviceError.isNullOrBlank() && !errorDismissed) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CalmTheme.CrimsonSoft,
                border = BorderStroke(1.dp, CalmTheme.Crimson.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = serviceError,
                        color = CalmTheme.InkPrimary,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { errorDismissed = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "\u00D7",
                            color = CalmTheme.InkSecondary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (!isLiveOrPaused && !isCompiling) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ReadinessChip(
                    label = if (isLinked) "Lapse \u00B7 Linked" else "Lapse \u00B7 Sign in",
                    dotColor = if (isLinked) CalmTheme.Mint else CalmTheme.Amber,
                    onClick = onTapLapse
                )
                ReadinessChip(
                    label = if (hackatimeConnected) "Hackatime \u00B7 Linked" else "Hackatime \u00B7 Off",
                    dotColor = if (hackatimeConnected) CalmTheme.Mint else CalmTheme.InkMuted,
                    onClick = onTapHackatime
                )
                when {
                    shizukuReady && singleAppCapture -> ReadinessChip(
                        label = "Single-App Picker",
                        dotColor = CalmTheme.Amber,
                        onClick = onOpenSettings
                    )
                    shizukuReady -> ReadinessChip(
                        label = "Shizuku \u00B7 Active",
                        dotColor = CalmTheme.Mint,
                        onClick = onTapShizuku
                    )
                    shizukuRunning -> ReadinessChip(
                        label = "Shizuku \u00B7 Grant",
                        dotColor = CalmTheme.Amber,
                        onClick = onTapShizuku
                    )
                    else -> ReadinessChip(
                        label = "Shizuku \u00B7 Off",
                        dotColor = CalmTheme.InkMuted,
                        onClick = onTapShizuku
                    )
                }
            }
        }

        val heroCard: @Composable () -> Unit = {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CalmTheme.Surface,
                border = BorderStroke(1.dp, CalmTheme.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = when {
                                    isLiveOrPaused -> if (state.status == SessionLifecycleStatus.PAUSED) "Recording Paused" else "Recording Live"
                                    isCompiling -> "Compiling Timelapse \u00B7 ${state.screenshotCount} frames"
                                    hasCompletedResult -> "Finished \u00B7 ${state.screenshotCount} frames"
                                    else -> if (recordToCloud) "Lapse Cloud Timelapse" else "Local On-Device MP4"
                                },
                                color = CalmTheme.InkSecondary,
                                style = MaterialTheme.typography.labelMedium
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (state.status == SessionLifecycleStatus.ACTIVE) {
                                    val pulseTransition = rememberInfiniteTransition(label = "liveDotPulse")
                                    val dotAlpha by pulseTransition.animateFloat(
                                        initialValue = 1f,
                                        targetValue = 0.3f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(900),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "liveDotAlpha"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .alpha(dotAlpha)
                                            .clip(CircleShape)
                                            .background(CalmTheme.Crimson)
                                    )
                                } else if (state.status == SessionLifecycleStatus.PAUSED) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(CalmTheme.Amber)
                                    )
                                } else if (isCompiling) {
                                    CircularProgressIndicator(
                                        color = CalmTheme.InkSecondary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = SessionTimerRatchet.formatDuration(state.displaySeconds),
                                    color = CalmTheme.InkPrimary,
                                    style = MaterialTheme.typography.displayMedium
                                )
                            }
                        }

                        if (hasCompletedResult) {
                            TextButton(onClick = onDiscard) {
                                Text("Discard", color = CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    if (isLiveOrPaused) {
                        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "${state.screenshotCount}",
                                    color = CalmTheme.InkPrimary,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
                                )
                                Text(
                                    text = "Frames",
                                    color = CalmTheme.InkMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Box(Modifier.width(0.5.dp).height(28.dp).background(CalmTheme.Divider))
                            Column(
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = SessionTimerRatchet.formatDuration(state.trackedSeconds),
                                    color = CalmTheme.InkPrimary,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
                                )
                                Text(
                                    text = "Credited",
                                    color = CalmTheme.InkMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Box(Modifier.width(0.5.dp).height(28.dp).background(CalmTheme.Divider))
                            Column(
                                modifier = Modifier.weight(1f).padding(start = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (state.isLocalMode) "Local MP4" else "Lapse Cloud",
                                    color = CalmTheme.InkPrimary,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Mode",
                                    color = CalmTheme.InkMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    var showFrameLightbox by remember { mutableStateOf(false) }

                    if (previewBmp != null && (isLiveOrPaused || hasCompletedResult)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 240.dp, max = 420.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF070709))
                                .border(1.dp, CalmTheme.Border, RoundedCornerShape(10.dp))
                                .clickable { showFrameLightbox = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = previewBmp,
                                contentDescription = "Full-Frame Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            val w = previewDims?.first ?: previewBmp.width
                            val h = previewDims?.second ?: previewBmp.height
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xCC0B0B0D),
                                border = BorderStroke(0.5.dp, CalmTheme.BorderFocus),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "${w}\u00D7${h} \u00B7 Tap to expand",
                                    color = CalmTheme.InkPrimary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (state.recentFrames.size > 1 && (isLiveOrPaused || hasCompletedResult)) {
                        val selectedIdx = inspectedFrameIdx?.coerceIn(0, state.recentFrames.lastIndex)
                            ?: state.recentFrames.lastIndex
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(
                                items = state.recentFrames,
                                key = { _, bytes -> System.identityHashCode(bytes) }
                            ) { idx, bytes ->
                                val cacheKey = System.identityHashCode(bytes)
                                val cached = thumbCache.get(cacheKey)
                                val thumb by produceState<ImageBitmap?>(initialValue = cached, key1 = cacheKey) {
                                    if (value == null) {
                                        val bmp = withContext(Dispatchers.Default) {
                                            runCatching {
                                                val opts = BitmapFactory.Options().apply {
                                                    inSampleSize = 4
                                                    inPreferredConfig = Bitmap.Config.RGB_565
                                                }
                                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                                            }.getOrNull()
                                        }
                                        if (bmp != null) {
                                            thumbCache.put(cacheKey, bmp)
                                            value = bmp
                                        }
                                    }
                                }
                                val isSelected = idx == selectedIdx
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(CalmTheme.Canvas)
                                        .border(
                                            width = if (isSelected) 1.5.dp else 0.75.dp,
                                            color = if (isSelected) CalmTheme.InkPrimary else CalmTheme.Border,
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable { onInspectFrame(idx) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    val thumbBmp = thumb
                                    if (thumbBmp != null) {
                                        Image(
                                            bitmap = thumbBmp,
                                            contentDescription = "Frame ${idx + 1}",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (showFrameLightbox) {
                        val framesForLightbox = remember(state.recentFrames, state.latestPreviewJpeg) {
                            if (state.recentFrames.isNotEmpty()) state.recentFrames
                            else listOfNotNull(state.latestPreviewJpeg)
                        }
                        if (framesForLightbox.isNotEmpty()) {
                            val initialIdx = (inspectedFrameIdx ?: framesForLightbox.lastIndex)
                                .coerceIn(0, framesForLightbox.lastIndex)
                            FrameLightboxDialog(
                                frames = framesForLightbox,
                                initialIndex = initialIdx,
                                onSelectIndex = { idx ->
                                    if (idx in state.recentFrames.indices) onInspectFrame(idx)
                                },
                                onDismiss = { showFrameLightbox = false }
                            )
                        }
                    }
                }
            }
        }

        val controlsPane: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                if (hasCompletedResult) {
                    val canWatch = state.localMp4Path != null || state.compiledVideoUrl != null
                    val canEdit = state.localMp4Path != null || !state.editHoldUntil.isNullOrBlank() || (!state.isLocalMode && state.token.isNotBlank())
                    val canSave = state.localMp4Path != null
                    val canPublish = state.panelUrl != null || state.redirectUrl != null
                    val canCopy = state.redirectUrl != null || state.compiledVideoUrl != null

                    if (canWatch || canEdit || canSave || canPublish || canCopy) Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = CalmTheme.Surface,
                        border = BorderStroke(1.dp, CalmTheme.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (canWatch || canEdit) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    if (canWatch) {
                                        Button(
                                            onClick = onWatch,
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = CalmTheme.ActionPrimaryBg,
                                                contentColor = CalmTheme.ActionPrimaryInk
                                            ),
                                            contentPadding = PaddingValues(vertical = 13.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = LookoutIcons.Play,
                                                contentDescription = null,
                                                tint = CalmTheme.ActionPrimaryInk,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(Modifier.width(7.dp))
                                            Text("Watch MP4", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    if (canEdit) {
                                        Button(
                                            onClick = onEdit,
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (canWatch) CalmTheme.SurfaceSubtle else CalmTheme.ActionPrimaryBg,
                                                contentColor = if (canWatch) CalmTheme.InkPrimary else CalmTheme.ActionPrimaryInk
                                            ),
                                            contentPadding = PaddingValues(vertical = 13.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Edit Video", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                                    }
                                }
                            }

                            if (canSave) {
                                Button(
                                    onClick = onSaveGallery,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CalmTheme.SurfaceRaised,
                                        contentColor = CalmTheme.InkPrimary
                                    ),
                                    border = BorderStroke(1.dp, CalmTheme.Border),
                                    contentPadding = PaddingValues(vertical = 12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Save to Gallery", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                            }

                            if (canPublish || canCopy) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    if (canPublish) {
                                        Button(
                                            onClick = onPublish,
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = CalmTheme.SurfaceRaised,
                                                contentColor = CalmTheme.InkPrimary
                                            ),
                                            border = BorderStroke(1.dp, CalmTheme.Border),
                                            contentPadding = PaddingValues(vertical = 12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Publish", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                                    }
                                    if (canCopy) {
                                        Button(
                                            onClick = onCopyLink,
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = CalmTheme.SurfaceRaised,
                                                contentColor = CalmTheme.InkPrimary
                                            ),
                                            border = BorderStroke(1.dp, CalmTheme.Border),
                                            contentPadding = PaddingValues(vertical = 12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Copy Link", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!isLiveOrPaused && !isCompiling) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CalmTheme.Surface,
                        border = BorderStroke(1.dp, CalmTheme.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(4.dp)) {
                            SourceKind.entries.forEach { item ->
                                val active = source == item
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) CalmTheme.SurfaceSubtle else Color.Transparent)
                                        .then(
                                            if (active) Modifier.border(1.dp, CalmTheme.BorderFocus, RoundedCornerShape(8.dp))
                                            else Modifier
                                        )
                                        .clickable { onSourceChange(item) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = item.label,
                                        color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CalmTheme.Surface,
                        border = BorderStroke(1.dp, CalmTheme.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(4.dp)) {
                            listOf(true to "Lapse Cloud", false to "Local MP4").forEach { (cloud, label) ->
                                val active = recordToCloud == cloud
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) CalmTheme.SurfaceSubtle else Color.Transparent)
                                        .then(
                                            if (active) Modifier.border(1.dp, CalmTheme.BorderFocus, RoundedCornerShape(8.dp))
                                            else Modifier
                                        )
                                        .clickable { onToggleDestination(cloud) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                if (isLiveOrPaused) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = onPauseResume,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.SurfaceSubtle,
                                contentColor = CalmTheme.InkPrimary
                            ),
                            contentPadding = PaddingValues(vertical = 15.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (state.status == SessionLifecycleStatus.PAUSED) LookoutIcons.Play else LookoutIcons.Pause,
                                contentDescription = null,
                                tint = CalmTheme.InkPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = if (state.status == SessionLifecycleStatus.PAUSED) "Resume" else "Pause",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Button(
                            onClick = onStop,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.Crimson,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(vertical = 15.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = LookoutIcons.StopSquare,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text("Stop", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Button(
                        onClick = onStopAndEdit,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CalmTheme.Surface,
                            contentColor = CalmTheme.InkPrimary
                        ),
                        border = BorderStroke(1.dp, CalmTheme.Border),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Stop & Edit Video", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    TextButton(
                        onClick = onDiscard,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("Cancel & Discard", color = CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                } else if (isCompiling) {
                    Button(
                        enabled = false,
                        onClick = {},
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CalmTheme.SurfaceSubtle,
                            contentColor = CalmTheme.InkSecondary,
                            disabledContainerColor = CalmTheme.SurfaceSubtle,
                            disabledContentColor = CalmTheme.InkSecondary
                        ),
                        contentPadding = PaddingValues(vertical = 15.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CircularProgressIndicator(
                            color = CalmTheme.InkSecondary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Compiling timelapse...", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        enabled = !isBusy,
                        onClick = onStart,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CalmTheme.ActionPrimaryBg,
                            contentColor = CalmTheme.ActionPrimaryInk,
                            disabledContainerColor = CalmTheme.SurfaceSubtle,
                            disabledContentColor = CalmTheme.InkMuted
                        ),
                        contentPadding = PaddingValues(vertical = 15.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(color = CalmTheme.ActionPrimaryInk, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Starting...", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(
                                imageVector = if (recordToCloud && !isLinked) LookoutIcons.PlugConnect else LookoutIcons.RecordLens,
                                contentDescription = null,
                                tint = CalmTheme.ActionPrimaryInk,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    recordToCloud && !isLinked -> "Sign in with Lapse"
                                    recordToCloud -> "Start Recording"
                                    else -> "Record Local MP4"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (!hasCompletedResult && recentSessions.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CalmTheme.Surface,
                            border = BorderStroke(1.dp, CalmTheme.Border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Recent Sessions",
                                        color = CalmTheme.InkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    TextButton(
                                        onClick = onViewAllLibrary,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "View all",
                                            color = CalmTheme.InkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                                recentSessions.forEachIndexed { idx, session ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            color = CalmTheme.Divider,
                                            thickness = 0.5.dp,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        )
                                    }
                                    val playable by produceState(
                                        initialValue = session.videoUrl?.startsWith("http") == true,
                                        key1 = session.videoUrl
                                    ) {
                                        value = withContext(Dispatchers.IO) { isSessionVideoPlayable(session.videoUrl) }
                                    }
                                    val canPublishRecent = session.publishedAtMs == null &&
                                        !LookoutApiClient.isLocalToken(session.token) &&
                                        (session.panelUrl != null || session.redirectUrl != null) &&
                                        (session.screenshotCount > 0 || !session.videoUrl.isNullOrBlank())
                                    val relTime = remember(session.updatedAtMs) { formatRelativeSessionTime(session.updatedAtMs) }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (playable) onWatchSession(session) else onViewAllLibrary()
                                            }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SessionThumbnail(
                                            session = session,
                                            cache = libraryThumbCache,
                                            playable = playable
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = session.programName,
                                                color = CalmTheme.InkPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val frameLabel = if (session.screenshotCount == 1) "1 frame" else "${session.screenshotCount} frames"
                                            val meta = buildString {
                                                append(SessionTimerRatchet.formatDuration(session.trackedSeconds))
                                                append(" \u00B7 $frameLabel")
                                                if (relTime.isNotEmpty()) append(" \u00B7 $relTime")
                                            }
                                            Text(
                                                text = meta,
                                                color = CalmTheme.InkSecondary,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (canPublishRecent) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = CalmTheme.SurfaceSubtle,
                                                border = BorderStroke(1.dp, CalmTheme.Border),
                                                modifier = Modifier.clickable { onPublishSession(session) }
                                            ) {
                                                Text(
                                                    text = "Publish",
                                                    color = CalmTheme.InkPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        } else if (session.publishedAtMs != null) {
                                            Text(
                                                text = "Published",
                                                color = CalmTheme.Mint,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isTablet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(modifier = Modifier.weight(1.22f)) { heroCard() }
                Box(modifier = Modifier.weight(0.92f)) { controlsPane() }
            }
        } else {
            heroCard()
            controlsPane()
        }
    }
}

@Composable
private fun AppsScreen(
    isTablet: Boolean = false,
    isLiveOrPaused: Boolean = false,
    apps: List<InstalledAppEntry>,
    search: String,
    onSearchChange: (String) -> Unit,
    onRecordApp: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var onlyCoding by remember { mutableStateOf(false) }

    // Pre-enrich CodingAppRegistry lookup ONCE per installed apps snapshot so rows never re-query
    val enrichedApps = remember(apps) {
        apps.map { app -> app to CodingAppRegistry.findKnownApp(app.packageName) }
    }
    val filtered = remember(enrichedApps, search, onlyCoding) {
        val q = search.trim().lowercase()
        enrichedApps.filter { (app, knownCodingApp) ->
            val matchesQuery = q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            val matchesCoding = !onlyCoding || knownCodingApp != null
            matchesQuery && matchesCoding
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (isLiveOrPaused) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = CalmTheme.Surface,
                border = BorderStroke(1.dp, CalmTheme.Border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(CalmTheme.Mint))
                    Text(
                        text = "Recording active \u00B7 Tap any app to switch without interrupting Lookout",
                        color = CalmTheme.InkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = onSearchChange,
                placeholder = { Text("Search apps...", color = CalmTheme.InkMuted, fontSize = 14.sp) },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSearchChange("") }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("\u00D7", color = CalmTheme.InkSecondary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CalmTheme.Surface,
                    unfocusedContainerColor = CalmTheme.Surface,
                    focusedBorderColor = CalmTheme.BorderFocus,
                    unfocusedBorderColor = CalmTheme.Border,
                    focusedTextColor = CalmTheme.InkPrimary,
                    unfocusedTextColor = CalmTheme.InkPrimary
                ),
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (onlyCoding) CalmTheme.SurfaceSubtle else CalmTheme.Surface,
                border = BorderStroke(1.dp, if (onlyCoding) CalmTheme.BorderFocus else CalmTheme.Border),
                modifier = Modifier.clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onlyCoding = !onlyCoding
                }
            ) {
                Text(
                    text = if (onlyCoding) "Coding" else "All",
                    color = if (onlyCoding) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp)
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = LookoutIcons.ScreenDisplay,
                        contentDescription = null,
                        tint = CalmTheme.InkMuted,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(
                        text = if (apps.isEmpty()) "Loading installed apps..." else "No matching apps",
                        color = CalmTheme.InkPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (search.isNotEmpty() || onlyCoding) {
                        Text(
                            text = "Try a different search or clear active filters.",
                            color = CalmTheme.InkSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = {
                                onSearchChange("")
                                onlyCoding = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.SurfaceSubtle,
                                contentColor = CalmTheme.InkPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Text("Clear filters", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            return
        }

        val renderAppItem: @Composable (InstalledAppEntry, Boolean?, Boolean) -> Unit = { app, isOpenSourceCoding, asCard ->
            val rowContent: @Composable () -> Unit = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRecordApp(app.packageName) }
                        .padding(horizontal = if (asCard) 14.dp else 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (app.icon != null) {
                        Image(
                            bitmap = app.icon,
                            contentDescription = app.label,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CalmTheme.SurfaceRaised)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                app.label,
                                color = CalmTheme.InkPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isOpenSourceCoding != null) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = CalmTheme.SurfaceRaised,
                                    border = BorderStroke(0.5.dp, CalmTheme.Border)
                                ) {
                                    Text(
                                        text = if (isOpenSourceCoding) "FOSS" else "Code",
                                        color = CalmTheme.InkSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(app.packageName, color = CalmTheme.InkMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CalmTheme.SurfaceRaised,
                        border = BorderStroke(1.dp, CalmTheme.Border)
                    ) {
                        Text(
                            text = if (isLiveOrPaused) "Open" else "Record",
                            color = CalmTheme.InkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            if (asCard) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) { rowContent() }
            } else {
                rowContent()
                HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 70.dp))
            }
        }

        if (isTablet) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 290.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                gridItems(filtered, key = { it.first.packageName }) { (app, known) ->
                    renderAppItem(app, known?.isOpenSource, true)
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 72.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.first.packageName }) { (app, known) ->
                    renderAppItem(app, known?.isOpenSource, false)
                }
            }
        }
    }
}

private enum class LibraryFilter(val label: String) {
    ALL("All"),
    CLOUD("Cloud"),
    LOCAL("Local")
}

private fun sessionStatusMeta(status: SessionLifecycleStatus): Pair<String, Color> = when (status) {
    SessionLifecycleStatus.ACTIVE -> "Recording" to CalmTheme.Crimson
    SessionLifecycleStatus.PAUSED -> "Paused" to CalmTheme.Amber
    SessionLifecycleStatus.COMPILING -> "Compiling" to CalmTheme.InkSecondary
    SessionLifecycleStatus.COMPLETE -> "Ready" to CalmTheme.Mint
    SessionLifecycleStatus.STOPPED -> "Stopped" to CalmTheme.InkSecondary
    SessionLifecycleStatus.FAILED -> "Failed" to CalmTheme.Crimson
    SessionLifecycleStatus.PENDING -> "Pending" to CalmTheme.Amber
    SessionLifecycleStatus.IDLE -> "Saved" to CalmTheme.InkMuted
}

private fun formatRelativeSessionTime(updatedAtMs: Long): String {
    if (updatedAtMs <= 0L) return ""
    val diffMs = (System.currentTimeMillis() - updatedAtMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hrs = mins / 60L
    return when {
        mins < 1L -> "Just now"
        mins < 60L -> "${mins}m ago"
        hrs < 24L -> "${hrs}h ago"
        else -> SimpleDateFormat("MMM d \u00B7 HH:mm", Locale.getDefault()).format(Date(updatedAtMs))
    }
}

private fun isSessionVideoPlayable(videoUrl: String?): Boolean {
    if (videoUrl.isNullOrBlank()) return false
    if (videoUrl.startsWith("http")) return true
    val f = File(videoUrl)
    return f.exists() && f.length() > 0L
}

@Composable
private fun SessionThumbnail(
    session: SavedSession,
    cache: LruCache<String, ImageBitmap>,
    playable: Boolean
) {
    val context = LocalContext.current
    val cacheKey = "${session.token}:${session.videoUrl.orEmpty()}"
    val cached = cache.get(cacheKey)
    val thumb by produceState<ImageBitmap?>(initialValue = cached, key1 = cacheKey) {
        if (value == null) {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val safeToken = SessionStorage.sanitizeToken(session.token)
                    val thumbDir = File(context.applicationContext.cacheDir, "thumbs")
                    val cachedThumbFile = File(thumbDir, "$safeToken.jpg")
                    var bmp: Bitmap? = if (cachedThumbFile.isFile && cachedThumbFile.length() > 0L) {
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                        BitmapFactory.decodeFile(cachedThumbFile.absolutePath, opts)
                    } else null

                    if (bmp == null) {
                        val sessionDir = File(
                            File(context.applicationContext.filesDir, "sessions"),
                            safeToken
                        )
                        val frameFile = if (sessionDir.isDirectory) {
                            SessionStorage.listFramesSorted(sessionDir).firstOrNull()
                        } else null
                        if (frameFile != null && frameFile.exists()) {
                            val opts = BitmapFactory.Options().apply {
                                inSampleSize = 4
                                inPreferredConfig = Bitmap.Config.RGB_565
                            }
                            bmp = BitmapFactory.decodeFile(frameFile.absolutePath, opts)
                        }
                    }

                    val v = session.videoUrl
                    if (bmp == null && !v.isNullOrBlank()) {
                        val isRemote = v.startsWith("http://") || v.startsWith("https://")
                        val localMp4 = if (!isRemote) File(v).takeIf { it.exists() && it.length() > 0L } else null
                        if (isRemote || localMp4 != null) {
                            val retriever = MediaMetadataRetriever()
                            try {
                                if (isRemote) {
                                    retriever.setDataSource(v, emptyMap())
                                } else {
                                    retriever.setDataSource(localMp4!!.absolutePath)
                                }
                                bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                    retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 224)
                                } else {
                                    retriever.getFrameAtTime(0L)?.let { raw ->
                                        val w = 320
                                        val h = ((raw.height.toFloat() / raw.width.coerceAtLeast(1)) * w).toInt().coerceIn(96, 320)
                                        val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
                                        if (scaled !== raw) raw.recycle()
                                        scaled
                                    }
                                }
                                if (bmp != null) {
                                    runCatching {
                                        if (!thumbDir.exists()) thumbDir.mkdirs()
                                        cachedThumbFile.outputStream().use { fos ->
                                            bmp!!.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                                        }
                                    }
                                }
                            } finally {
                                runCatching { retriever.release() }
                            }
                        }
                    }
                    bmp?.let { raw ->
                        val compact = if (raw.config != Bitmap.Config.RGB_565) {
                            raw.copy(Bitmap.Config.RGB_565, false)?.also { raw.recycle() } ?: raw
                        } else raw
                        compact.asImageBitmap()
                    }
                }.getOrNull()
            }
            if (decoded != null) {
                cache.put(cacheKey, decoded)
                value = decoded
            }
        }
    }

    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(CalmTheme.SurfaceRaised)
            .border(1.dp, CalmTheme.Border, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = session.programName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = LookoutIcons.Filmstrip,
                contentDescription = null,
                tint = CalmTheme.InkMuted,
                modifier = Modifier.size(18.dp)
            )
        }
        if (playable) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA0B0B0D))
                    .border(0.75.dp, Color(0x33FFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = LookoutIcons.Play,
                    contentDescription = "Play",
                    tint = Color.White,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    isTablet: Boolean = false,
    sessions: List<SavedSession>,
    activeFilter: LibraryFilter,
    onFilterChange: (LibraryFilter) -> Unit,
    thumbCache: LruCache<String, ImageBitmap>,
    onStartRecording: () -> Unit,
    onWatch: (SavedSession) -> Unit,
    onEdit: (SavedSession) -> Unit,
    onPublish: (SavedSession) -> Unit,
    onCopy: (SavedSession) -> Unit,
    onDelete: (SavedSession) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var pendingDelete by remember { mutableStateOf<SavedSession?>(null) }

    val filteredSessions = remember(sessions, activeFilter) {
        when (activeFilter) {
            LibraryFilter.ALL -> sessions
            LibraryFilter.CLOUD -> sessions.filter { !LookoutApiClient.isLocalToken(it.token) }
            LibraryFilter.LOCAL -> sessions.filter { LookoutApiClient.isLocalToken(it.token) }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = CalmTheme.Surface,
            shape = RoundedCornerShape(16.dp),
            title = { Text("Delete timelapse?", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold) },
            text = { Text("This removes \"${target.programName}\" from your library.", color = CalmTheme.InkSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = target
                    pendingDelete = null
                    onDelete(toDelete)
                }) { Text("Delete", color = CalmTheme.Crimson, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = CalmTheme.InkSecondary) }
            }
        )
    }

    if (sessions.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CalmTheme.Surface)
                        .border(1.dp, CalmTheme.Border, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = LookoutIcons.Filmstrip,
                        contentDescription = null,
                        tint = CalmTheme.InkSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text("No timelapses yet", color = CalmTheme.InkPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Recorded cloud sessions and local MP4 timelapses appear here.",
                    color = CalmTheme.InkSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onStartRecording,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CalmTheme.ActionPrimaryBg,
                        contentColor = CalmTheme.ActionPrimaryInk
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text("Start Recording", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }

    val sessionCard: @Composable (SavedSession) -> Unit = { s ->
        val (statusLabel, statusColor) = sessionStatusMeta(s.status)
        val isLocal = LookoutApiClient.isLocalToken(s.token)
        val hasMedia = s.screenshotCount > 0 || !s.videoUrl.isNullOrBlank()
        val canWatch by produceState(
            initialValue = s.videoUrl?.startsWith("http") == true,
            key1 = s.videoUrl
        ) {
            value = withContext(Dispatchers.IO) { isSessionVideoPlayable(s.videoUrl) }
        }
        val hasLocalFile = !s.videoUrl.isNullOrBlank() && !s.videoUrl.startsWith("http") && canWatch
        val canEdit = hasMedia && (hasLocalFile || (!isLocal && s.publishedAtMs == null))
        val isPublished = s.publishedAtMs != null
        val canPublish = !isPublished && !isLocal && hasMedia && (s.panelUrl != null || s.redirectUrl != null)
        val canCopy = s.redirectUrl != null || s.videoUrl != null
        val relTime = remember(s.updatedAtMs) { formatRelativeSessionTime(s.updatedAtMs) }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = CalmTheme.Surface,
            border = BorderStroke(1.dp, CalmTheme.Border),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (canWatch) Modifier.clickable { onWatch(s) } else Modifier)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SessionThumbnail(
                        session = s,
                        cache = thumbCache,
                        playable = canWatch
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s.programName,
                                color = CalmTheme.InkPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                                Text(
                                    text = statusLabel,
                                    color = CalmTheme.InkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        val frameLabel = if (s.screenshotCount == 1) "1 frame" else "${s.screenshotCount} frames"
                        val metaLine = buildString {
                            append("$frameLabel \u00B7 ${SessionTimerRatchet.formatDuration(s.trackedSeconds)}")
                            if (relTime.isNotEmpty()) append(" \u00B7 $relTime")
                        }
                        Text(
                            text = metaLine,
                            color = CalmTheme.InkSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (canWatch || canEdit) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (canWatch) {
                            Button(
                                onClick = { onWatch(s) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CalmTheme.ActionPrimaryBg,
                                    contentColor = CalmTheme.ActionPrimaryInk
                                ),
                                contentPadding = PaddingValues(vertical = 10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                            ) {
                                Text("Watch", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (canEdit) {
                            Button(
                                onClick = { onEdit(s) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (canWatch) CalmTheme.SurfaceSubtle else CalmTheme.ActionPrimaryBg,
                                    contentColor = if (canWatch) CalmTheme.InkPrimary else CalmTheme.ActionPrimaryInk
                                ),
                                contentPadding = PaddingValues(vertical = 10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 40.dp)
                            ) {
                                Text("Edit", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isPublished) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = CalmTheme.MintSoft,
                                border = BorderStroke(0.5.dp, CalmTheme.Mint.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = "Published",
                                    color = CalmTheme.Mint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else if (canPublish) {
                            TextButton(
                                onClick = { onPublish(s) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Publish", color = CalmTheme.InkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (canCopy) {
                            TextButton(
                                onClick = { onCopy(s) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Copy Link", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    TextButton(
                        onClick = { pendingDelete = s },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Delete", color = CalmTheme.InkMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (sessions.size >= 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LibraryFilter.entries.forEach { f ->
                    val active = activeFilter == f
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) CalmTheme.SurfaceSubtle else CalmTheme.Surface,
                        border = BorderStroke(1.dp, if (active) CalmTheme.BorderFocus else CalmTheme.Border),
                        modifier = Modifier.clickable {
                            if (activeFilter != f) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onFilterChange(f)
                            }
                        }
                    ) {
                        Text(
                            text = f.label,
                            color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        if (filteredSessions.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "No ${activeFilter.label.lowercase()} timelapses",
                        color = CalmTheme.InkPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    TextButton(onClick = { onFilterChange(LibraryFilter.ALL) }) {
                        Text("Show all", color = CalmTheme.InkSecondary, fontSize = 13.sp)
                    }
                }
            }
        } else if (isTablet) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 330.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 72.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                gridItems(filteredSessions, key = { it.token }) { s -> sessionCard(s) }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 72.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredSessions, key = { it.token }) { s -> sessionCard(s) }
            }
        }
    }
}

@Composable
private fun unifiedSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = CalmTheme.Mint,
    checkedThumbColor = Color.White,
    uncheckedTrackColor = CalmTheme.SurfaceSubtle,
    uncheckedThumbColor = CalmTheme.InkSecondary,
    uncheckedBorderColor = CalmTheme.Border
)

@Composable
private fun SettingsScreen(
    isTablet: Boolean = false,
    topDotEnabled: Boolean,
    onToggleTopDot: (Boolean) -> Unit,
    overlayConfig: OverlayConfig,
    onOverlayConfigChange: (OverlayConfig) -> Unit,
    onResetOverlayPosition: () -> Unit,
    isLinked: Boolean,
    onSignInLapse: () -> Unit,
    onUnlinkLapse: () -> Unit,
    shizukuReady: Boolean = false,
    shizukuRunning: Boolean = false,
    onTapShizuku: () -> Unit = {},
    hackatimeConnected: Boolean,
    hackatimeTodayText: String?,
    onOpenHackatime: () -> Unit,
    singleAppCapture: Boolean,
    onToggleSingleApp: (Boolean) -> Unit,
    localIntervalSec: Int,
    onSelectInterval: (Int) -> Unit,
    manualInput: String,
    onManualInputChange: (String) -> Unit,
    onLoadManual: () -> Unit,
    availableUpdate: ReleaseUpdate?,
    isUpdating: Boolean,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: (ReleaseUpdate) -> Unit,
    onShowOnboarding: () -> Unit,
    onOpenLegal: (LegalDocument) -> Unit
) {
    val switchColors = unifiedSwitchColors()
    val settingsScroll = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        if (settingsScroll.value > 0) {
            HorizontalDivider(color = CalmTheme.BorderFocus, thickness = 0.5.dp)
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(settingsScroll)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
        val leftColumnCards: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                // Floating Recording Bar Studio (collapsed by default behind a single Customize row)
                var studioExpanded by remember { mutableStateOf(false) }
                val showStudio = studioExpanded
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Floating Recording Bar", color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("Floating pause/stop bar over any app", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                            }
                            Switch(
                                checked = topDotEnabled,
                                onCheckedChange = onToggleTopDot,
                                colors = switchColors
                            )
                        }

                        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CalmTheme.SurfaceRaised)
                                .clickable { studioExpanded = !studioExpanded }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Customize", color = CalmTheme.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (studioExpanded) "\u25B4" else "\u25BE",
                                color = CalmTheme.InkSecondary,
                                fontSize = 13.sp
                            )
                        }

                        AnimatedVisibility(visible = showStudio) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                // Live Inline Preview
                                FloatingBarInlinePreview(config = overlayConfig)

                                // Theme Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Theme", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        OverlayTheme.entries.forEach { t ->
                                            val active = overlayConfig.theme == t
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) CalmTheme.SurfaceSubtle else CalmTheme.Canvas)
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (active) CalmTheme.BorderFocus else CalmTheme.Border,
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .clickable { onOverlayConfigChange(overlayConfig.copy(theme = t)) }
                                                    .padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = t.label,
                                                    color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                // Size Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Size", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        OverlaySize.entries.forEach { s ->
                                            val active = overlayConfig.size == s
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) CalmTheme.SurfaceSubtle else CalmTheme.Canvas)
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (active) CalmTheme.BorderFocus else CalmTheme.Border,
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .clickable { onOverlayConfigChange(overlayConfig.copy(size = s)) }
                                                    .padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = s.label,
                                                    color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }

                                // Opacity Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Opacity", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf(65, 85, 100).forEach { pct ->
                                            val active = overlayConfig.opacityPct == pct
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) CalmTheme.SurfaceSubtle else CalmTheme.Canvas)
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (active) CalmTheme.BorderFocus else CalmTheme.Border,
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .clickable { onOverlayConfigChange(overlayConfig.copy(opacityPct = pct)) }
                                                    .padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "$pct%",
                                                    color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                                    style = MaterialTheme.typography.labelMedium
                                                )
                                            }
                                        }
                                    }
                                }

                                // Visibility Toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text("Show only while recording", color = CalmTheme.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("Auto-hides when idle and re-appears as soon as recording starts", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                                    }
                                    Switch(
                                        checked = overlayConfig.onlyWhileRecording,
                                        onCheckedChange = { onOverlayConfigChange(overlayConfig.copy(onlyWhileRecording = it)) },
                                        colors = switchColors
                                    )
                                }

                                // Auto-collapse Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Auto-collapse", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf(0 to "Off", 5 to "5s", 10 to "10s").forEach { (sec, label) ->
                                            val active = overlayConfig.autoCollapseSec == sec
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) CalmTheme.SurfaceSubtle else CalmTheme.Canvas)
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (active) CalmTheme.BorderFocus else CalmTheme.Border,
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .clickable { onOverlayConfigChange(overlayConfig.copy(autoCollapseSec = sec)) }
                                                    .padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = label,
                                                    color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                                    style = MaterialTheme.typography.labelMedium
                                                )
                                            }
                                        }
                                    }
                                }

                                // Reset Position Button
                                Button(
                                    onClick = onResetOverlayPosition,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CalmTheme.Canvas,
                                        contentColor = CalmTheme.InkPrimary
                                    ),
                                    border = BorderStroke(1.dp, CalmTheme.Border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Reset Position", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }

        val rightColumnCards: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                // Lapse Account
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hack Club Lapse", color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (isLinked) "Connected for 1-tap recording" else "Not connected", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CalmTheme.SurfaceSubtle,
                            border = BorderStroke(1.dp, CalmTheme.Border),
                            modifier = Modifier.clickable(onClick = if (isLinked) onUnlinkLapse else onSignInLapse)
                        ) {
                            Text(
                                text = if (isLinked) "Disconnect" else "Sign in",
                                color = if (isLinked) CalmTheme.InkSecondary else CalmTheme.InkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Hackatime Coding Tracker
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenHackatime() }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Hackatime Coding Tracker", color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (hackatimeConnected) "Connected \u00B7 ${hackatimeTodayText ?: "Active"}" else "Termux, Acode, AndroidIDE & any app",
                                color = if (hackatimeConnected) CalmTheme.Mint else CalmTheme.InkSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CalmTheme.SurfaceSubtle,
                            border = BorderStroke(1.dp, CalmTheme.Border)
                        ) {
                            Text(
                                text = if (hackatimeConnected) "Configure" else "Connect",
                                color = CalmTheme.InkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Shizuku Capture Status
                val shizukuActuallyActive = shizukuReady && !singleAppCapture
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onTapShizuku)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Shizuku Capture", color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    shizukuActuallyActive -> "Active \u00B7 Zero-interruption screen capture"
                                    shizukuReady -> "Granted \u00B7 Turn off Single-App Picker below to use"
                                    shizukuRunning -> "Running \u00B7 Tap Grant to allow capture"
                                    else -> "Not running \u00B7 Using standard MediaProjection"
                                },
                                color = if (shizukuActuallyActive) CalmTheme.Mint else CalmTheme.InkSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (shizukuActuallyActive) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = CalmTheme.MintSoft,
                                border = BorderStroke(0.5.dp, CalmTheme.Mint.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(CalmTheme.Mint))
                                    Text("Active", color = CalmTheme.Mint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = CalmTheme.SurfaceSubtle,
                                border = BorderStroke(1.dp, CalmTheme.Border)
                            ) {
                                Text(
                                    text = when {
                                        shizukuReady -> "Paused"
                                        shizukuRunning -> "Grant"
                                        else -> "Open Shizuku"
                                    },
                                    color = CalmTheme.InkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                // Capture preferences
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Single-App Capture Picker", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Pick one app instead of your full screen", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                            }
                            Switch(
                                checked = singleAppCapture,
                                onCheckedChange = onToggleSingleApp,
                                colors = switchColors
                            )
                        }

                        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Timelapse Speed", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "Local MP4 only \u00B7 Cloud uses Lookout's 1-min interval",
                                    color = CalmTheme.InkSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            val speedPresets = listOf(
                                listOf(2 to "2s \u00B7 Short", 5 to "5s \u00B7 Medium"),
                                listOf(10 to "10s \u00B7 Long", 30 to "30s \u00B7 Marathon")
                            )
                            speedPresets.forEach { rowItems ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    rowItems.forEach { (sec, label) ->
                                        val active = localIntervalSec == sec
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (active) CalmTheme.SurfaceSubtle else CalmTheme.Canvas)
                                                .border(
                                                    width = 1.dp,
                                                    color = if (active) CalmTheme.BorderFocus else CalmTheme.Border,
                                                    shape = RoundedCornerShape(8.dp)
                                                )
                                                .clickable { onSelectInterval(sec) }
                                                .padding(vertical = 9.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Manual Session / Pairing Link (collapsed when Lapse is already linked)
                var manualExpanded by remember(isLinked) { mutableStateOf(!isLinked) }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { manualExpanded = !manualExpanded }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Manual Session or Pairing Link", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                if (!manualExpanded) {
                                    Text("Paste a Lookout session or pairing URL", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                                }
                            }
                            Text(
                                text = if (manualExpanded) "\u25B4" else "\u25BE",
                                color = CalmTheme.InkSecondary,
                                fontSize = 13.sp
                            )
                        }
                        AnimatedVisibility(visible = manualExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = onManualInputChange,
                            placeholder = { Text("https://lookout.hackclub.com/session?token=...", color = CalmTheme.InkMuted, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = CalmTheme.Canvas,
                                unfocusedContainerColor = CalmTheme.Canvas,
                                focusedBorderColor = CalmTheme.BorderFocus,
                                unfocusedBorderColor = CalmTheme.Border,
                                focusedTextColor = CalmTheme.InkPrimary,
                                unfocusedTextColor = CalmTheme.InkPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = onLoadManual,
                            enabled = manualInput.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.SurfaceSubtle,
                                contentColor = CalmTheme.InkPrimary,
                                disabledContainerColor = CalmTheme.SurfaceRaised,
                                disabledContentColor = CalmTheme.InkMuted
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Load Link", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                        }
                        }
                    }
                }

                // Version & Updates
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Lookout Android v${BuildConfig.VERSION_NAME}", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("FOSS \u00B7 GitHub Releases", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                        }
                        if (availableUpdate != null) {
                            val recordingBusy = LookoutCaptureService.state.value.status == SessionLifecycleStatus.ACTIVE ||
                                LookoutCaptureService.state.value.status == SessionLifecycleStatus.PAUSED
                            TextButton(enabled = !isUpdating, onClick = { onInstallUpdate(availableUpdate) }) {
                                Text(
                                    when {
                                        isUpdating -> "Downloading..."
                                        recordingBusy -> "Defer ${availableUpdate.versionTag}"
                                        else -> "Install ${availableUpdate.versionTag}"
                                    },
                                    color = CalmTheme.Mint,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            TextButton(onClick = onCheckUpdates) {
                                Text("Check updates", color = CalmTheme.InkSecondary)
                            }
                        }
                    }
                }

                // Welcome Guide
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onShowOnboarding() }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Welcome Guide", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Re-open the first-time setup screen", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                        }
                        Text("Open", color = CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                // Open Source & Support
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(
                            text = "Open Source & Support",
                            color = CalmTheme.InkSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        val ctx = LocalContext.current
                        val openExternalUrl: (String) -> Unit = { url ->
                            val uri = Uri.parse(url)
                            val res = AuthBrowserLauncher.launch(ctx, uri)
                            if (res is AuthBrowserLauncher.LaunchResult.FallbackToWebView) {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openExternalUrl("https://github.com/partofcosmos-site/lookout-android") }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("GitHub Repository", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Star, report issues, or contribute to Lookout Android", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                            }
                            Text("Open", color = CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openExternalUrl("https://github.com/sponsors/partofcosmos-site") }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sponsor Development", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("Support 100% FOSS Android builds on GitHub Sponsors", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                            }
                            Text("Support", color = CalmTheme.Mint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text("Built With & Shoutouts", color = CalmTheme.InkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "Hack Club Lookout \u00B7 Lapse \u00B7 Hackatime \u00B7 Shizuku \u00B7 Termux \u00B7 Acode",
                                color = CalmTheme.InkSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // About & Legal
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CalmTheme.Surface,
                    border = BorderStroke(1.dp, CalmTheme.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(
                            text = "About & Legal",
                            color = CalmTheme.InkSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        listOf(
                            LegalDocument.PRIVACY to "Privacy Policy",
                            LegalDocument.TERMS to "Terms of Use",
                            LegalDocument.LICENSES to "Open-Source Licenses"
                        ).forEachIndexed { index, (doc, label) ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = CalmTheme.Divider,
                                    thickness = 0.5.dp,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenLegal(doc) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(label, color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("View", color = CalmTheme.InkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }

        if (isTablet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(modifier = Modifier.weight(1f)) { leftColumnCards() }
                Box(modifier = Modifier.weight(1f)) { rightColumnCards() }
            }
        } else {
            leftColumnCards()
            rightColumnCards()
        }
        }
    }
}


@Composable
private fun FloatingBarInlinePreview(config: OverlayConfig) {
    val pillFill = when (config.theme) {
        OverlayTheme.OBSIDIAN -> Color(0xF50B0B0D)
        OverlayTheme.FROSTED -> Color(0xCC19191D)
        OverlayTheme.LIGHT_GLASS -> Color(0xECF4F4F5)
        OverlayTheme.CRIMSON_DARK -> Color(0xE61E1114)
    }
    val pillBorder = when (config.theme) {
        OverlayTheme.OBSIDIAN -> Color(0x24FFFFFF)
        OverlayTheme.FROSTED -> Color(0x33FFFFFF)
        OverlayTheme.LIGHT_GLASS -> Color(0x260B0B0D)
        OverlayTheme.CRIMSON_DARK -> Color(0x55E5484D)
    }
    val textColor = when (config.theme) {
        OverlayTheme.LIGHT_GLASS -> Color(0xFF0B0B0D)
        else -> Color(0xFFF4F4F5)
    }
    val btnFill = when (config.theme) {
        OverlayTheme.OBSIDIAN -> Color(0xFF19191D)
        OverlayTheme.FROSTED -> Color(0x24FFFFFF)
        OverlayTheme.LIGHT_GLASS -> Color(0x140B0B0D)
        OverlayTheme.CRIMSON_DARK -> Color(0xFF2B161B)
    }
    val btnBorder = when (config.theme) {
        OverlayTheme.LIGHT_GLASS -> Color(0x1E0B0B0D)
        OverlayTheme.CRIMSON_DARK -> Color(0x44E5484D)
        else -> Color(0x20FFFFFF)
    }
    val appIconColor = when (config.theme) {
        OverlayTheme.LIGHT_GLASS -> Color(0xFF18181B)
        OverlayTheme.CRIMSON_DARK -> Color(0xFFFCA5A5)
        else -> Color(0xFFA1A1AA)
    }

    val scale = config.size.scale
    val btnSize = (28f * scale).dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CalmTheme.Canvas)
            .border(1.dp, CalmTheme.Border, RoundedCornerShape(12.dp))
            .padding(vertical = 18.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = pillFill,
            border = BorderStroke(1.dp, pillBorder),
            modifier = Modifier.alpha(config.opacityPct.coerceIn(50, 100) / 100f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = (11f * scale).dp, vertical = (6f * scale).dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((6f * scale).dp)
            ) {
                Box(
                    modifier = Modifier
                        .size((8.5f * scale).dp)
                        .clip(CircleShape)
                        .background(CalmTheme.Crimson)
                )
                Text(
                    text = "00:42",
                    color = textColor,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = (11.5f * scale).sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Spacer(Modifier.width((2f * scale).dp))
                Box(
                    modifier = Modifier
                        .size(btnSize)
                        .clip(CircleShape)
                        .background(btnFill)
                        .border(0.75.dp, btnBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(LookoutIcons.Pause, contentDescription = null, tint = textColor, modifier = Modifier.size((12f * scale).dp))
                }
                Box(
                    modifier = Modifier
                        .size(btnSize)
                        .clip(CircleShape)
                        .background(CalmTheme.Crimson)
                        .border(0.75.dp, Color(0x44FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(LookoutIcons.StopSquare, contentDescription = null, tint = Color.White, modifier = Modifier.size((11f * scale).dp))
                }
                Box(
                    modifier = Modifier
                        .size(btnSize)
                        .clip(CircleShape)
                        .background(btnFill)
                        .border(0.75.dp, btnBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy((2f * scale).dp)) { repeat(2) { Row(horizontalArrangement = Arrangement.spacedBy((2f * scale).dp)) { repeat(2) { Box(Modifier.size((4f * scale).dp).clip(RoundedCornerShape(1.dp)).background(appIconColor)) } } } }
                }
            }
        }
    }
}

@Composable
private fun FrameLightboxDialog(
    frames: List<ByteArray>,
    initialIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    if (frames.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    var currentIndex by remember { mutableIntStateOf(initialIndex.coerceIn(0, frames.lastIndex)) }
    var pinnedFrameId by remember { mutableIntStateOf(System.identityHashCode(frames[initialIndex.coerceIn(0, frames.lastIndex)])) }
    val resolvedIdx = frames.indexOfFirst { System.identityHashCode(it) == pinnedFrameId }
    val safeIndex = if (resolvedIdx >= 0) resolvedIdx else currentIndex.coerceIn(0, frames.lastIndex)
    val activeBytes = frames[safeIndex]
    val activeFrameId = System.identityHashCode(activeBytes)
    var zoomScale by remember(activeFrameId) { mutableFloatStateOf(1f) }
    var panOffset by remember(activeFrameId) { mutableStateOf(Offset.Zero) }

    var displayedBmp by remember(activeFrameId) { mutableStateOf<ImageBitmap?>(null) }
    var trueDims by remember(activeFrameId) { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(activeFrameId) {
        val bytes = activeBytes
        val decoded = withContext(Dispatchers.Default) {
            runCatching {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                val trueW = boundsOpts.outWidth
                val trueH = boundsOpts.outHeight
                val maxDim = maxOf(trueW, trueH)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = if (maxDim > 1600) 2 else 1
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                if (bmp != null) {
                    val dims = if (trueW > 0 && trueH > 0) trueW to trueH else bmp.width to bmp.height
                    bmp to dims
                } else null
            }.getOrNull()
        }
        if (decoded != null) {
            displayedBmp = decoded.first
            trueDims = decoded.second
        }
    }

    val activeBmp = displayedBmp

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CalmTheme.Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Frame ${safeIndex + 1} of ${frames.size}",
                        color = CalmTheme.InkPrimary,
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (activeBmp != null) {
                        val w = trueDims?.first ?: activeBmp.width
                        val h = trueDims?.second ?: activeBmp.height
                        Text(
                            text = "${w}\u00D7${h} \u00B7 Pinch to zoom (${"%.1f".format(zoomScale)}x)",
                            color = CalmTheme.InkSecondary,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold)
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF050507))
                    .pointerInput(safeIndex) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (zoomScale * zoom).coerceIn(1f, 4f)
                            zoomScale = newScale
                            if (newScale > 1.01f) {
                                val maxX = (size.width * (newScale - 1f)) * 0.5f
                                val maxY = (size.height * (newScale - 1f)) * 0.5f
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                )
                            } else {
                                panOffset = Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (activeBmp != null) {
                    Image(
                        bitmap = activeBmp,
                        contentDescription = "Full-Screen Frame ${safeIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panOffset.x,
                                translationY = panOffset.y
                            )
                    )
                } else {
                    CircularProgressIndicator(
                        color = CalmTheme.InkSecondary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CalmTheme.Surface
            ) {
                Column {
                    HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (safeIndex > 0) {
                                    val nextIdx = safeIndex - 1
                                    currentIndex = nextIdx
                                    pinnedFrameId = System.identityHashCode(frames[nextIdx])
                                    onSelectIndex(nextIdx)
                                }
                            },
                            enabled = safeIndex > 0,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.SurfaceSubtle,
                                contentColor = CalmTheme.InkPrimary,
                                disabledContainerColor = CalmTheme.SurfaceRaised,
                                disabledContentColor = CalmTheme.InkMuted
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Prev", fontWeight = FontWeight.Medium)
                        }

                        if (zoomScale > 1.05f) {
                            TextButton(
                                onClick = {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                }
                            ) {
                                Text("1x", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Button(
                            onClick = {
                                if (safeIndex < frames.lastIndex) {
                                    val nextIdx = safeIndex + 1
                                    currentIndex = nextIdx
                                    pinnedFrameId = System.identityHashCode(frames[nextIdx])
                                    onSelectIndex(nextIdx)
                                }
                            },
                            enabled = safeIndex < frames.lastIndex,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.SurfaceSubtle,
                                contentColor = CalmTheme.InkPrimary,
                                disabledContainerColor = CalmTheme.SurfaceRaised,
                                disabledContentColor = CalmTheme.InkMuted
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Next", fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
