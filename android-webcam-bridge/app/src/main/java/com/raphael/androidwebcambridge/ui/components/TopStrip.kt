package com.raphael.androidwebcambridge.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raphael.androidwebcambridge.bridge.BridgeState
import com.raphael.androidwebcambridge.bridge.TallyState
import com.raphael.androidwebcambridge.ui.theme.CamColors

@Composable
fun TopStrip(
    state: BridgeState,
    onLensClick: () -> Unit,
    onPttPress: () -> Unit = {},
    onPttRelease: () -> Unit = {},
    transmitting: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        TopInfoBar(state = state)

        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PttButton(speaking = transmitting, onPress = onPttPress, onRelease = onPttRelease)
            CircleButton(
                icon = Icons.Filled.Cameraswitch,
                onClick = onLensClick,
                contentDescription = "Switch Camera",
            )
        }
    }
}

@Composable
fun PttButton(
    speaking: Boolean,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    Surface(
        color = if (speaking) CamColors.Red else CamColors.HUD,
        shape = CircleShape,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onPress()
                    try {
                        // ponytail: wait for release, no slop or timeout
                        while (awaitPointerEvent().changes.any { it.pressed }) { /* spin */ }
                    } finally {
                        onRelease()
                    }
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Mic,
                contentDescription = "Push to Talk",
                tint = if (speaking) Color.White else CamColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    contentDescription: String,
) {
    Surface(
        color = CamColors.HUD,
        shape = CircleShape,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = CamColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun TopInfoBar(state: BridgeState) {
    Surface(
        color = CamColors.HUD,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            // Camera label row
            val lensLabel = state.lensDisplayName.ifBlank { "CAM" }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = lensLabel.uppercase(),
                    color = CamColors.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                )
                // thin vertical rule
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(12.dp)
                        .background(CamColors.TextDim),
                )
                InfoCapsule(text = state.settings.resolutionPreset.label)
                InfoCapsule(text = "${state.settings.frameRate} FPS")
                InfoCapsule(text = if (state.settings.iso == 0) "ISO AUTO" else "ISO ${state.settings.iso}")
            }

            // Status row
            val hasStatus = state.serverRunning
                    || state.tallyState != TallyState.IDLE
                    || state.connectedClients > 0

            if (hasStatus) {
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.serverRunning) {
                        StatusPip(text = "SERVER", color = CamColors.Green)
                    }
                    if (state.connectedClients > 0) {
                        StatusPip(
                            text = "${state.connectedClients} CLIENT${if (state.connectedClients != 1) "S" else ""}",
                            color = CamColors.Green,
                        )
                    }
                    if (state.tallyState != TallyState.IDLE) {
                        val tallyColor = when (state.tallyState) {
                            TallyState.PROGRAM -> CamColors.Red
                            TallyState.PREVIEW -> CamColors.Green
                            else -> CamColors.Amber
                        }
                        StatusPip(text = state.tallyState.name, color = tallyColor)
                    }
                }
            }
        }
    }
}

/** Monospace label badge — camera params */
@Composable
private fun InfoCapsule(text: String) {
    Text(
        text = text,
        color = CamColors.TextSecondary,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.5.sp,
    )
}

/** Coloured dot + uppercase status label */
@Composable
private fun StatusPip(text: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(color, shape = CircleShape),
        )
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
    }
}
