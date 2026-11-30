package com.raphael.androidwebcambridge.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raphael.androidwebcambridge.bridge.BridgeState
import com.raphael.androidwebcambridge.bridge.formatShutter

@Composable
fun BottomStrip(
    state: BridgeState,
    isControlActive: (OverlayControl) -> Boolean,
    onControlClick: (OverlayControl) -> Unit,
    activeRail: BridgeState.RailType?,
    onRailClick: (BridgeState.RailType) -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        color = Color(0xCC0A0F1E),
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlTile(
                label = "ISO",
                reading = if (state.settings.iso == 0) "AUTO" else state.settings.iso.toString(),
                active = isControlActive(OverlayControl.ISO),
                isRailActive = activeRail == BridgeState.RailType.ISO,
                onClick = { onControlClick(OverlayControl.ISO) },
                onLongClick = { onRailClick(BridgeState.RailType.ISO) },
                modifier = Modifier.weight(1f),
            )
            TileSeparator()
            ControlTile(
                label = "SHUTTER",
                reading = formatShutter(state.settings.shutterSpeedMs),
                active = isControlActive(OverlayControl.SHUTTER),
                isRailActive = activeRail == BridgeState.RailType.SHUTTER,
                onClick = { onControlClick(OverlayControl.SHUTTER) },
                onLongClick = { onRailClick(BridgeState.RailType.SHUTTER) },
                modifier = Modifier.weight(1f),
            )
            TileSeparator()
            ControlTile(
                label = "WB",
                reading = if (state.settings.whiteBalanceKelvin == 0) "AUTO" else "${state.settings.whiteBalanceKelvin}K",
                active = isControlActive(OverlayControl.WB),
                onClick = { onControlClick(OverlayControl.WB) },
                modifier = Modifier.weight(1f),
            )
            TileSeparator()
            ControlTile(
                label = "RES",
                reading = state.settings.resolutionPreset.label,
                active = isControlActive(OverlayControl.RESOLUTION),
                onClick = { onControlClick(OverlayControl.RESOLUTION) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TileSeparator() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(32.dp)
            .background(Color(0x1AFFFFFF)),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ControlTile(
    label: String,
    reading: String,
    active: Boolean,
    isRailActive: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val amberBorder = Color(0xFFF59E0B)
    val tileBackground = if (active) Color(0x33F59E0B) else Color(0xCC0A0F1E)

    Box(
        modifier =
            modifier
                .height(60.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(tileBackground)
                .then(
                    if (active) {
                        Modifier.drawBehind {
                            val strokeWidth = 2.dp.toPx()
                            drawLine(
                                color = amberBorder,
                                start = Offset(0f, size.height - strokeWidth / 2),
                                end = Offset(size.width, size.height - strokeWidth / 2),
                                strokeWidth = strokeWidth,
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Rail active indicator dot above value
            if (isRailActive) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .background(amberBorder, shape = RoundedCornerShape(2.dp)),
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
            Text(
                text = label,
                color = Color(0xFF64748B),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Normal,
                letterSpacing = 1.sp,
            )
            Text(
                text = reading,
                color = Color(0xFFFFFFFF),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
