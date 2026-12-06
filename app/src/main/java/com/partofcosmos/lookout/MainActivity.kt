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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.capture.RecorderUiState
import com.partofcosmos.lookout.capture.TopDotOverlayController
import android.content.Context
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
import com.partofcosmos.lookout.ui.InAppVideoPlayerDialog
import com.partofcosmos.lookout.ui.InAppWebSheet
import com.partofcosmos.lookout.ui.LookoutIcons
import com.partofcosmos.lookout.ui.NativePublishDialog
import com.partofcosmos.lookout.ui.OnboardingScreen
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

// Calm Slack / Yuma matte graphite tokens — zero neon borders, zero box-in-a-box clutter
private object CalmTheme {
    val Canvas = Color(0xFF101116)
    val Surface = Color(0xFF181A22)
    val SurfaceHigh = Color(0xFF222530)
    val Divider = Color(0xFF242733)
    val InkPrimary = Color(0xFFF3F4F6)
    val InkSecondary = Color(0xFF9398AA)
    val InkMuted = Color(0xFF5F6476)
    val Crimson = Color(0xFFEC3750)
    val CrimsonSoft = Color(0xFF2E151B)
    val Mint = Color(0xFF22C55E)
    val MintSoft = Color(0xFF13261C)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF292011)
}

private enum class MainTab(val label: String, val icon: ImageVector) {
    RECORD("Record", LookoutIcons.RecordLens),
    APPS("Apps", LookoutIcons.ScreenDisplay),
    LIBRARY("Library", LookoutIcons.Filmstrip),
    SETTINGS("Settings", LookoutIcons.PlugConnect)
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

    private val incomingTokenFlow = MutableStateFlow("")
    private val incomingPairCallbackFlow = MutableStateFlow("")
    private val incomingOverlayActionFlow = MutableStateFlow("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        handleIncomingIntent(intent)

        setContent {
            val colors = darkColorScheme(
                primary = CalmTheme.Crimson,
                onPrimary = Color.White,
                background = CalmTheme.Canvas,
                surface = CalmTheme.Surface,
                surfaceVariant = CalmTheme.SurfaceHigh,
                onBackground = CalmTheme.InkPrimary,
                onSurface = CalmTheme.InkPrimary,
                onSurfaceVariant = CalmTheme.InkSecondary,
                outline = CalmTheme.Divider
            )
            MaterialTheme(colorScheme = colors) {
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
            incomingOverlayActionFlow.value = "$overlayAction:${System.nanoTime()}"
        }
        val raw = intent?.data?.toString() ?: return
        if (ProgramPairingManager.parsePairCallback(raw) != null) {
            incomingPairCallbackFlow.value = raw
            return
        }
        LookoutApiClient.extractToken(raw)?.let { incomingTokenFlow.value = it }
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
    incomingTokenFlow: MutableStateFlow<String>,
    incomingPairCallbackFlow: MutableStateFlow<String>,
    incomingOverlayActionFlow: MutableStateFlow<String>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { LookoutApiClient() }
    val updater = remember { GitHubAutoUpdater() }
    val pairingManager = remember { ProgramPairingManager(context) }
    val historyStore = remember { SessionHistoryStore(context) }
    val topDotController = remember { TopDotOverlayController.getInstance(context.applicationContext) }

    val state by LookoutCaptureService.state.collectAsState()
    val incomingToken by incomingTokenFlow.collectAsState()
    val incomingPair by incomingPairCallbackFlow.collectAsState()
    val incomingOverlayAction by incomingOverlayActionFlow.collectAsState()

    var activeTab by remember { mutableStateOf(MainTab.RECORD) }
    var source by remember { mutableStateOf(SourceKind.SCREEN) }
    var recordToCloud by remember { mutableStateOf(true) }
    var singleAppCapture by remember { mutableStateOf(false) }
    var localIntervalSec by remember { mutableIntStateOf(5) }
    var programs by remember { mutableStateOf(listOf(FALLBACK_LAPSE)) }
    var linkedPrograms by remember { mutableStateOf(pairingManager.getLinkedPrograms()) }
    var savedSessions by remember { mutableStateOf(historyStore.list()) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var appSearch by remember { mutableStateOf("") }
    var manualInput by remember { mutableStateOf("") }
    var topDotEnabled by remember {
        mutableStateOf(TopDotOverlayController.isEnabled(context) && Settings.canDrawOverlays(context))
    }

    var isBusy by remember { mutableStateOf(false) }
    var pendingToken by remember { mutableStateOf<String?>(null) }
    var pendingLaunchPkg by remember { mutableStateOf<String?>(null) }
    var inspectedFrameIdx by remember { mutableStateOf<Int?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val uiPrefs = remember { context.getSharedPreferences("lookout_ui_prefs", Context.MODE_PRIVATE) }
    var onboardingDone by remember { mutableStateOf(uiPrefs.getBoolean("onboarding_done", false)) }
    var webSheet by remember { mutableStateOf<Pair<String, String>?>(null) }
    var nativePublishTarget by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var playerData by remember { mutableStateOf<Triple<String, Uri, File?>?>(null) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var isUpdating by remember { mutableStateOf(false) }

    val primaryProgram = programs.firstOrNull { it.isLinkable } ?: FALLBACK_LAPSE
    val isLinked = linkedPrograms.any { it.program == primaryProgram.name }
    val isLiveOrPaused = state.status == SessionLifecycleStatus.ACTIVE || state.status == SessionLifecycleStatus.PAUSED

    fun showToast(msg: String) {
        toastMsg = msg
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showToast("Copied $label")
    }

    fun openExternal(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    fun openPublish(panelUrl: String?, redirectUrl: String?) {
        val token = LapsePanelClient.extractPanelToken(panelUrl)
        when {
            token != null -> nativePublishTarget = token to redirectUrl
            !redirectUrl.isNullOrBlank() -> webSheet = "Publish to Lapse" to redirectUrl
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
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(it) }
                }
            }
        } else {
            showToast("Screen capture cancelled")
        }
    }

    fun launchCapture(token: String, launchPkg: String? = null) {
        inspectedFrameIdx = null
        pendingToken = token
        pendingLaunchPkg = launchPkg
        if (source == SourceKind.SCREEN || !launchPkg.isNullOrBlank()) {
            val mpm = context.getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !singleAppCapture) {
                mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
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
            webSheet = "Sign in to ${program.displayName}" to uri.toString()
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
                    LookoutCaptureService.updateFromExternalSession(res.sessionToken, res.sessionInfo)
                    savedSessions = historyStore.upsert(res.sessionToken, primaryProgram.displayName, res.sessionInfo)
                    launchCapture(res.sessionToken, launchPkg)
                }
                is InstantStartResult.NeedsRePair -> {
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    beginPairing(primaryProgram)
                }
                is InstantStartResult.Failed -> showToast(res.message)
            }
            isBusy = false
        }
    }

    fun startLocalSession(launchPkg: String? = null) {
        val localTok = LookoutApiClient.generateLocalToken()
        LookoutCaptureService.clearSession()
        launchCapture(localTok, launchPkg)
    }

    fun discardCurrentSession() {
        val tok = state.token
        if (isLiveOrPaused) {
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
        }
        if (tok.isNotBlank()) {
            savedSessions = historyStore.remove(tok)
        }
        state.localMp4Path?.let { runCatching { File(it).parentFile?.deleteRecursively() } }
        inspectedFrameIdx = null
        LookoutCaptureService.clearSession()
        showToast("Session discarded")
    }

    // Boot tasks
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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

    // Sync Top Dot overlay
    LaunchedEffect(topDotEnabled, state.status, state.displaySeconds, state.screenshotCount) {
        if (topDotEnabled && Settings.canDrawOverlays(context)) {
            topDotController.showOrUpdate(state)
        } else {
            topDotController.hide()
        }
    }

    // Save history updates
    LaunchedEffect(state.token, state.status, state.screenshotCount, state.compiledVideoUrl, state.localMp4Path, state.panelUrl, state.redirectUrl) {
        if (state.token.isNotBlank() && state.status != SessionLifecycleStatus.IDLE) {
            savedSessions = historyStore.upsert(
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
    }

    // Handle PKCE pair callback
    LaunchedEffect(incomingPair) {
        if (incomingPair.isNotBlank()) {
            incomingPairCallbackFlow.value = ""
            isBusy = true
            pairingManager.completePairing(incomingPair)
                .onSuccess { linked ->
                    linkedPrograms = pairingManager.getLinkedPrograms()
                    webSheet = null
                    showToast("Connected to ${linked.displayName}")
                }
                .onFailure { showToast("Sign in failed: ${it.message}") }
            isBusy = false
        }
    }

    // Handle deep-linked session token
    LaunchedEffect(incomingToken) {
        if (incomingToken.isNotBlank()) {
            val tok = incomingToken
            incomingTokenFlow.value = ""
            activeTab = MainTab.RECORD
            runCatching { api.getSession(tok) }
                .onSuccess { info ->
                    LookoutCaptureService.updateFromExternalSession(tok, info)
                    savedSessions = historyStore.upsert(tok, "Lapse", info)
                    showToast("Session loaded")
                }
        }
    }

    // Handle floating bar Rec / App actions
    LaunchedEffect(incomingOverlayAction) {
        if (incomingOverlayAction.isNotBlank()) {
            val action = incomingOverlayAction.substringBefore(":")
            incomingOverlayActionFlow.value = ""
            Log.d("LookoutOverlay", "LookoutAppRoot executing overlay action=$action onboardingDone=$onboardingDone isLiveOrPaused=$isLiveOrPaused")
            if (!onboardingDone) {
                uiPrefs.edit().putBoolean("onboarding_done", true).apply()
                onboardingDone = true
            }
            activeTab = MainTab.RECORD
            when (action) {
                TopDotOverlayController.OVERLAY_ACTION_START_RECORD -> {
                    if (!isLiveOrPaused && !isBusy) {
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
            shape = RoundedCornerShape(20.dp),
            title = { Text("Discard session?", color = CalmTheme.InkPrimary, fontWeight = FontWeight.SemiBold) },
            text = { Text("This clears the current preview and removes it from your library.", color = CalmTheme.InkSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    discardCurrentSession()
                }) { Text("Discard", color = CalmTheme.Crimson, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("Cancel", color = CalmTheme.InkSecondary) }
            }
        )
    }

    webSheet?.let { (title, url) ->
        InAppWebSheet(
            title = title,
            initialUrl = url,
            onPairCallback = { cb ->
                webSheet = null
                incomingPairCallbackFlow.value = cb
            },
            onSessionLink = { link ->
                webSheet = null
                LookoutApiClient.extractToken(link)?.let { incomingTokenFlow.value = it }
            },
            onOpenExternal = { ext ->
                webSheet = null
                openExternal(ext)
            },
            onDismiss = { webSheet = null }
        )
    }

    nativePublishTarget?.let { (panelToken, fallbackUrl) ->
        NativePublishDialog(
            panelToken = panelToken,
            fallbackWebUrl = fallbackUrl,
            onPublished = { res ->
                showToast(if (res.published) "Published to Lapse!" else "Queued for publishing on Lapse")
            },
            onOpenWebFallback = { url ->
                nativePublishTarget = null
                webSheet = "Publish to Lapse" to url
            },
            onCopyUrl = { url -> copyText("Lapse URL", url) },
            onDismiss = { nativePublishTarget = null }
        )
    }

    if (!onboardingDone) {
        OnboardingScreen(
            isLinked = isLinked,
            errorBanner = toastMsg,
            onSignInLapse = { beginPairing(primaryProgram) },
            onContinueToStudio = { preferCloud ->
                recordToCloud = preferCloud
                uiPrefs.edit().putBoolean("onboarding_done", true).apply()
                onboardingDone = true
            }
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
            onShareVideo = localFile?.let { file ->
                {
                    val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share timelapse"))
                }
            },
            onDismiss = { playerData = null }
        )
    }

    Scaffold(
        containerColor = CalmTheme.Canvas,
        topBar = {
            MinimalTopBar(
                tab = activeTab,
                state = state,
                isLinked = isLinked
            )
        },
        bottomBar = {
            DockedBottomBar(
                selected = activeTab,
                onSelect = { activeTab = it }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = toastMsg != null) {
                toastMsg?.let { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CalmTheme.SurfaceHigh)
                            .clickable { toastMsg = null }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(msg, color = CalmTheme.InkPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("Dismiss", color = CalmTheme.InkMuted, fontSize = 12.sp)
                    }
                }
            }

            when (activeTab) {
                MainTab.RECORD -> RecordScreen(
                    state = state,
                    source = source,
                    onSourceChange = { source = it },
                    recordToCloud = recordToCloud,
                    onToggleDestination = { recordToCloud = it },
                    isLinked = isLinked,
                    isBusy = isBusy,
                    isLiveOrPaused = isLiveOrPaused,
                    inspectedFrameIdx = inspectedFrameIdx,
                    onInspectFrame = { idx -> inspectedFrameIdx = if (inspectedFrameIdx == idx) null else idx },
                    onStart = {
                        if (recordToCloud) startCloudSession() else startLocalSession()
                    },
                    onPauseResume = {
                        val action = if (state.status == SessionLifecycleStatus.PAUSED) {
                            LookoutCaptureService.ACTION_RESUME
                        } else {
                            LookoutCaptureService.ACTION_PAUSE
                        }
                        LookoutCaptureService.sendCommand(context, action)
                    },
                    onStop = { LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP) },
                    onDiscard = { showDiscardDialog = true },
                    onWatch = {
                        val localPath = state.localMp4Path
                        if (!localPath.isNullOrBlank() && File(localPath).exists()) {
                            val f = File(localPath)
                            playerData = Triple("Timelapse", Uri.fromFile(f), f)
                        } else if (!state.compiledVideoUrl.isNullOrBlank()) {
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
                    apps = installedApps,
                    search = appSearch,
                    onSearchChange = { appSearch = it },
                    onRecordApp = { pkg ->
                        source = SourceKind.SCREEN
                        if (recordToCloud && isLinked) startCloudSession(launchPkg = pkg)
                        else startLocalSession(launchPkg = pkg)
                    }
                )

                MainTab.LIBRARY -> LibraryScreen(
                    sessions = savedSessions,
                    onWatch = { s ->
                        val v = s.videoUrl ?: return@LibraryScreen
                        if (v.startsWith("http")) {
                            playerData = Triple(s.programName, Uri.parse(v), null)
                        } else {
                            val f = File(v)
                            if (f.exists()) playerData = Triple(s.programName, Uri.fromFile(f), f)
                            else showToast("Local file no longer exists")
                        }
                    },
                    onPublish = { s ->
                        openPublish(s.panelUrl, s.redirectUrl)
                    },
                    onCopy = { s ->
                        val link = s.redirectUrl ?: s.videoUrl
                        if (!link.isNullOrBlank()) copyText("link", link)
                    },
                    onDelete = { s ->
                        savedSessions = historyStore.remove(s.token)
                        if (state.token == s.token) LookoutCaptureService.clearSession()
                        showToast("Removed")
                    }
                )

                MainTab.SETTINGS -> SettingsScreen(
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
                            TopDotOverlayController.setEnabled(context, desired)
                            topDotEnabled = desired
                            if (desired) topDotController.showOrUpdate(state) else topDotController.hide()
                        }
                    },
                    isLinked = isLinked,
                    onSignInLapse = { beginPairing(primaryProgram) },
                    onUnlinkLapse = {
                        scope.launch {
                            pairingManager.unlinkProgram(primaryProgram.name)
                            linkedPrograms = pairingManager.getLinkedPrograms()
                            showToast("Disconnected Lapse")
                        }
                    },
                    singleAppCapture = singleAppCapture,
                    onToggleSingleApp = { singleAppCapture = it },
                    localIntervalSec = localIntervalSec,
                    onSelectInterval = { localIntervalSec = it },
                    manualInput = manualInput,
                    onManualInputChange = { manualInput = it },
                    onLoadManual = {
                        if (ProgramPairingManager.parsePairCallback(manualInput) != null) {
                            incomingPairCallbackFlow.value = manualInput.trim()
                            manualInput = ""
                        } else {
                            val tok = LookoutApiClient.extractToken(manualInput)
                            if (tok != null) {
                                incomingTokenFlow.value = tok
                                manualInput = ""
                            } else {
                                showToast("Invalid session or pairing link")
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
                                .onFailure { showToast("Download failed") }
                            isUpdating = false
                        }
                    },
                    onShowOnboarding = { onboardingDone = false }
                )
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CalmTheme.Canvas)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = if (tab == MainTab.RECORD) "Lookout" else tab.label,
            color = CalmTheme.InkPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )

        val (label, dotColor, bgColor) = when (state.status) {
            SessionLifecycleStatus.ACTIVE -> Triple("Live \u00B7 ${SessionTimerRatchet.formatDuration(state.displaySeconds)}", CalmTheme.Crimson, CalmTheme.CrimsonSoft)
            SessionLifecycleStatus.PAUSED -> Triple("Paused", CalmTheme.Amber, CalmTheme.AmberSoft)
            SessionLifecycleStatus.COMPILING -> Triple("Compiling", CalmTheme.InkSecondary, CalmTheme.SurfaceHigh)
            else -> if (isLinked) Triple("Lapse", CalmTheme.Mint, CalmTheme.MintSoft) else Triple("Local", CalmTheme.InkSecondary, CalmTheme.Surface)
        }

        Surface(shape = RoundedCornerShape(999.dp), color = bgColor) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(text = label, color = dotColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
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
        HorizontalDivider(color = CalmTheme.Divider, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            MainTab.entries.forEach { tab ->
                val active = tab == selected
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) CalmTheme.SurfaceHigh else Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (active) CalmTheme.InkPrimary else CalmTheme.InkMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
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
private fun RecordScreen(
    state: RecorderUiState,
    source: SourceKind,
    onSourceChange: (SourceKind) -> Unit,
    recordToCloud: Boolean,
    onToggleDestination: (Boolean) -> Unit,
    isLinked: Boolean,
    isBusy: Boolean,
    isLiveOrPaused: Boolean,
    inspectedFrameIdx: Int?,
    onInspectFrame: (Int) -> Unit,
    onStart: () -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit,
    onDiscard: () -> Unit,
    onWatch: () -> Unit,
    onPublish: () -> Unit,
    onSaveGallery: () -> Unit,
    onCopyLink: () -> Unit
) {
    val hasCompletedResult = !isLiveOrPaused &&
        state.status != SessionLifecycleStatus.IDLE &&
        (state.localMp4Path != null || state.compiledVideoUrl != null || state.screenshotCount > 0)

    val activeBytes = remember(state.latestPreviewJpeg, state.recentFrames, inspectedFrameIdx) {
        if (inspectedFrameIdx != null && inspectedFrameIdx in state.recentFrames.indices) {
            state.recentFrames[inspectedFrameIdx]
        } else state.latestPreviewJpeg
    }
    val previewBmp = remember(activeBytes) {
        activeBytes?.let { b -> runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // 1. Hero Timer & Preview Surface (clean, borderless tonal card)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = CalmTheme.Surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = if (isLiveOrPaused) {
                                "${state.screenshotCount} frames \u00B7 ${state.trackedSeconds}s credited"
                            } else if (hasCompletedResult) {
                                "Finished \u00B7 ${state.screenshotCount} frames"
                            } else {
                                if (recordToCloud) "Lapse Cloud Timelapse" else "Local On-Device MP4"
                            },
                            color = CalmTheme.InkSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = SessionTimerRatchet.formatDuration(state.displaySeconds),
                            color = CalmTheme.InkPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.5).sp
                        )
                    }

                    if (hasCompletedResult) {
                        TextButton(onClick = onDiscard) {
                            Text("Discard", color = CalmTheme.InkSecondary, fontSize = 13.sp)
                        }
                    }
                }

                if (previewBmp != null && (isLiveOrPaused || hasCompletedResult)) {
                    Image(
                        bitmap = previewBmp,
                        contentDescription = "Preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }

                if (state.recentFrames.size > 1 && (isLiveOrPaused || hasCompletedResult)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(state.recentFrames) { idx, bytes ->
                            val thumb = remember(bytes) {
                                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                            }
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 64.dp, height = 40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onInspectFrame(idx) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Clean Result Actions (ONLY shown when finished — and 1-tap Discard clears it!)
        if (hasCompletedResult) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = CalmTheme.Surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (state.localMp4Path != null || state.compiledVideoUrl != null) {
                            Button(
                                onClick = onWatch,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.Mint, contentColor = Color.Black),
                                contentPadding = PaddingValues(vertical = 13.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Watch MP4", fontWeight = FontWeight.Bold) }
                        }
                        if (state.localMp4Path != null) {
                            Button(
                                onClick = onSaveGallery,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.SurfaceHigh, contentColor = CalmTheme.InkPrimary),
                                contentPadding = PaddingValues(vertical = 13.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Save") }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (state.panelUrl != null || state.redirectUrl != null) {
                            Button(
                                onClick = onPublish,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.SurfaceHigh, contentColor = CalmTheme.InkPrimary),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Publish") }
                        }
                        if (state.redirectUrl != null || state.compiledVideoUrl != null) {
                            Button(
                                onClick = onCopyLink,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.SurfaceHigh, contentColor = CalmTheme.InkPrimary),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Copy Link") }
                        }
                    }
                }
            }
        }

        // 3. Clean Source & Mode Pickers (hidden while actively recording)
        if (!isLiveOrPaused) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CalmTheme.Surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(4.dp)) {
                    SourceKind.entries.forEach { item ->
                        val active = source == item
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) CalmTheme.SurfaceHigh else Color.Transparent)
                                .clickable { onSourceChange(item) }
                                .padding(vertical = 11.dp),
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                listOf(true to "Lapse Cloud", false to "Local MP4").forEach { (cloud, label) ->
                    val active = recordToCloud == cloud
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) CalmTheme.SurfaceHigh else CalmTheme.Surface)
                            .clickable { onToggleDestination(cloud) }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        // 4. Primary Action Controls
        if (isLiveOrPaused) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPauseResume,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.SurfaceHigh, contentColor = CalmTheme.InkPrimary),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (state.status == SessionLifecycleStatus.PAUSED) "Resume" else "Pause",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Button(
                    onClick = onStop,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.Crimson, contentColor = Color.White),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stop", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            TextButton(
                onClick = onDiscard,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("Cancel & Discard", color = CalmTheme.InkMuted, fontSize = 13.sp)
            }
        } else {
            Button(
                enabled = !isBusy,
                onClick = onStart,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.Crimson, contentColor = Color.White),
                contentPadding = PaddingValues(vertical = 17.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isBusy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Starting...", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text(
                        text = when {
                            recordToCloud && !isLinked -> "Sign in with Lapse"
                            recordToCloud -> "Start Recording"
                            else -> "Record Local MP4"
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsScreen(
    apps: List<InstalledAppEntry>,
    search: String,
    onSearchChange: (String) -> Unit,
    onRecordApp: (String) -> Unit
) {
    val filtered = remember(apps, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) apps else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            placeholder = { Text("Search apps...", color = CalmTheme.InkMuted, fontSize = 14.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = CalmTheme.Surface,
                unfocusedContainerColor = CalmTheme.Surface,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = CalmTheme.InkPrimary,
                unfocusedTextColor = CalmTheme.InkPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        )

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(filtered, key = { it.packageName }) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRecordApp(app.packageName) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (app.icon != null) {
                        Image(
                            bitmap = app.icon,
                            contentDescription = app.label,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(CalmTheme.SurfaceHigh)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.packageName, color = CalmTheme.InkMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Surface(shape = RoundedCornerShape(999.dp), color = CalmTheme.SurfaceHigh) {
                        Text(
                            text = "Record",
                            color = CalmTheme.InkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 74.dp))
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    sessions: List<SavedSession>,
    onWatch: (SavedSession) -> Unit,
    onPublish: (SavedSession) -> Unit,
    onCopy: (SavedSession) -> Unit,
    onDelete: (SavedSession) -> Unit
) {
    if (sessions.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No timelapses yet", color = CalmTheme.InkMuted, fontSize = 15.sp)
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(sessions, key = { it.token }) { s ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${s.programName} \u00B7 #${s.token.takeLast(6).uppercase()}",
                            color = CalmTheme.InkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${s.screenshotCount} frames \u00B7 ${SessionTimerRatchet.formatDuration(s.trackedSeconds)} \u00B7 ${s.status.raw}",
                            color = CalmTheme.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = { onDelete(s) }) {
                        Text("Delete", color = CalmTheme.InkMuted, fontSize = 12.sp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.videoUrl != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CalmTheme.SurfaceHigh,
                            modifier = Modifier.clickable { onWatch(s) }
                        ) {
                            Text("Watch", color = CalmTheme.InkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                    if (s.panelUrl != null || s.redirectUrl != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CalmTheme.SurfaceHigh,
                            modifier = Modifier.clickable { onPublish(s) }
                        ) {
                            Text("Publish", color = CalmTheme.InkPrimary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                    if (s.redirectUrl != null || s.videoUrl != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CalmTheme.Surface,
                            modifier = Modifier.clickable { onCopy(s) }
                        ) {
                            Text("Copy Link", color = CalmTheme.InkSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                }
            }
            HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)
        }
    }
}

@Composable
private fun SettingsScreen(
    topDotEnabled: Boolean,
    onToggleTopDot: (Boolean) -> Unit,
    isLinked: Boolean,
    onSignInLapse: () -> Unit,
    onUnlinkLapse: () -> Unit,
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
    onShowOnboarding: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Floating Top Dot Controller
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Floating Recording Bar", color = CalmTheme.InkPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Compact Samsung-style toolbar below the status bar. Tap to pause, stop, or collapse over any app.", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                }
                Switch(
                    checked = topDotEnabled,
                    onCheckedChange = onToggleTopDot,
                    colors = SwitchDefaults.colors(checkedTrackColor = CalmTheme.Mint, checkedThumbColor = Color.White)
                )
            }
        }

        // Lapse Account
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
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
                TextButton(onClick = if (isLinked) onUnlinkLapse else onSignInLapse) {
                    Text(
                        text = if (isLinked) "Disconnect" else "Sign in",
                        color = if (isLinked) CalmTheme.InkSecondary else CalmTheme.Crimson,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Capture preferences
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Single-App Capture Picker", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Let Android ask for one app instead of entire screen", color = CalmTheme.InkSecondary, fontSize = 12.sp)
                    }
                    Switch(checked = singleAppCapture, onCheckedChange = onToggleSingleApp)
                }

                HorizontalDivider(color = CalmTheme.Divider, thickness = 0.5.dp)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local MP4 Capture Interval", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(2, 5, 10, 30).forEach { sec ->
                            val active = localIntervalSec == sec
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) CalmTheme.SurfaceHigh else CalmTheme.Canvas)
                                    .clickable { onSelectInterval(sec) }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${sec}s", color = if (active) CalmTheme.InkPrimary else CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Manual Session / Pairing Link
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Manual Session or Pairing Link", color = CalmTheme.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = manualInput,
                    onValueChange = onManualInputChange,
                    placeholder = { Text("https://lookout.hackclub.com/session?token=...", color = CalmTheme.InkMuted, fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CalmTheme.Canvas,
                        unfocusedContainerColor = CalmTheme.Canvas,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = CalmTheme.InkPrimary,
                        unfocusedTextColor = CalmTheme.InkPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onLoadManual,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CalmTheme.SurfaceHigh, contentColor = CalmTheme.InkPrimary),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Load Link") }
            }
        }

        // Version & Updates
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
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
                    TextButton(enabled = !isUpdating, onClick = { onInstallUpdate(availableUpdate) }) {
                        Text(if (isUpdating) "Downloading..." else "Install ${availableUpdate.versionTag}", color = CalmTheme.Mint, fontWeight = FontWeight.Bold)
                    }
                } else {
                    TextButton(onClick = onCheckUpdates) {
                        Text("Check updates", color = CalmTheme.InkSecondary)
                    }
                }
            }
        }

        // Welcome Guide
        Surface(shape = RoundedCornerShape(18.dp), color = CalmTheme.Surface, modifier = Modifier.fillMaxWidth()) {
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
                Text("Open", color = CalmTheme.InkSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
