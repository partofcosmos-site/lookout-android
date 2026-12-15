package com.partofcosmos.lookout.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun OnboardingScreen(
    isLinked: Boolean,
    errorBanner: String? = null,
    onSignInLapse: () -> Unit,
    onContinueToStudio: (preferCloud: Boolean) -> Unit,
    onOpenLegal: (LegalDocument) -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LookoutPalette.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Spacer(Modifier.height(12.dp))

                // Neutral graphite brand mark with quiet signal dot
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = LookoutPalette.BgElevated,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = LookoutIcons.RecordLens,
                            contentDescription = null,
                            tint = LookoutPalette.Crimson,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Welcome to Lookout",
                        color = LookoutPalette.InkPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = "Record screen and camera timelapses on Android. Sync directly to Hack Club Lapse & Hackatime, or save MP4 videos locally on your device.",
                        color = LookoutPalette.InkSecondary,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = LookoutPalette.BgElevated,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        FeatureRow(
                            icon = LookoutIcons.ScreenDisplay,
                            title = "Screen & Camera Timelapses",
                            subtitle = "Capture your full screen, a single app, or your desk with the front or rear camera."
                        )
                        FeatureRow(
                            icon = LookoutIcons.PlugConnect,
                            title = "Direct Lapse & Hackatime Publish",
                            subtitle = "Sign in once with Hack Club Lapse, pick your Hackatime project, and publish right from the app."
                        )
                        FeatureRow(
                            icon = LookoutIcons.Filmstrip,
                            title = "Offline Video & Floating Controls",
                            subtitle = "Save MP4 timelapses completely offline, with an optional compact floating control bar."
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!errorBanner.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = LookoutPalette.CrimsonDim,
                        border = BorderStroke(1.dp, LookoutPalette.Crimson.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorBanner,
                            color = LookoutPalette.InkPrimary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
                if (isLinked) {
                    Button(
                        onClick = { onContinueToStudio(true) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LookoutPalette.ActionPrimaryBg,
                            contentColor = LookoutPalette.ActionPrimaryInk
                        ),
                        contentPadding = PaddingValues(vertical = 15.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Connected to Lapse \u00B7 Continue", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onSignInLapse,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LookoutPalette.ActionPrimaryBg,
                            contentColor = LookoutPalette.ActionPrimaryInk
                        ),
                        contentPadding = PaddingValues(vertical = 15.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sign in with Hack Club Lapse", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }

                    TextButton(
                        onClick = { onContinueToStudio(false) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Skip for now \u00B7 Use Offline MP4", color = LookoutPalette.InkSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Privacy Policy",
                        color = LookoutPalette.InkMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onOpenLegal(LegalDocument.PRIVACY) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "\u00B7",
                        color = LookoutPalette.InkMuted,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Terms of Use",
                        color = LookoutPalette.InkMuted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onOpenLegal(LegalDocument.TERMS) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(LookoutPalette.BgSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = LookoutPalette.InkPrimary, modifier = Modifier.size(18.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = LookoutPalette.InkPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = LookoutPalette.InkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
