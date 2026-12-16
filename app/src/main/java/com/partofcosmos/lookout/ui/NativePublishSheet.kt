package com.partofcosmos.lookout.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.partofcosmos.lookout.protocol.HttpStatusException
import com.partofcosmos.lookout.protocol.LapsePanelClient
import com.partofcosmos.lookout.protocol.LapsePublishResult
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val GraphiteCanvas = Color(0xFF0B0B0D)
private val GraphiteSurface = Color(0xFF121215)
private val GraphiteElevated = Color(0xFF1C1C21)
private val GraphiteHairline = Color(0x14FFFFFF)
private val GraphiteInkPrimary = Color(0xFFF4F4F5)
private val GraphiteInkSecondary = Color(0xFF9A9AA3)
private val GraphiteInkMuted = Color(0xFF63636D)

private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

/**
 * 100% Native Publish-to-Lapse Dialog with:
 * - Self-healing 404 "no draft for that panel" recovery: stops ACTIVE/PAUSED sessions before
 *   triggering Lookout /compile, re-polls Lookout session metadata for newly resolved panel tokens,
 *   skips polling for local or already-COMPLETED dead drafts, and waits until Lapse creates the draft.
 * - Parallel panelInfo + Hackatime projects fetch with explicit loaded/failure tracking.
 * - Accurate existing-vs-new Hackatime project indicator with Neutral Graphite visual polish.
 * - Dismiss lock during submission so in-flight publishes are never aborted mid-request.
 */
@Composable
fun NativePublishDialog(
    panelToken: String,
    fallbackWebUrl: String?,
    configuredProject: String = "",
    sessionToken: String? = null,
    lookoutApi: LookoutApiClient? = null,
    onPublished: (LapsePublishResult) -> Unit,
    onOpenWebFallback: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val client = remember { LapsePanelClient() }

    var activePanelToken by remember(panelToken) { mutableStateOf(panelToken.trim()) }
    var isLoading by remember(panelToken) { mutableStateOf(true) }
    var panelLoaded by remember(panelToken) { mutableStateOf(false) }
    var loadingMessage by remember(panelToken) { mutableStateOf("Loading Hackatime projects...") }
    var isSubmitting by remember(panelToken) { mutableStateOf(false) }
    var loadError by remember(panelToken) { mutableStateOf<String?>(null) }
    var submitError by remember(panelToken) { mutableStateOf<String?>(null) }
    var submitErrorCode by remember(panelToken) { mutableStateOf<Int?>(null) }
    var draftMissingPermanently by remember(panelToken) { mutableStateOf(false) }
    var reloadNonce by remember(panelToken) { mutableIntStateOf(0) }

    var title by remember(panelToken) { mutableStateOf("") }
    var description by remember(panelToken) { mutableStateOf("") }
    var visibility by remember(panelToken) { mutableStateOf("UNLISTED") }
    var projects by remember(panelToken) { mutableStateOf<List<String>>(emptyList()) }
    var projectsLoadFailed by remember(panelToken) { mutableStateOf(false) }
    var isRetryingProjects by remember(panelToken) { mutableStateOf(false) }
    var selectedProject by remember(panelToken) { mutableStateOf("") }
    var handle by remember(panelToken) { mutableStateOf("") }
    var hackatimeLinked by remember(panelToken) { mutableStateOf(false) }
    var alreadySubmitted by remember(panelToken) { mutableStateOf(false) }
    var publishResult by remember(panelToken) { mutableStateOf<LapsePublishResult?>(null) }

    fun isMissingDraftError(err: Throwable?): Boolean {
        if (err == null) return false
        if ((err as? HttpStatusException)?.code == 404) return true
        val msg = err.message.orEmpty()
        return msg.contains("404") || msg.contains("no draft", ignoreCase = true)
    }

    LaunchedEffect(panelToken, reloadNonce) {
        isLoading = true
        panelLoaded = false
        loadingMessage = "Loading Hackatime projects..."
        loadError = null
        submitError = null
        submitErrorCode = null
        draftMissingPermanently = false
        var currentToken = activePanelToken.trim()

        if (currentToken.isBlank()) {
            draftMissingPermanently = true
            loadError = "Missing Lapse publish token for this recording."
            isLoading = false
            return@LaunchedEffect
        }

        suspend fun loadPanel(tok: String) = coroutineScope {
            val infoDeferred = async { client.fetchPanelInfo(tok) }
            val projsDeferred = async { client.fetchHackatimeProjectsResult(tok) }
            infoDeferred.await() to projsDeferred.await()
        }

        var loaded = runCatchingCancellable { loadPanel(currentToken) }

        // Auto-recover when Lapse returns 404 "no draft for that panel" (e.g. session stuck in Lookout edit-hold)
        if (loaded.isFailure &&
            isMissingDraftError(loaded.exceptionOrNull()) &&
            !sessionToken.isNullOrBlank() &&
            !LookoutApiClient.isLocalToken(sessionToken) &&
            lookoutApi != null
        ) {
            loadingMessage = "Finalizing Lookout session for Lapse..."
            val sessionInfo = runCatchingCancellable { lookoutApi.getSession(sessionToken) }.getOrNull()
            if (sessionInfo != null) {
                val initialTokenBeforeRefresh = currentToken
                val refreshedTok = LapsePanelClient.extractPanelToken(sessionInfo.panelUrl)
                    ?: LapsePanelClient.extractPanelToken(sessionInfo.redirectUrl)
                if (!refreshedTok.isNullOrBlank()) {
                    currentToken = refreshedTok
                    activePanelToken = refreshedTok
                }

                if (sessionInfo.status == SessionLifecycleStatus.COMPLETE) {
                    // Already completed: only retry once if Lookout returned a newer panel token;
                    // never sleep 20s polling a dead 404 panel.
                    if (currentToken != initialTokenBeforeRefresh) {
                        loaded = runCatchingCancellable { loadPanel(currentToken) }
                    }
                } else {
                    if (sessionInfo.status == SessionLifecycleStatus.ACTIVE ||
                        sessionInfo.status == SessionLifecycleStatus.PAUSED
                    ) {
                        val stopped = runCatchingCancellable { lookoutApi.stopSession(sessionToken, edit = false) }.getOrNull()
                        val stopTok = LapsePanelClient.extractPanelToken(stopped?.panelUrl)
                            ?: LapsePanelClient.extractPanelToken(stopped?.redirectUrl)
                        if (!stopTok.isNullOrBlank()) {
                            currentToken = stopTok
                            activePanelToken = stopTok
                        }
                        val comp = runCatchingCancellable { lookoutApi.compileSession(sessionToken) }.getOrNull()
                        val compTok = LapsePanelClient.extractPanelToken(comp?.panelUrl)
                            ?: LapsePanelClient.extractPanelToken(comp?.redirectUrl)
                        if (!compTok.isNullOrBlank()) {
                            currentToken = compTok
                            activePanelToken = compTok
                        }
                    } else if (sessionInfo.status == SessionLifecycleStatus.STOPPED) {
                        val comp = runCatchingCancellable { lookoutApi.compileSession(sessionToken) }.getOrNull()
                        val compTok = LapsePanelClient.extractPanelToken(comp?.panelUrl)
                            ?: LapsePanelClient.extractPanelToken(comp?.redirectUrl)
                        if (!compTok.isNullOrBlank()) {
                            currentToken = compTok
                            activePanelToken = compTok
                        }
                    }
                    // Poll Lookout session metadata + Lapse panel up to 10 times (20s) while draft is created
                    for (attempt in 1..10) {
                        delay(2_000L)
                        loadingMessage = "Waiting for Lapse draft ($attempt/10)..."
                        var polledCompleted = false
                        var tokenChanged = false
                        if (attempt % 2 == 1) {
                            val polled = runCatchingCancellable { lookoutApi.getSession(sessionToken) }.getOrNull()
                            polledCompleted = polled?.status == SessionLifecycleStatus.COMPLETE
                            val polledTok = LapsePanelClient.extractPanelToken(polled?.panelUrl)
                                ?: LapsePanelClient.extractPanelToken(polled?.redirectUrl)
                            if (!polledTok.isNullOrBlank() && polledTok != currentToken) {
                                currentToken = polledTok
                                activePanelToken = polledTok
                                tokenChanged = true
                            }
                        }
                        val retryRes = runCatchingCancellable { loadPanel(currentToken) }
                        loaded = retryRes
                        if (retryRes.isSuccess) break
                        if (polledCompleted && !tokenChanged && isMissingDraftError(retryRes.exceptionOrNull())) {
                            break
                        }
                    }
                }
            }
        }

        loaded.onSuccess { (info, projsRes) ->
            panelLoaded = true
            handle = info.handle
            hackatimeLinked = info.hackatimeLinked
            alreadySubmitted = info.alreadySubmitted
            if (title.isBlank() && !info.suggestedName.isNullOrBlank()) {
                title = info.suggestedName
                    .replace(Regex("[\\p{Cntrl}]+"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(60)
            }
            val projs = projsRes.getOrElse { emptyList() }
            projects = projs
            projectsLoadFailed = projsRes.isFailure
            if (selectedProject.isBlank() && info.hackatimeLinked) {
                val configured = configuredProject.trim()
                val matched = projs.firstOrNull { it.equals(configured, ignoreCase = true) }
                selectedProject = matched ?: configured.ifBlank { projs.firstOrNull().orEmpty() }
            }
        }.onFailure { err ->
            panelLoaded = false
            val msg = err.message ?: "Failed to load Lapse publish panel"
            if (isMissingDraftError(err)) {
                draftMissingPermanently = true
                loadError = "Lapse has no active draft for this session (it may already be published, expired, or still compiling on Lookout)."
            } else {
                loadError = msg
            }
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isSubmitting,
            dismissOnClickOutside = !isSubmitting,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = GraphiteSurface,
            border = BorderStroke(1.dp, GraphiteHairline),
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Publish to Lapse", color = GraphiteInkPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        if (handle.isNotBlank()) {
                            Text("@$handle", color = GraphiteInkSecondary, fontSize = 12.sp)
                        }
                    }
                    TextButton(enabled = !isSubmitting, onClick = onDismiss) {
                        Text("Close", color = GraphiteInkSecondary)
                    }
                }

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = GraphiteInkPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                            Text(loadingMessage, color = GraphiteInkSecondary, fontSize = 13.sp)
                        }
                    }
                } else if (publishResult != null) {
                    val res = publishResult!!
                    Text(
                        text = if (res.published) "Published to Lapse!" else "Queued for publishing once compilation finishes.",
                        color = Color(0xFF22C55E),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Your finished frames have been archived to Library so the Record screen stays clean.",
                        color = GraphiteInkSecondary,
                        fontSize = 12.sp
                    )
                    res.url?.let { liveUrl ->
                        Button(
                            onClick = { onCopyUrl(liveUrl) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GraphiteInkPrimary, contentColor = GraphiteCanvas),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Copy Published Lapse Link", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GraphiteElevated, contentColor = GraphiteInkPrimary),
                        border = BorderStroke(1.dp, GraphiteHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Done") }
                } else if (alreadySubmitted) {
                    Text(
                        text = "Already published to Lapse",
                        color = Color(0xFF22C55E),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "This timelapse has already been submitted to Lapse.",
                        color = GraphiteInkSecondary,
                        fontSize = 13.sp
                    )
                    if (!fallbackWebUrl.isNullOrBlank()) {
                        Button(
                            onClick = { onOpenWebFallback(fallbackWebUrl) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GraphiteElevated, contentColor = GraphiteInkPrimary),
                            border = BorderStroke(1.dp, GraphiteHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Open in Browser") }
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GraphiteInkPrimary, contentColor = GraphiteCanvas),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Done", fontWeight = FontWeight.Bold) }
                } else {
                    loadError?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x24E53935),
                            border = BorderStroke(1.dp, Color(0x4DE53935)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(err, color = Color(0xFFFF8A98), fontSize = 12.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = { reloadNonce++ }) {
                                    Text("Retry", color = GraphiteInkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    val cleanTitle = remember(title) {
                        title
                            .replace(Regex("[\\p{Cntrl}]+"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                    }
                    val titleTooShort = title.isNotEmpty() && cleanTitle.length < 2

                    OutlinedTextField(
                        value = title,
                        onValueChange = { raw ->
                            val sanitized = raw.replace("\r", "").replace("\n", " ")
                            if (sanitized.length <= 60) {
                                title = sanitized
                                submitError = null
                                submitErrorCode = null
                            }
                        },
                        label = { Text("Timelapse Title (${title.length}/60)", color = GraphiteInkSecondary, fontSize = 12.sp) },
                        placeholder = { Text("Building Lookout Android", color = GraphiteInkMuted) },
                        supportingText = if (titleTooShort) {
                            { Text("Enter at least 2 characters", color = Color(0xFFFBBF24), fontSize = 11.sp) }
                        } else null,
                        isError = titleTooShort,
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = GraphiteCanvas,
                            unfocusedContainerColor = GraphiteCanvas,
                            focusedBorderColor = GraphiteInkPrimary,
                            unfocusedBorderColor = GraphiteHairline,
                            focusedTextColor = GraphiteInkPrimary,
                            unfocusedTextColor = GraphiteInkPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = description,
                        onValueChange = {
                            if (it.length <= 280) {
                                description = it
                                submitError = null
                                submitErrorCode = null
                            }
                        },
                        label = { Text("Description (optional \u00B7 ${description.length}/280)", color = GraphiteInkSecondary, fontSize = 12.sp) },
                        maxLines = 3,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = GraphiteCanvas,
                            unfocusedContainerColor = GraphiteCanvas,
                            focusedBorderColor = GraphiteInkPrimary,
                            unfocusedBorderColor = GraphiteHairline,
                            focusedTextColor = GraphiteInkPrimary,
                            unfocusedTextColor = GraphiteInkPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    val normalizedProject = remember(selectedProject) {
                        selectedProject
                            .replace(Regex("[\\p{Cntrl}]+"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                    }
                    val matchedExisting = remember(projects, normalizedProject) {
                        if (normalizedProject.isBlank()) null
                        else projects.firstOrNull { it.equals(normalizedProject, ignoreCase = true) }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hackatime Project", color = GraphiteInkPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (panelLoaded && hackatimeLinked && projects.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(projects) { proj ->
                                    val selected = matchedExisting.equals(proj, ignoreCase = true)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selected) GraphiteInkPrimary else GraphiteElevated)
                                            .border(
                                                width = 1.dp,
                                                color = if (selected) GraphiteInkPrimary else GraphiteHairline,
                                                shape = RoundedCornerShape(999.dp)
                                            )
                                            .clickable {
                                                selectedProject = proj
                                                submitError = null
                                                submitErrorCode = null
                                            }
                                            .padding(horizontal = 13.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = proj,
                                            color = if (selected) GraphiteCanvas else GraphiteInkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                        if (panelLoaded && hackatimeLinked) {
                            OutlinedTextField(
                                value = selectedProject,
                                onValueChange = { raw ->
                                    val sanitized = raw.replace("\r", "").replace("\n", " ")
                                    if (sanitized.length <= 128) {
                                        selectedProject = sanitized
                                        submitError = null
                                        submitErrorCode = null
                                    }
                                },
                                placeholder = { Text("Tap existing project above or type a new name", color = GraphiteInkMuted, fontSize = 12.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = GraphiteCanvas,
                                    unfocusedContainerColor = GraphiteCanvas,
                                    focusedBorderColor = GraphiteInkPrimary,
                                    unfocusedBorderColor = GraphiteHairline,
                                    focusedTextColor = GraphiteInkPrimary,
                                    unfocusedTextColor = GraphiteInkPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Explicit existing vs. new project indicator (never mislabels failed panel loads as unlinked)
                        val (badgeBg, badgeBorder, badgeTextColor, badgeCopy) = when {
                            !panelLoaded -> Quad(
                                Color(0x14FFFFFF),
                                GraphiteHairline,
                                GraphiteInkSecondary,
                                "Panel details unavailable \u00B7 tap Retry above"
                            )
                            !hackatimeLinked -> Quad(
                                Color(0x14FFFFFF),
                                GraphiteHairline,
                                GraphiteInkSecondary,
                                "Link Hackatime on lapse.hackclub.com to track time"
                            )
                            projectsLoadFailed -> Quad(
                                Color(0x14FFFFFF),
                                GraphiteHairline,
                                GraphiteInkSecondary,
                                "Couldn't load existing Hackatime projects"
                            )
                            matchedExisting != null -> Quad(
                                Color(0x1F22C55E),
                                Color(0x4D22C55E),
                                Color(0xFF4ADE80),
                                "Adding time to existing Hackatime project \u00B7 $matchedExisting"
                            )
                            normalizedProject.isNotEmpty() -> Quad(
                                Color(0x1FF59E0B),
                                Color(0x4DF59E0B),
                                Color(0xFFFBBF24),
                                "Will create a NEW Hackatime project \u00B7 $normalizedProject"
                            )
                            else -> Quad(
                                Color(0x14FFFFFF),
                                GraphiteHairline,
                                GraphiteInkSecondary,
                                "No Hackatime project selected (optional)"
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = badgeBg,
                            border = BorderStroke(1.dp, badgeBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = badgeCopy,
                                    color = badgeTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (panelLoaded && hackatimeLinked && projectsLoadFailed) {
                                    TextButton(
                                        enabled = !isRetryingProjects && !isSubmitting,
                                        onClick = {
                                            scope.launch {
                                                isRetryingProjects = true
                                                val res = client.fetchHackatimeProjectsResult(activePanelToken)
                                                res.onSuccess { list ->
                                                    projects = list
                                                    projectsLoadFailed = false
                                                }.onFailure {
                                                    projectsLoadFailed = true
                                                }
                                                isRetryingProjects = false
                                            }
                                        }
                                    ) {
                                        Text(
                                            text = if (isRetryingProjects) "..." else "Retry",
                                            color = GraphiteInkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("UNLISTED" to "Unlisted", "PUBLIC" to "Public").forEach { (key, label) ->
                            val active = visibility == key
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) GraphiteElevated else GraphiteCanvas,
                                border = BorderStroke(1.dp, if (active) GraphiteInkPrimary else GraphiteHairline),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { visibility = key }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 11.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) GraphiteInkPrimary else GraphiteInkSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    val finalProject = if (panelLoaded && hackatimeLinked) {
                        (matchedExisting ?: normalizedProject).takeIf { it.isNotBlank() }
                    } else null
                    val canSubmit = !isSubmitting &&
                        !draftMissingPermanently &&
                        panelLoaded &&
                        activePanelToken.isNotBlank() &&
                        loadError == null &&
                        cleanTitle.length >= 2

                    submitError?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x2AE53935),
                            border = BorderStroke(1.dp, Color(0x4DE53935)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(err, color = Color(0xFFFF8A80), fontSize = 12.sp)
                                val isProjectValidationErr = submitErrorCode == 400 || submitErrorCode == 422
                                if (isProjectValidationErr && finalProject != null && matchedExisting == null) {
                                    TextButton(
                                        enabled = canSubmit,
                                        onClick = {
                                            scope.launch {
                                                isSubmitting = true
                                                submitError = null
                                                submitErrorCode = null
                                                runCatchingCancellable {
                                                    client.publishTimelapse(
                                                        panelToken = activePanelToken,
                                                        name = cleanTitle,
                                                        description = description.trim(),
                                                        visibility = visibility,
                                                        hackatimeProject = null
                                                    )
                                                }.onSuccess { res ->
                                                    publishResult = res
                                                    onPublished(res)
                                                }.onFailure { e2 ->
                                                    submitErrorCode = (e2 as? HttpStatusException)?.code
                                                    submitError = e2.message ?: "Publish failed"
                                                }
                                                isSubmitting = false
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Publish Now Without New Project", color = GraphiteInkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        enabled = canSubmit,
                        onClick = {
                            scope.launch {
                                isSubmitting = true
                                submitError = null
                                submitErrorCode = null
                                runCatchingCancellable {
                                    client.publishTimelapse(
                                        panelToken = activePanelToken,
                                        name = cleanTitle,
                                        description = description.trim(),
                                        visibility = visibility,
                                        hackatimeProject = finalProject
                                    )
                                }.onSuccess { res ->
                                    publishResult = res
                                    onPublished(res)
                                }.onFailure { err ->
                                    submitErrorCode = (err as? HttpStatusException)?.code
                                    submitError = err.message ?: "Publish failed"
                                }
                                isSubmitting = false
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GraphiteInkPrimary,
                            contentColor = GraphiteCanvas,
                            disabledContainerColor = GraphiteElevated,
                            disabledContentColor = GraphiteInkMuted
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(color = GraphiteCanvas, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Text("Publish Timelapse", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (!fallbackWebUrl.isNullOrBlank()) {
                        TextButton(
                            enabled = !isSubmitting,
                            onClick = { onOpenWebFallback(fallbackWebUrl) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Web Publish Page Instead", color = GraphiteInkSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
