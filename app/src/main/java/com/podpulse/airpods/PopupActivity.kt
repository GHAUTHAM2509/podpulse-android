package com.podpulse.airpods

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.podpulse.airpods.ble.PodStateStore
import com.podpulse.airpods.ui.AirPodsProHeroGraphic
import com.podpulse.airpods.ui.OneUiAmber
import com.podpulse.airpods.ui.OneUiCoral
import com.podpulse.airpods.ui.OneUiGlassCardStrong
import com.podpulse.airpods.ui.OneUiGlassPill
import com.podpulse.airpods.ui.OneUiGlassPillPressed
import com.podpulse.airpods.ui.OneUiGlassRimBottom
import com.podpulse.airpods.ui.OneUiGlassRimTop
import com.podpulse.airpods.ui.OneUiGreen
import com.podpulse.airpods.ui.OneUiTextPrimary
import com.podpulse.airpods.ui.OneUiTextSecondary
import com.podpulse.airpods.ui.PodPulseTheme

class PopupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Native One UI 9 hardware blur-behind on Android 12+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = 48
            }
        }

        setContent {
            PodPulseTheme {
                val state by PodStateStore.state.collectAsState()
                val accent = MaterialTheme.colorScheme.primary

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.24f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 20.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {},
                        color = OneUiGlassCardStrong,
                        shape = RoundedCornerShape(32.dp),
                        border = BorderStroke(
                            1.dp,
                            Brush.verticalGradient(listOf(OneUiGlassRimTop, OneUiGlassRimBottom))
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = state.deviceName,
                                color = OneUiTextPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (state.lidOpen) "Case opened • Ready" else "Battery snapshot",
                                color = OneUiTextSecondary,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(10.dp))

                            AirPodsProHeroGraphic(
                                connected = state.bluetoothConnected || state.detected,
                                leftActive = state.leftInEar || state.leftBattery != null,
                                rightActive = state.rightInEar || state.rightBattery != null,
                                caseCharging = state.caseCharging
                            )

                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PopupPillTile(
                                    Modifier.weight(1f),
                                    "Left",
                                    state.leftBattery ?: state.combinedHfpBattery,
                                    state.leftCharging
                                )
                                PopupPillTile(
                                    Modifier.weight(1f),
                                    "Right",
                                    state.rightBattery ?: state.combinedHfpBattery,
                                    state.rightCharging
                                )
                                PopupPillTile(
                                    Modifier.weight(1f),
                                    "Case",
                                    state.caseBattery,
                                    state.caseCharging
                                )
                            }

                            Spacer(Modifier.height(20.dp))
                            Button(
                                onClick = { finish() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(25.dp)
                            ) {
                                Text("Done", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupPillTile(modifier: Modifier, label: String, level: Int?, charging: Boolean) {
    val barColor = when {
        level == null -> OneUiGlassPillPressed
        charging -> OneUiAmber
        level <= 20 -> OneUiCoral
        else -> OneUiGreen
    }
    Surface(
        modifier = modifier,
        color = OneUiGlassPill,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.6.dp, OneUiGlassRimTop)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, color = OneUiTextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = level?.let { "$it%${if (charging) " ⚡" else ""}" } ?: "--",
                color = OneUiTextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { ((level ?: 0) / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = barColor,
                trackColor = Color(0xFF353847),
                strokeCap = StrokeCap.Round
            )
        }
    }
}
