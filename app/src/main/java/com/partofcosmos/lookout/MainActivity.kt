package com.partofcosmos.lookout

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import com.partofcosmos.lookout.update.ReleaseUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val incomingTokenFlow = MutableStateFlow("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractFromIntent(intent)

        setContent {
            val lookoutColors = darkColorScheme(
                primary = Color(0xFFEC3750),
                secondary = Color(0xFFFF8C37),
                background = Color(0xFF121217),
                surface = Color(0xFF17171D),
                surfaceVariant = Color(0xFF21212A)
            )
            MaterialTheme(colorScheme = lookoutColors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LookoutScreen(incomingTokenFlow = incomingTokenFlow)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractFromIntent(intent)
    }

    private fun extractFromIntent(intent: Intent?) {
        val raw = intent?.data?.toString() ?: return
        val extracted = LookoutApiClient.extractToken(raw)
        if (!extracted.isNullOrBlank()) {
            incomingTokenFlow.value = extracted
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookoutScreen(incomingTokenFlow: MutableStateFlow<String>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { LookoutApiClient() }
    val updater = remember { GitHubAutoUpdater() }
    val state by LookoutCaptureService.state.collectAsState()
    val incomingToken by incomingTokenFlow.collectAsState()

    var tokenInput by remember { mutableStateOf("") }
    var useFrontCamera by remember { mutableStateOf(false) }
    var showShortStopDialog by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("Paste a Lookout session URL or open a lookout:// deep link.") }

    LaunchedEffect(Unit) {
        runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
            .onSuccess { update -> availableUpdate = update }
    }

    LaunchedEffect(incomingToken) {
        if (incomingToken.isNotBlank()) {
            tokenInput = incomingToken
            runCatching { api.getSession(incomingToken) }
                .onSuccess { info ->
                    LookoutCaptureService.updateFromExternalSession(incomingToken, info)
                    statusMessage = "Deep link loaded: ${info.status.raw} (${info.trackedSeconds}s)"
                }
                .onFailure { statusMessage = "Deep link token ready (lookup: ${it.message})" }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun startCameraService(token: String) {
        val svcIntent = Intent(context, LookoutCaptureService::class.java).apply {
            action = LookoutCaptureService.ACTION_START_CAMERA
            putExtra(LookoutCaptureService.EXTRA_TOKEN, token)
            putExtra(LookoutCaptureService.EXTRA_USE_FRONT_CAMERA, useFrontCamera)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svcIntent)
        } else {
            context.startService(svcIntent)
        }
        statusMessage = "Camera timelapse active (${if (useFrontCamera) "front" else "rear"} lens)."
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val token = LookoutApiClient.extractToken(tokenInput)
        if (granted && token != null) {
            startCameraService(token)
        } else {
            statusMessage = "Camera permission denied or invalid token."
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val token = LookoutApiClient.extractToken(tokenInput)
        if (result.resultCode == Activity.RESULT_OK && result.data != null && token != null) {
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
            statusMessage = "Screen timelapse active (credit mode)."
        } else {
            statusMessage = "Screen capture permission cancelled."
        }
    }

    val previewBitmap = remember(state.latestPreviewJpeg) {
        state.latestPreviewJpeg?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    if (showShortStopDialog) {
        AlertDialog(
            onDismissRequest = { showShortStopDialog = false },
            title = { Text("Stop under 1 minute?") },
            text = {
                Text("This session has under 60 credited seconds. Lookout requires at least 1 credited capture unit to compile a timelapse video.")
            },
            confirmButton = {
                Button(onClick = {
                    showShortStopDialog = false
                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                }) { Text("Stop anyway") }
            },
            dismissButton = {
                TextButton(onClick = { showShortStopDialog = false }) { Text("Keep recording") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Lookout Android", fontWeight = FontWeight.Bold)
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} • FOSS Hack Club Client",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                statusMessage = "Checking GitHub Releases..."
                                runCatching { updater.checkForUpdate(BuildConfig.VERSION_NAME) }
                                    .onSuccess { update ->
                                        availableUpdate = update
                                        statusMessage = if (update != null) {
                                            "Update available: ${update.versionTag}"
                                        } else {
                                            "You're on the latest version (v${BuildConfig.VERSION_NAME})."
                                        }
                                    }
                                    .onFailure { statusMessage = "Update check failed: ${it.message}" }
                            }
                        }
                    ) {
                        Text("Updates")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            availableUpdate?.let { update ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Update Available: ${update.releaseName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (update.notes.isNotBlank()) {
                            Text(text = update.notes, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            enabled = !isUpdating,
                            onClick = {
                                scope.launch {
                                    isUpdating = true
                                    statusMessage = "Downloading ${update.versionTag}..."
                                    runCatching { updater.downloadAndTriggerInstall(context, update) }
                                        .onSuccess { statusMessage = "Installer opened for ${update.versionTag}." }
                                        .onFailure { statusMessage = "Update install failed: ${it.message}" }
                                    isUpdating = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (isUpdating) "Downloading APK..." else "Download & Install ${update.versionTag}")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "${state.status.raw.uppercase()}  •  ${state.mode.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = SessionTimerRatchet.formatDuration(state.displaySeconds),
                        style = MaterialTheme.typography.displayMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Confirmed captures: ${state.screenshotCount}  |  Server tracked: ${state.trackedSeconds}s",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    state.compiledVideoUrl?.let { url ->
                        Spacer(modifier = Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Compiled Timelapse")
                        }
                    }
                    state.redirectUrl?.let { url ->
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Return to Program Submission")
                        }
                    }
                    state.lastError?.let { err ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Error: $err",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (previewBitmap != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = "Latest captured frame",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }

            OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = { Text("Lookout Session URL or Token") },
                placeholder = { Text("https://lookout.hackclub.com/session?token=...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clip.isNotBlank()) {
                            tokenInput = clip.trim()
                            statusMessage = "Pasted from clipboard."
                        } else {
                            statusMessage = "Clipboard is empty."
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Paste")
                }

                FilledTonalButton(
                    onClick = {
                        val token = LookoutApiClient.extractToken(tokenInput)
                        if (token == null) {
                            statusMessage = "Invalid Lookout session URL or token."
                        } else {
                            scope.launch {
                                runCatching { api.getSession(token) }
                                    .onSuccess { info ->
                                        LookoutCaptureService.updateFromExternalSession(token, info)
                                        statusMessage = "Session loaded: ${info.status.raw} (${info.trackedSeconds}s)"
                                    }
                                    .onFailure { statusMessage = "Lookup failed: ${it.message}" }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Check Session")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val token = LookoutApiClient.extractToken(tokenInput)
                        if (token == null) {
                            statusMessage = "Paste a valid session URL/token first."
                        } else {
                            val mpm = context.getSystemService(MediaProjectionManager::class.java)
                            projectionLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Start Screen")
                }

                Button(
                    onClick = {
                        val token = LookoutApiClient.extractToken(tokenInput)
                        if (token == null) {
                            statusMessage = "Paste a valid session URL/token first."
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                            == PackageManager.PERMISSION_GRANTED
                        ) {
                            startCameraService(token)
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Start Camera")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = !useFrontCamera,
                    onClick = { useFrontCamera = false },
                    label = { Text("Rear Camera") }
                )
                FilterChip(
                    selected = useFrontCamera,
                    onClick = { useFrontCamera = true },
                    label = { Text("Front Camera") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val action = if (state.status == SessionLifecycleStatus.PAUSED) {
                            LookoutCaptureService.ACTION_RESUME
                        } else {
                            LookoutCaptureService.ACTION_PAUSE
                        }
                        LookoutCaptureService.sendCommand(context, action)
                    },
                    modifier = Modifier.weight(1f),
                    enabled = state.status == SessionLifecycleStatus.ACTIVE ||
                        state.status == SessionLifecycleStatus.PAUSED
                ) {
                    Text(if (state.status == SessionLifecycleStatus.PAUSED) "Resume" else "Pause")
                }

                OutlinedButton(
                    onClick = {
                        if (state.trackedSeconds < 60 && state.screenshotCount < 1) {
                            showShortStopDialog = true
                        } else {
                            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = state.status == SessionLifecycleStatus.ACTIVE ||
                        state.status == SessionLifecycleStatus.PAUSED
                ) {
                    Text("Stop & Compile")
                }
            }

            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
