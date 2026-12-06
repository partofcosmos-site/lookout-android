package com.partofcosmos.lookout.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101116))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            // Clean Brand Mark
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFEC3750)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = LookoutIcons.RecordLens,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Welcome to Lookout",
                    color = Color(0xFFF3F4F6),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp
                )
                Text(
                    text = "Record screen and camera timelapses on Android. Sync straight to Hack Club Lapse & Hackatime, or save MP4 videos locally on your device.",
                    color = Color(0xFF9398AA),
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                )
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF181A22),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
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

            Spacer(Modifier.height(12.dp))
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!errorBanner.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF2D161C),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorBanner,
                        color = Color(0xFFFF8A98),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
            if (isLinked) {
                Button(
                    onClick = { onContinueToStudio(true) },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF22C55E),
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(vertical = 17.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Connected to Lapse \u00B7 Continue", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onSignInLapse,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFEC3750),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(vertical = 17.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Sign in with Hack Club Lapse", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }

                TextButton(
                    onClick = { onContinueToStudio(false) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Skip for now \u00B7 Use Offline MP4", color = Color(0xFF9398AA), fontSize = 14.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Privacy Policy",
                    color = Color(0xFF9398AA),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenLegal(LegalDocument.PRIVACY) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
                Text(
                    text = "\u00B7",
                    color = Color(0xFF5F6476),
                    fontSize = 12.sp
                )
                Text(
                    text = "Terms of Use",
                    color = Color(0xFF9398AA),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenLegal(LegalDocument.TERMS) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color(0xFF222530)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFFF3F4F6), modifier = Modifier.size(18.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color(0xFFF3F4F6), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF9398AA), fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
