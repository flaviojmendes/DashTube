/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app.onboarding

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dashtube.app.iptv.IptvRepository
import kotlinx.coroutines.launch

data class OnboardingStatus(
    val notificationsGranted: Boolean,
    val otaInstallGranted: Boolean,
    val batteryUnrestricted: Boolean
) {
    val completedPermissionCount: Int
        get() = listOf(notificationsGranted, otaInstallGranted, batteryUnrestricted).count { it }
}

internal object OnboardingStepper {
    const val TOTAL_STEPS = 4
    const val STEP_WELCOME = 0
    const val STEP_PERMISSIONS = 1
    const val STEP_ANDROID_AUTO = 2
    const val STEP_CONTENT = 3

    fun nextStep(current: Int): Int = (current + 1).coerceAtMost(TOTAL_STEPS - 1)
    fun previousStep(current: Int): Int = (current - 1).coerceAtLeast(0)
}

@Composable
fun OnboardingScreen(
    context: Context,
    status: OnboardingStatus,
    onRequestNotifications: () -> Unit,
    onOpenOtaInstallPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onImportM3uFile: () -> Unit,
    onFinish: (openLiveTvTab: Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val channels by IptvRepository.channels.collectAsState()
    val playlists by IptvRepository.playlists.collectAsState()

    var currentStep by remember { mutableIntStateOf(OnboardingStepper.STEP_WELCOME) }
    var showAddM3uDialog by remember { mutableStateOf(false) }
    var isImportingUrl by remember { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // Top Bar: Back + Progress Bars + Skip
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            if (currentStep > 0) {
                IconButton(
                    onClick = { currentStep = OnboardingStepper.previousStep(currentStep) },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
            } else {
                Spacer(Modifier.size(38.dp))
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in 0 until OnboardingStepper.TOTAL_STEPS) {
                    val active = i == currentStep
                    val passed = i < currentStep
                    Box(
                        modifier = Modifier
                            .height(4.dp)
                            .width(if (active) 26.dp else 12.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    active -> Color(0xFFE52D27)
                                    passed -> Color.White.copy(alpha = 0.7f)
                                    else -> Color.White.copy(alpha = 0.18f)
                                }
                            )
                    )
                }
            }

            TextButton(onClick = { onFinish(false) }) {
                Text(
                    text = "Skip",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 13.sp
                )
            }
        }

        // Animated Step Body
        AnimatedContent(
            targetState = currentStep,
            transitionSpec = {
                if (targetState > initialState) {
                    (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(220)) { -it / 3 } + fadeOut(tween(180)))
                } else {
                    (slideInHorizontally(tween(260)) { -it / 3 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(180)))
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            label = "onboarding_step"
        ) { step ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 12.dp, bottom = 16.dp)
            ) {
                when (step) {
                    OnboardingStepper.STEP_WELCOME -> WelcomeStepContent()
                    OnboardingStepper.STEP_PERMISSIONS -> PermissionsStepContent(
                        status = status,
                        onRequestNotifications = onRequestNotifications,
                        onOpenOtaInstallPermission = onOpenOtaInstallPermission,
                        onOpenBatterySettings = onOpenBatterySettings
                    )
                    OnboardingStepper.STEP_ANDROID_AUTO -> AndroidAutoStepContent(
                        onOpenAndroidAutoSettings = { openAndroidAutoSettings(context) }
                    )
                    OnboardingStepper.STEP_CONTENT -> ContentStepContent(
                        playlistCount = playlists.size,
                        channelCount = channels.size,
                        feedback = importFeedback,
                        onAddM3uUrl = { showAddM3uDialog = true },
                        onImportM3uFile = onImportM3uFile
                    )
                }
            }
        }

        // Bottom Primary Action Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp)
        ) {
            val isLastStep = currentStep == OnboardingStepper.STEP_CONTENT
            val buttonLabel = when (currentStep) {
                OnboardingStepper.STEP_WELCOME -> "Get Started"
                OnboardingStepper.STEP_PERMISSIONS -> if (status.notificationsGranted && status.otaInstallGranted) {
                    "All Set — Continue"
                } else {
                    "Continue"
                }
                OnboardingStepper.STEP_ANDROID_AUTO -> "Next"
                else -> if (playlists.isNotEmpty()) "Start Watching" else "Open YouTube"
            }

            Button(
                onClick = {
                    if (isLastStep) {
                        onFinish(playlists.isNotEmpty())
                    } else {
                        currentStep = OnboardingStepper.nextStep(currentStep)
                    }
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text(
                    text = buttonLabel,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (!isLastStep) {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (isLastStep && playlists.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { onFinish(false) },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        text = "Open YouTube instead",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }

    if (showAddM3uDialog) {
        OnboardingAddM3uDialog(
            isBusy = isImportingUrl,
            onDismiss = { if (!isImportingUrl) showAddM3uDialog = false },
            onAdd = { name, url ->
                scope.launch {
                    isImportingUrl = true
                    val res = IptvRepository.addPlaylistFromUrl(context, name, url)
                    isImportingUrl = false
                    res.onSuccess { pl ->
                        showAddM3uDialog = false
                        importFeedback = "Added ${pl.name} (${pl.channelCount} channels)"
                    }.onFailure { err ->
                        importFeedback = err.message ?: "Failed to load playlist"
                    }
                }
            }
        )
    }
}

@Composable
private fun WelcomeStepContent() {
    Spacer(Modifier.height(12.dp))
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(68.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x29E52D27))
            .border(1.dp, Color(0x66E52D27), RoundedCornerShape(20.dp))
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color(0xFFE52D27),
            modifier = Modifier.size(38.dp)
        )
    }
    Spacer(Modifier.height(22.dp))
    Text(
        text = "Welcome to DashTube",
        color = Color.White,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 34.sp
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = "A clean YouTube, Netflix & Live TV experience built for Android Auto. Let's get everything ready in under a minute.",
        color = Color.White.copy(alpha = 0.68f),
        fontSize = 15.sp,
        lineHeight = 22.sp
    )

    Spacer(Modifier.height(28.dp))

    FeatureHighlightRow(
        icon = Icons.Rounded.DirectionsCar,
        title = "Car-First Video When Parked",
        description = "Switch between dark YouTube, Netflix (Widevine L3), and fullscreen Live TV with zero browser clutter."
    )
    Spacer(Modifier.height(14.dp))
    FeatureHighlightRow(
        icon = Icons.Rounded.CastConnected,
        title = "Control Everything From Your Phone",
        description = "Browse YouTube, search channels, or share from the YouTube app to play on your car screen in one tap."
    )
    Spacer(Modifier.height(14.dp))
    FeatureHighlightRow(
        icon = Icons.Rounded.Headphones,
        title = "Audio Continues While Driving",
        description = "When your car starts moving, audio carries on in Android Auto Media with steering-wheel controls."
    )
}

@Composable
private fun PermissionsStepContent(
    status: OnboardingStatus,
    onRequestNotifications: () -> Unit,
    onOpenOtaInstallPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    Text(
        text = "Quick Permissions",
        color = Color.White,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = "Grant these so playback keeps working when your phone locks and DashTube can update itself automatically.",
        color = Color.White.copy(alpha = 0.65f),
        fontSize = 14.sp,
        lineHeight = 20.sp
    )

    Spacer(Modifier.height(22.dp))

    PermissionCard(
        icon = Icons.Rounded.Notifications,
        title = "Notifications",
        subtitle = "Required to keep car sessions and in-motion audio alive while your screen is locked.",
        granted = status.notificationsGranted,
        actionLabel = "Allow",
        onClick = onRequestNotifications
    )

    Spacer(Modifier.height(12.dp))

    PermissionCard(
        icon = Icons.Rounded.SystemUpdate,
        title = "Built-in OTA Updates",
        subtitle = "Allows DashTube to install new updates directly without any third-party app.",
        granted = status.otaInstallGranted,
        actionLabel = "Enable",
        onClick = onOpenOtaInstallPermission
    )

    Spacer(Modifier.height(12.dp))

    PermissionCard(
        icon = Icons.Rounded.BatteryChargingFull,
        title = "Unrestricted Battery (Recommended)",
        subtitle = "Prevents Android from pausing IPTV or YouTube audio when your phone goes to sleep.",
        granted = status.batteryUnrestricted,
        actionLabel = "Settings",
        onClick = onOpenBatterySettings
    )
}

@Composable
private fun AndroidAutoStepContent(
    onOpenAndroidAutoSettings: () -> Unit
) {
    Text(
        text = "Show DashTube in Your Car",
        color = Color.White,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = "Android Auto hides non-Play Store apps by default. Enable Unknown Sources once so DashTube appears on your dashboard.",
        color = Color.White.copy(alpha = 0.65f),
        fontSize = 14.sp,
        lineHeight = 20.sp
    )

    Spacer(Modifier.height(20.dp))

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF101014))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        NumberedInstructionRow(
            number = "1",
            text = "Tap the button below to open Android Auto Settings."
        )
        NumberedInstructionRow(
            number = "2",
            text = "Scroll to the bottom and tap Version 10 times, then confirm Developer Mode."
        )
        NumberedInstructionRow(
            number = "3",
            text = "Tap the top-right ⋮ menu and select Developer settings."
        )
        NumberedInstructionRow(
            number = "4",
            text = "Scroll down and turn on Unknown sources."
        )
    }

    Spacer(Modifier.height(18.dp))

    OutlinedButton(
        onClick = onOpenAndroidAutoSettings,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Open Android Auto Settings",
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }

    Spacer(Modifier.height(14.dp))

    Text(
        text = "Tip: Video works while parked. When you start driving, audio continues automatically inside Android Auto's Media player.",
        color = Color.White.copy(alpha = 0.5f),
        fontSize = 12.sp,
        lineHeight = 18.sp
    )
}

@Composable
private fun ContentStepContent(
    playlistCount: Int,
    channelCount: Int,
    feedback: String?,
    onAddM3uUrl: () -> Unit,
    onImportM3uFile: () -> Unit
) {
    Text(
        text = "Set Up Live TV & YouTube",
        color = Color.White,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = "Add your IPTV M3U playlist now if you want Live TV in your car, or skip straight to YouTube — you can always add playlists later.",
        color = Color.White.copy(alpha = 0.65f),
        fontSize = 14.sp,
        lineHeight = 20.sp
    )

    Spacer(Modifier.height(22.dp))

    if (playlistCount > 0) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x1F3DDC84))
                .border(1.dp, Color(0x553DDC84), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = Color(0xFF3DDC84),
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = "Live TV Ready",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "$playlistCount playlist(s) • $channelCount channels loaded",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }

    if (!feedback.isNullOrBlank()) {
        Text(
            text = feedback,
            color = Color(0xFF8AB4F8),
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 12.dp)
        )
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF101014))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.LiveTv,
                contentDescription = null,
                tint = Color(0xFFE52D27),
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "IPTV Playlist (Optional)",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = "Supports M3U / M3U8 URLs (including Xtream Codes) and local .m3u files.",
            color = Color.White.copy(alpha = 0.58f),
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = onAddM3uUrl,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFE52D27),
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Add M3U URL", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        OutlinedButton(
            onClick = onImportM3uFile,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            Icon(
                Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text("Import Local .m3u File", color = Color.White, fontSize = 13.sp)
        }
    }

    Spacer(Modifier.height(16.dp))

    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0E0E12))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "YouTube is ready right away. Sign into your Google account once on the YouTube tab and your subscriptions & history will automatically sync to your car display.",
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
    }
}

@Composable
private fun FeatureHighlightRow(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF101014))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun PermissionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (granted) Color(0x163DDC84) else Color(0xFF101014))
            .border(
                width = 1.dp,
                color = if (granted) Color(0x4D3DDC84) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(enabled = !granted, onClick = onClick)
            .padding(14.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (granted) Color(0x293DDC84) else Color.White.copy(alpha = 0.08f))
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = if (granted) Color(0xFF3DDC84) else Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(10.dp))
        if (granted) {
            Text(
                text = "Ready",
                color = Color(0xFF3DDC84),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        } else {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = actionLabel,
                    color = Color.Black,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun NumberedInstructionRow(number: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Color(0x33E52D27))
        ) {
            Text(
                text = number,
                color = Color(0xFFFF6B66),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun OnboardingAddM3uDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onAdd: (name: String, url: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141418),
        title = {
            Text("Add M3U Playlist", color = Color.White, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name (optional)") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("M3U / M3U8 URL") },
                    placeholder = { Text("https://...") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Downloading & parsing playlist...",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isBusy && url.isNotBlank(),
                onClick = { onAdd(name, url) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text("Add", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(enabled = !isBusy, onClick = onDismiss) {
                Text("Cancel", color = Color.White.copy(alpha = 0.7f))
            }
        }
    )
}

private fun openAndroidAutoSettings(context: Context) {
    val candidates = listOf(
        Intent("com.google.android.projection.gearhead.SETTINGS")
            .setPackage("com.google.android.projection.gearhead"),
        context.packageManager.getLaunchIntentForPackage("com.google.android.projection.gearhead"),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.google.android.projection.gearhead")),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        if (intent == null) continue
        val launched = runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (launched) return
    }
}
