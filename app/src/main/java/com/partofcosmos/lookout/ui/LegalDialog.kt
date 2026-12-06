package com.partofcosmos.lookout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class LegalDocument(val title: String) {
    PRIVACY("Privacy Policy"),
    TERMS("Terms of Use"),
    LICENSES("Open-Source Licenses")
}

private data class LegalSection(
    val heading: String,
    val body: String
)

@Composable
fun LegalDocumentDialog(
    doc: LegalDocument,
    onDismiss: () -> Unit
) {
    val sections = when (doc) {
        LegalDocument.PRIVACY -> listOf(
            LegalSection(
                heading = "No Analytics, Ads, or Tracking",
                body = "Lookout Android (com.partofcosmos.lookout) is an open-source timelapse recorder. It contains zero analytics, zero ads, and zero third-party tracking SDKs."
            ),
            LegalSection(
                heading = "Local Recordings",
                body = "Local MP4 recordings stay strictly on your device in Movies/Lookout and the app cache. Nothing is uploaded unless you explicitly start a cloud session."
            ),
            LegalSection(
                heading = "Cloud Sessions & Hack Club Lapse",
                body = "Cloud recordings only upload captured frames to Hack Club Lookout (lookout.hackclub.com) and Hack Club Lapse (lapse.hackclub.com) when you explicitly sign in and start a cloud session."
            ),
            LegalSection(
                heading = "Account Token Storage",
                body = "Your Lapse device token is stored locally on your device with Android Auto Backup disabled (allowBackup=\"false\"). Disconnecting your account deletes the stored token immediately."
            ),
            LegalSection(
                heading = "Permissions",
                body = "Camera, Screen Capture, Overlay, and Notification permissions are used solely to record timelapses and display recording controls."
            )
        )

        LegalDocument.TERMS -> listOf(
            LegalSection(
                heading = "License & As-Is Software",
                body = "Lookout Android is provided as-is under the MIT License for personal use and Hack Club project time-tracking, without warranty of any kind."
            ),
            LegalSection(
                heading = "Recording Responsibility",
                body = "You are responsible for ensuring you have permission to record any content shown on your screen or captured by your camera."
            ),
            LegalSection(
                heading = "Community Guidelines",
                body = "When publishing timelapses to Hack Club Lapse or linking sessions to Hackatime, you are responsible for complying with Hack Club Lapse and Hackatime community guidelines."
            )
        )

        LegalDocument.LICENSES -> listOf(
            LegalSection(
                heading = "Lookout Android",
                body = "MIT License\ngithub.com/partofcosmos-site/lookout-android"
            ),
            LegalSection(
                heading = "Jetpack Compose & AndroidX",
                body = "Apache License 2.0"
            ),
            LegalSection(
                heading = "OkHttp",
                body = "Apache License 2.0"
            ),
            LegalSection(
                heading = "Kotlin Coroutines",
                body = "Apache License 2.0"
            ),
            LegalSection(
                heading = "Hack Club Lookout / Lapse Protocol Integration",
                body = "MIT License"
            )
        )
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
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(20.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFEC3750))
                        )
                        Text(
                            text = doc.title,
                            color = Color(0xFFF3F4F6),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = Color(0xFF9398AA), fontSize = 13.sp)
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    sections.forEach { section ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF101116),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = section.heading,
                                    color = Color(0xFFF3F4F6),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = section.body,
                                    color = Color(0xFF9398AA),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFEC3750),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Close", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
