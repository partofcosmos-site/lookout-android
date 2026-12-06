package com.partofcosmos.lookout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import kotlinx.coroutines.launch

/**
 * 100% Native Publish-to-Lapse Dialog with live Hackatime project picker,
 * custom project input, Public/Unlisted selector, and direct Lapse API submission.
 */
@Composable
fun NativePublishDialog(
    panelToken: String,
    fallbackWebUrl: String?,
    onPublished: (LapsePublishResult) -> Unit,
    onOpenWebFallback: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val client = remember { LapsePanelClient() }

    var isLoading by remember { mutableStateOf(true) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("PUBLIC") }
    var projects by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedProject by remember { mutableStateOf("") }
    var handle by remember { mutableStateOf("") }
    var alreadySubmitted by remember { mutableStateOf(false) }
    var publishResult by remember { mutableStateOf<LapsePublishResult?>(null) }

    LaunchedEffect(panelToken) {
        isLoading = true
        errorMsg = null
        runCatching {
            val info = client.fetchPanelInfo(panelToken)
            val projs = client.fetchHackatimeProjects(panelToken)
            info to projs
        }.onSuccess { (info, projs) ->
            handle = info.handle
            alreadySubmitted = info.alreadySubmitted
            if (title.isBlank() && !info.suggestedName.isNullOrBlank()) {
                title = info.suggestedName
            }
            projects = projs
            if (selectedProject.isBlank() && projs.isNotEmpty()) {
                selectedProject = projs.first()
            }
        }.onFailure { err ->
            errorMsg = err.message ?: "Failed to load Lapse publish panel"
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF161820),
            modifier = Modifier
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
                    TextButton(onClick = onDismiss) {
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
                            Text("Loading Hackatime projects...", color = Color(0xFF9398AA), fontSize = 13.sp)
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
                        Text(err, color = Color(0xFFFF8A98), fontSize = 12.sp)
                    }

                    // Title
                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 60) title = it },
                        label = { Text("Timelapse Title", color = Color(0xFF9398AA), fontSize = 12.sp) },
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

                    // Description
                    OutlinedTextField(
                        value = description,
                        onValueChange = { if (it.length <= 280) description = it },
                        label = { Text("Description (optional)", color = Color(0xFF9398AA), fontSize = 12.sp) },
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

                    // Hackatime Project Picker (Real Projects + Custom Name)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hackatime Project", color = Color(0xFFF3F4F6), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (projects.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(projects) { proj ->
                                    val selected = selectedProject == proj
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
                            placeholder = { Text("Select above or type project name", color = Color(0xFF5F6476), fontSize = 12.sp) },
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
                    }

                    // Visibility
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("PUBLIC" to "Public", "UNLISTED" to "Unlisted").forEach { (key, label) ->
                            val active = visibility == key
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) Color(0xFF222530) else Color(0xFF101116))
                                    .clickable { visibility = key }
                                    .padding(vertical = 11.dp),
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

                    Button(
                        enabled = !isSubmitting && title.trim().length >= 2,
                        onClick = {
                            scope.launch {
                                isSubmitting = true
                                errorMsg = null
                                runCatching {
                                    client.publishTimelapse(
                                        panelToken = panelToken,
                                        name = title,
                                        description = description,
                                        visibility = visibility,
                                        hackatimeProject = selectedProject.takeIf { it.isNotBlank() }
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
                        contentPadding = PaddingValues(vertical = 15.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Publishing...", fontWeight = FontWeight.Bold)
                        } else {
                            Text("Publish Timelapse", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (!fallbackWebUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = { onOpenWebFallback(fallbackWebUrl) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open in Web Panel instead", color = Color(0xFF9398AA), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
