package com.partofcosmos.lookout.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = LookoutPalette.BgElevated,
                border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = doc.title,
                        color = LookoutPalette.InkPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        sections.forEach { section ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = LookoutPalette.BgCanvas,
                                border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = section.heading,
                                        color = LookoutPalette.InkPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = section.body,
                                        color = LookoutPalette.InkSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LookoutPalette.ActionPrimaryBg,
                            contentColor = LookoutPalette.ActionPrimaryInk
                        ),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Close", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
