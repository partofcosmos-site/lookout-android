package com.partofcosmos.lookout.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import com.partofcosmos.lookout.protocol.LapsePanelClient
import com.partofcosmos.lookout.protocol.LapsePublishResult
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 100% Native Publish-to-Lapse Dialog with:
 * - Self-healing 404 "no draft for that panel" recovery: if the Lookout session is still in
 *   edit-hold or hasn't finished compiling into a Lapse draft yet, automatically triggers
 *   Lookout /compile and polls until Lapse creates the draft.
 * - Parallel panelInfo + Hackatime projects fetch with retry.
 * - Unmistakable visual badge showing whether time will be added to an EXISTING Hackatime project
 *   or will CREATE A BRAND-NEW Hackatime project.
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

    var activePanelToken by remember(panelToken) { mutableStateOf(panelToken) }
    var isLoading by remember { mutableStateOf(true) }
    var loadingMessage by remember { mutableStateOf("Loading Hackatime projects...") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var draftMissingPermanently by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("UNLISTED") }
    var projects by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedProject by remember { mutableStateOf("") }
    var handle by remember { mutableStateOf("") }
    var hackatimeLinked by remember { mutableStateOf(true) }
    var alreadySubmitted by remember { mutableStateOf(false) }
    var publishResult by remember { mutableStateOf<LapsePublishResult?>(null) }

    LaunchedEffect(panelToken, reloadNonce) {
        isLoading = true
        loadingMessage = "Loading Hackatime projects..."
        errorMsg = null
        draftMissingPermanently = false
        var currentToken = activePanelToken

        suspend fun loadPanel(tok: String) = coroutineScope {
            val infoDeferred = async { client.fetchPanelInfo(tok) }
            val projsDeferred = async {
                runCatching { client.fetchHackatimeProjects(tok) }.getOrDefault(emptyList())
            }
            infoDeferred.await() to projsDeferred.await()
        }

        var loaded = runCatching { loadPanel(currentToken) }

        // Auto-recover when Lapse returns 404 "no draft for that panel" (e.g. session stuck in Lookout edit-hold)
        val initialErr = loaded.exceptionOrNull()?.message.orEmpty()
        if (loaded.isFailure &&
            (initialErr.contains("404") || initialErr.contains("no draft", ignoreCase = true)) &&
            !sessionToken.isNullOrBlank() &&
            lookoutApi != null
        ) {
            loadingMessage = "Finalizing Lookout session for Lapse..."
            val sessionInfo = runCatching { lookoutApi.getSession(sessionToken) }.getOrNull()
            if (sessionInfo != null) {
                val refreshedTok = LapsePanelClient.extractPanelToken(sessionInfo.panelUrl)
                    ?: LapsePanelClient.extractPanelToken(sessionInfo.redirectUrl)
                if (!refreshedTok.isNullOrBlank()) {
                    currentToken = refreshedTok
                    activePanelToken = refreshedTok
                }
                if (sessionInfo.status == SessionLifecycleStatus.STOPPED ||
                    sessionInfo.status == SessionLifecycleStatus.ACTIVE ||
                    sessionInfo.status == SessionLifecycleStatus.PAUSED
                ) {
                    val comp = runCatching { lookoutApi.compileSession(sessionToken) }.getOrNull()
                    val compTok = LapsePanelClient.extractPanelToken(comp?.panelUrl)
                        ?: LapsePanelClient.extractPanelToken(comp?.redirectUrl)
                    if (!compTok.isNullOrBlank()) {
                        currentToken = compTok
                        activePanelToken = compTok
                    }
                }
                // Poll Lapse panel up to 8 times (16s) while Lookout finishes pushing the draft
                for (attempt in 1..8) {
                    delay(2_000L)
                    loadingMessage = "Waiting for Lapse draft ($attempt/8)..."
                    val retryRes = runCatching { loadPanel(currentToken) }
                    if (retryRes.isSuccess) {
                        loaded = retryRes
                        break
                    }
                }
            }
        }

        loaded.onSuccess { (info, projs) ->
            handle = info.handle
            hackatimeLinked = info.hackatimeLinked
            alreadySubmitted = info.alreadySubmitted
            if (title.isBlank() && !info.suggestedName.isNullOrBlank()) {
                title = info.suggestedName
            }
            projects = projs
            if (selectedProject.isBlank()) {
                val configured = configuredProject.trim()
                val matched = projs.firstOrNull { it.equals(configured, ignoreCase = true) }
                selectedProject = matched ?: configured.ifBlank { projs.firstOrNull().orEmpty() }
            }
        }.onFailure { err ->
            val msg = err.message ?: "Failed to load Lapse publish panel"
            if (msg.contains("404") || msg.contains("no draft", ignoreCase = true)) {
                draftMissingPermanently = true
                errorMsg = "Lapse has no active draft for this session (it may already be published, expired, or still compiling on Lookout)."
            } else {
                errorMsg = msg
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
            color = Color(0xFF161820),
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
                        Text("Publish to Lapse", color = Color(0xFFF3F4F6), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        if (handle.isNotBlank()) {
                            Text("@$handle", color = Color(0xFF9398AA), fontSize = 12.sp)
                        }
                    }
                    TextButton(enabled = !isSubmitting, onClick = onDismiss) {
                        Text("Close", color = Color(0xFF9398AA))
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
                            CircularProgressIndicator(color = Color(0xFFEC3750), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                            Text(loadingMessage, color = Color(0xFF9398AA), fontSize = 13.sp)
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
                        color = Color(0xFF9398AA),
                        fontSize = 12.sp
                    )
                    res.url?.let { liveUrl ->
                        Button(
                            onClick = { onCopyUrl(liveUrl) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color.Black),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Copy Published Lapse Link", fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222530), contentColor = Color(0xFFF3F4F6)),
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
                        color = Color(0xFF9398AA),
                        fontSize = 13.sp
                    )
                    if (!fallbackWebUrl.isNullOrBlank()) {
                        Button(
                            onClick = { onOpenWebFallback(fallbackWebUrl) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222530), contentColor = Color(0xFFF3F4F6)),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Open in Browser") }
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEC3750), contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Done", fontWeight = FontWeight.Bold) }
                } else {
                    errorMsg?.let { err ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(err, color = Color(0xFFFF8A98), fontSize = 12.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { reloadNonce++ }) {
                                Text("Retry", color = Color(0xFFEC3750), fontSize = 12.sp)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 60) title = it },
                        label = { Text("Timelapse Title (${title.length}/60)", color = Color(0xFF9398AA), fontSize = 12.sp) },
                        placeholder = { Text("Building Lookout Android", color = Color(0xFF5F6476)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF101116),
                            unfocusedContainerColor = Color(0xFF101116),
                            focusedBorderColor = Color(0xFFEC3750),
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = Color(0xFFF3F4F6),
                            unfocusedTextColor = Color(0xFFF3F4F6)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = description,
                        onValueChange = { if (it.length <= 280) description = it },
                        label = { Text("Description (optional · ${description.length}/280)", color = Color(0xFF9398AA), fontSize = 12.sp) },
                        maxLines = 3,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF101116),
                            unfocusedContainerColor = Color(0xFF101116),
                            focusedBorderColor = Color(0xFFEC3750),
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = Color(0xFFF3F4F6),
                            unfocusedTextColor = Color(0xFFF3F4F6)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    val trimmedProject = selectedProject.trim()
                    val matchedExisting = remember(projects, trimmedProject) {
                        projects.firstOrNull { it.equals(trimmedProject, ignoreCase = true) }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hackatime Project", color = Color(0xFFF3F4F6), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (projects.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(projects) { proj ->
                                    val selected = matchedExisting.equals(proj, ignoreCase = true)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selected) Color(0xFFEC3750) else Color(0xFF222530))
                                            .clickable { selectedProject = proj }
                                            .padding(horizontal = 13.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = proj,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = selectedProject,
                            onValueChange = { if (it.length <= 128) selectedProject = it },
                            placeholder = { Text("Tap existing project above or type a new name", color = Color(0xFF5F6476), fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color(0xFF101116),
                                unfocusedContainerColor = Color(0xFF101116),
                                focusedBorderColor = Color(0xFFEC3750),
                                unfocusedBorderColor = Color.Transparent,
                                focusedTextColor = Color(0xFFF3F4F6),
                                unfocusedTextColor = Color(0xFFF3F4F6)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Explicit existing vs. new project indicator
                        val (badgeBg, badgeBorder, badgeTextColor, badgeCopy) = when {
                            matchedExisting != null -> Quad(
                                Color(0x1F22C55E),
                                Color(0x4D22C55E),
                                Color(0xFF4ADE80),
                                "Adding time to existing Hackatime project \u00B7 $matchedExisting"
                            )
                            trimmedProject.isNotEmpty() -> Quad(
                                Color(0x1FF59E0B),
                                Color(0x4DF59E0B),
                                Color(0xFFFBBF24),
                                "Will create a NEW Hackatime project \u00B7 $trimmedProject"
                            )
                            !hackatimeLinked -> Quad(
                                Color(0x1F9398AA),
                                Color(0x339398AA),
                                Color(0xFF9398AA),
                                "Hackatime account not linked on Lapse"
                            )
                            else -> Quad(
                                Color(0x1F9398AA),
                                Color(0x339398AA),
                                Color(0xFF9398AA),
                                "No Hackatime project selected (optional)"
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = badgeBg,
                            border = BorderStroke(1.dp, badgeBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = badgeCopy,
                                color = badgeTextColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("UNLISTED" to "Unlisted", "PUBLIC" to "Public").forEach { (key, label) ->
                            val active = visibility == key
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) Color(0xFF282C3A) else Color(0xFF101116),
                                border = BorderStroke(1.dp, if (active) Color(0xFFEC3750) else Color.Transparent),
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
                                        color = if (active) Color(0xFFF3F4F6) else Color(0xFF9398AA),
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    val sanitizedNewProject = trimmedProject
                        .replace(Regex("[\\p{Cntrl}]+"), "")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    val finalProject = if (hackatimeLinked) {
                        (matchedExisting ?: sanitizedNewProject).takeIf { it.isNotBlank() }
                    } else null

                    errorMsg?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x2AE53935),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(err, color = Color(0xFFFF8A80), fontSize = 12.sp)
                                if (finalProject != null && matchedExisting == null && !isSubmitting) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                isSubmitting = true
                                                errorMsg = null
                                                runCatching {
                                                    client.publishTimelapse(
                                                        panelToken = activePanelToken,
                                                        name = title.trim(),
                                                        description = description.trim(),
                                                        visibility = visibility,
                                                        hackatimeProject = null
                                                    )
                                                }.onSuccess { res ->
                                                    publishResult = res
                                                    onPublished(res)
                                                }.onFailure { e2 ->
                                                    errorMsg = e2.message ?: "Publish failed"
                                                }
                                                isSubmitting = false
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Publish Now Without New Project", color = Color(0xFFF3F4F6), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        enabled = !isSubmitting && !draftMissingPermanently && title.trim().length >= 2,
                        onClick = {
                            scope.launch {
                                isSubmitting = true
                                errorMsg = null
                                runCatching {
                                    client.publishTimelapse(
                                        panelToken = activePanelToken,
                                        name = title.trim(),
                                        description = description.trim(),
                                        visibility = visibility,
                                        hackatimeProject = finalProject
                                    )
                                }.onSuccess { res ->
                                    publishResult = res
                                    onPublished(res)
                                }.onFailure { err ->
                                    errorMsg = err.message ?: "Publish failed"
                                }
                                isSubmitting = false
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEC3750), contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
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
                            Text("Open Web Publish Page Instead", color = Color(0xFF9398AA), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
