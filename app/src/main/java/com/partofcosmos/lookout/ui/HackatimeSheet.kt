package com.partofcosmos.lookout.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.partofcosmos.lookout.capture.HackatimeTracker
import com.partofcosmos.lookout.protocol.CodingAppRegistry
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.KnownCodingApp
import kotlinx.coroutines.launch

private val HtCanvas = Color(0xFF0B0B0D)
private val HtSurface = Color(0xFF131316)
private val HtElevated = Color(0xFF1B1B1F)
private val HtHairline = Color(0xFF2A2A32)
private val HtInkPrimary = Color(0xFFF4F4F6)
private val HtInkSecondary = Color(0xFF9A9AA3)
private val HtCrimson = Color(0xFFE5484D)
private val HtMint = Color(0xFF34D399)
private val HtMintTint = Color(0x2034D399)
private val HtCrimsonTint = Color(0x24E5484D)

private const val HACKATIME_SETUP_URL = "https://hackatime.hackclub.com/my/wakatime_setup"

@Composable
fun HackatimeSetupDialog(
    installedPackages: List<Pair<String, String>>, // (packageName, label)
    onCopyTermuxCmd: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val client = remember { HackatimeClient() }

    var apiKey by remember { mutableStateOf(HackatimeClient.getApiKey(context)) }
    var projectName by remember {
        mutableStateOf(HackatimeClient.getProject(context).ifBlank { "lookout-android" })
    }
    var showApiKey by remember { mutableStateOf(false) }

    var isEnabled by remember { mutableStateOf(HackatimeClient.isEnabled(context)) }
    var trackAllApps by remember { mutableStateOf(CodingAppRegistry.isTrackAllAppsEnabled(context)) }
    var trackedPackages by remember { mutableStateOf(CodingAppRegistry.getTrackedPackages(context)) }
    var hasUsageAccess by remember {
        mutableStateOf(HackatimeTracker.hasUsageStatsPermission(context))
    }

    var todayText by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var isTestingHeartbeat by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var appSearchQuery by remember { mutableStateOf("") }

    // Refresh Usage Access permission whenever user returns from system Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsageAccess = HackatimeTracker.hasUsageStatsPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Verify existing key on open to populate live today stats
    LaunchedEffect(Unit) {
        val savedKey = HackatimeClient.getApiKey(context)
        if (savedKey.isNotBlank()) {
            runCatching { client.fetchTodayStats(savedKey) }
                .onSuccess { stats -> todayText = stats.text }
        }
    }

    val installedPkgSet = remember(installedPackages) {
        installedPackages.mapTo(HashSet()) { it.first }
    }
    val knownPkgSet = remember {
        CodingAppRegistry.KNOWN_APPS.mapTo(HashSet()) { it.packageName }
    }
    val sortedKnownApps = remember(installedPkgSet) {
        CodingAppRegistry.KNOWN_APPS.sortedWith(
            compareByDescending<KnownCodingApp> { it.packageName in installedPkgSet }
                .thenByDescending { it.isOpenSource }
                .thenBy { it.displayName.lowercase() }
        )
    }
    val otherInstalledApps = remember(installedPackages, knownPkgSet) {
        installedPackages
            .filter { (pkg, _) -> pkg !in knownPkgSet }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
    val filteredOtherApps = remember(otherInstalledApps, appSearchQuery, trackedPackages) {
        val q = appSearchQuery.trim().lowercase()
        if (q.isEmpty()) {
            otherInstalledApps.filter { (pkg, _) -> pkg in trackedPackages }
        } else {
            otherInstalledApps.filter { (pkg, label) ->
                label.lowercase().contains(q) || pkg.lowercase().contains(q)
            }.take(24)
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = HtInkPrimary,
        unfocusedTextColor = HtInkPrimary,
        focusedContainerColor = HtElevated,
        unfocusedContainerColor = HtElevated,
        focusedBorderColor = HtInkSecondary,
        unfocusedBorderColor = HtHairline,
        cursorColor = HtCrimson,
        focusedPlaceholderColor = HtInkSecondary.copy(alpha = 0.65f),
        unfocusedPlaceholderColor = HtInkSecondary.copy(alpha = 0.65f)
    )

    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = HtInkPrimary,
        checkedTrackColor = HtMint,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = HtInkSecondary,
        uncheckedTrackColor = HtElevated,
        uncheckedBorderColor = HtHairline
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(HtCanvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 760.dp)
                    .fillMaxSize()
            ) {
                // 1. Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Hackatime",
                            color = HtInkPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.3).sp
                        )
                        StatusPill(todayText = todayText)
                    }

                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Close",
                            color = HtInkSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                HorizontalDivider(color = HtHairline, thickness = 1.dp)

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 2. Account & Project Card
                    SectionCard(title = "Account & Project") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "API Key",
                                color = HtInkSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onOpenUrl(HACKATIME_SETUP_URL) }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Get key",
                                    color = HtCrimson,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Icon(
                                    imageVector = LookoutIcons.ExternalLink,
                                    contentDescription = null,
                                    tint = HtCrimson,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Paste your Hackatime API key", fontSize = 14.sp) },
                            visualTransformation = if (showApiKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false
                            ),
                            trailingIcon = {
                                TextButton(
                                    onClick = { showApiKey = !showApiKey },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = if (showApiKey) "Hide" else "Show",
                                        color = HtInkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = "Project Name",
                            color = HtInkSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )

                        OutlinedTextField(
                            value = projectName,
                            onValueChange = { projectName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("lookout-android", fontSize = 14.sp) },
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    val trimmedKey = HackatimeClient.extractApiKeyFromPaste(apiKey)
                                    val trimmedProject = projectName.trim().ifBlank { "lookout-android" }
                                    apiKey = trimmedKey
                                    HackatimeClient.setApiKey(context, trimmedKey)
                                    HackatimeClient.setProject(context, trimmedProject)
                                    projectName = trimmedProject

                                    if (trimmedKey.isEmpty()) {
                                        todayText = null
                                        statusIsError = true
                                        statusMessage = "Enter a Hackatime API key to verify."
                                        onToast("API key is empty")
                                        return@Button
                                    }

                                    scope.launch {
                                        isVerifying = true
                                        statusMessage = null
                                        runCatching { client.fetchTodayStats(trimmedKey) }
                                            .onSuccess { stats ->
                                                if (!isEnabled) {
                                                    isEnabled = true
                                                    HackatimeClient.setEnabled(context, true)
                                                }
                                                HackatimeTracker.updateTodayStats(stats.text, stats.totalSeconds)
                                                todayText = stats.text
                                                statusIsError = false
                                                statusMessage = "Verified & Auto-Tracking Enabled \u00B7 Today: ${stats.text}"
                                                onToast("Hackatime connected (${stats.text})")
                                            }
                                            .onFailure { err ->
                                                todayText = null
                                                statusIsError = true
                                                val msg = err.message ?: "Verification failed"
                                                statusMessage = msg
                                                onToast(msg)
                                            }
                                        isVerifying = false
                                    }
                                },
                                enabled = !isVerifying && !isTestingHeartbeat,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HtCrimson,
                                    contentColor = HtInkPrimary,
                                    disabledContainerColor = HtCrimson.copy(alpha = 0.4f),
                                    disabledContentColor = HtInkPrimary.copy(alpha = 0.7f)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(
                                        color = HtInkPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Text(
                                        text = "Save & Verify",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val trimmedKey = apiKey.trim()
                                    val trimmedProject = projectName.trim().ifBlank { "lookout-android" }
                                    HackatimeClient.setApiKey(context, trimmedKey)
                                    HackatimeClient.setProject(context, trimmedProject)
                                    projectName = trimmedProject

                                    if (trimmedKey.isEmpty()) {
                                        statusIsError = true
                                        statusMessage = "Save an API key before sending a test heartbeat."
                                        onToast("API key required")
                                        return@OutlinedButton
                                    }

                                    if (!isEnabled) {
                                        isEnabled = true
                                        HackatimeClient.setEnabled(context, true)
                                    }

                                    scope.launch {
                                        isTestingHeartbeat = true
                                        statusMessage = null
                                        val prevSent = HackatimeTracker.liveState.value.heartbeatsSent
                                        runCatching {
                                            HackatimeTracker.tickHeartbeatIfDue(
                                                context = context,
                                                client = client,
                                                fallbackPackage = context.packageName,
                                                force = true
                                            )
                                        }.onSuccess {
                                            val live = HackatimeTracker.liveState.value
                                            when {
                                                !live.lastError.isNullOrBlank() -> {
                                                    statusIsError = true
                                                    val msg = "Heartbeat failed: ${live.lastError}"
                                                    statusMessage = msg
                                                    onToast(msg)
                                                }
                                                live.heartbeatsSent > prevSent -> {
                                                    statusIsError = false
                                                    val appLabel = live.lastApp ?: trimmedProject
                                                    val msg = "Test heartbeat accepted ($appLabel)"
                                                    statusMessage = msg
                                                    onToast(msg)
                                                    runCatching { client.fetchTodayStats(trimmedKey) }
                                                        .onSuccess { stats -> todayText = stats.text }
                                                }
                                                else -> {
                                                    statusIsError = true
                                                    val msg = "Heartbeat skipped — check API key or device state"
                                                    statusMessage = msg
                                                    onToast(msg)
                                                }
                                            }
                                        }.onFailure { err ->
                                            statusIsError = true
                                            val msg = err.message ?: "Test heartbeat failed"
                                            statusMessage = msg
                                            onToast(msg)
                                        }
                                        isTestingHeartbeat = false
                                    }
                                },
                                enabled = !isVerifying && !isTestingHeartbeat,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, HtHairline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = HtElevated,
                                    contentColor = HtInkPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                if (isTestingHeartbeat) {
                                    CircularProgressIndicator(
                                        color = HtInkPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Text(
                                        text = "Test Heartbeat",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (!statusMessage.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (statusIsError) HtCrimsonTint else HtMintTint,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = statusMessage.orEmpty(),
                                    color = if (statusIsError) HtCrimson else HtMint,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // 3. Auto-Tracking & Universal App Scope
                    SectionCard(title = "Auto-Tracking & Scope") {
                        SettingSwitchRow(
                            title = "Enable Hackatime Heartbeats",
                            subtitle = "Automatically send coding heartbeats while recording.",
                            checked = isEnabled,
                            switchColors = switchColors,
                            onCheckedChange = { checked ->
                                isEnabled = checked
                                HackatimeClient.setEnabled(context, checked)
                            }
                        )

                        HorizontalDivider(color = HtHairline, thickness = 1.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Usage Access",
                                    color = HtInkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Detects the active foreground coding app.",
                                    color = HtInkSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }

                            if (hasUsageAccess) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = HtMintTint
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(HtMint)
                                        )
                                        Text(
                                            text = "Active",
                                            color = HtMint,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else {
                                Button(
                                    onClick = {
                                        runCatching {
                                            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        }.onFailure {
                                            onToast("Unable to open Usage Access settings")
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = HtElevated,
                                        contentColor = HtInkPrimary
                                    ),
                                    border = BorderStroke(1.dp, HtHairline),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text(
                                        text = "Grant",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = HtHairline, thickness = 1.dp)

                        SettingSwitchRow(
                            title = "Track any app while recording",
                            subtitle = "Log heartbeats for every foreground app during a session, not just pre-listed IDEs.",
                            checked = trackAllApps,
                            switchColors = switchColors,
                            onCheckedChange = { checked ->
                                trackAllApps = checked
                                CodingAppRegistry.setTrackAllAppsEnabled(context, checked)
                            }
                        )
                    }

                    // 4. Open-Source Coding Apps & Custom Apps
                    SectionCard(title = "Coding & Custom Apps") {
                        Text(
                            text = if (trackAllApps) {
                                "All foreground apps are tracked while recording. You can still customize your curated list below."
                            } else {
                                "Select which coding apps trigger Hackatime heartbeats."
                            },
                            color = HtInkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            sortedKnownApps.forEachIndexed { index, app ->
                                val isInstalled = app.packageName in installedPkgSet
                                val isTracked = app.packageName in trackedPackages
                                KnownAppToggleRow(
                                    app = app,
                                    isInstalled = isInstalled,
                                    checked = isTracked,
                                    switchColors = switchColors,
                                    onCheckedChange = { checked ->
                                        CodingAppRegistry.setPackageTracked(context, app.packageName, checked)
                                        trackedPackages = CodingAppRegistry.getTrackedPackages(context)
                                    }
                                )
                                if (index < sortedKnownApps.lastIndex) {
                                    HorizontalDivider(
                                        color = HtHairline.copy(alpha = 0.6f),
                                        thickness = 1.dp
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = "Add Any Installed App",
                            color = HtInkSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )

                        OutlinedTextField(
                            value = appSearchQuery,
                            onValueChange = { appSearchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = {
                                Text("Search installed apps or package name", fontSize = 13.sp)
                            },
                            trailingIcon = if (appSearchQuery.isNotEmpty()) {
                                {
                                    TextButton(
                                        onClick = { appSearchQuery = "" },
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        Text(
                                            text = "Clear",
                                            color = HtInkSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            } else null,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )

                        if (filteredOtherApps.isEmpty()) {
                            Text(
                                text = if (appSearchQuery.isBlank()) {
                                    "Type an app name above to include any other installed app."
                                } else {
                                    "No matching installed apps found."
                                },
                                color = HtInkSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                filteredOtherApps.forEachIndexed { index, (pkg, label) ->
                                    val isTracked = pkg in trackedPackages
                                    CustomAppToggleRow(
                                        label = label,
                                        packageName = pkg,
                                        checked = isTracked,
                                        switchColors = switchColors,
                                        onCheckedChange = { checked ->
                                            CodingAppRegistry.setPackageTracked(context, pkg, checked)
                                            trackedPackages = CodingAppRegistry.getTrackedPackages(context)
                                        }
                                    )
                                    if (index < filteredOtherApps.lastIndex) {
                                        HorizontalDivider(
                                            color = HtHairline.copy(alpha = 0.6f),
                                            thickness = 1.dp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 5. Termux Direct Integration Card
                    SectionCard(title = "Termux Direct Integration") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(HtElevated)
                                    .border(1.dp, HtHairline, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = LookoutIcons.CodeTerminal,
                                    contentDescription = null,
                                    tint = HtInkPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = "Write ~/.wakatime.cfg inside Termux so Neovim, Vim, Micro, and Zsh also log file-level heartbeats.",
                                color = HtInkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val trimmedKey = apiKey.trim()
                                if (trimmedKey.isEmpty()) {
                                    onToast("Enter your Hackatime API key first")
                                } else {
                                    val cmd = HackatimeClient.buildTermuxSetupCommand(trimmedKey)
                                    onCopyTermuxCmd(cmd)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, HtHairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = HtElevated,
                                contentColor = HtInkPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = LookoutIcons.Copy,
                                contentDescription = null,
                                tint = HtInkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Copy Termux ~/.wakatime.cfg Setup",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun StatusPill(todayText: String?) {
    val connected = !todayText.isNullOrBlank()
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (connected) HtMintTint else HtElevated,
        border = if (connected) null else BorderStroke(1.dp, HtHairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (connected) HtMint else HtInkSecondary)
            )
            Text(
                text = if (connected) "Connected · $todayText" else "Not connected",
                color = if (connected) HtMint else HtInkSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HtSurface,
        border = BorderStroke(1.dp, HtHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = HtInkPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchColors: SwitchColors,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = HtInkPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = HtInkSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = switchColors
        )
    }
}

@Composable
private fun KnownAppToggleRow(
    app: KnownCodingApp,
    isInstalled: Boolean,
    checked: Boolean,
    switchColors: SwitchColors,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = app.displayName,
                    color = if (isInstalled) HtInkPrimary else HtInkPrimary.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    fontWeight = if (isInstalled) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (app.isOpenSource) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = HtElevated,
                        border = BorderStroke(1.dp, HtHairline)
                    ) {
                        Text(
                            text = "FOSS",
                            color = HtInkSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (isInstalled) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = HtMintTint
                    ) {
                        Text(
                            text = "Installed",
                            color = HtMint,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Text(
                text = "${app.tagline} · ${app.defaultLanguage}",
                color = HtInkSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = switchColors
        )
    }
}

@Composable
private fun CustomAppToggleRow(
    label: String,
    packageName: String,
    checked: Boolean,
    switchColors: SwitchColors,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = HtInkPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = packageName,
                color = HtInkSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = switchColors
        )
    }
}
