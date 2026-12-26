package com.podpulse.airpods

import android.os.Bundle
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Earbuds
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.podpulse.airpods.ble.PodStateStore
import com.podpulse.airpods.ui.AccentAmber
import com.podpulse.airpods.ui.AccentCyan
import com.podpulse.airpods.ui.AccentGreen
import com.podpulse.airpods.ui.AccentRose
import com.podpulse.airpods.ui.BgDark
import com.podpulse.airpods.ui.BorderSubtle
import com.podpulse.airpods.ui.CardDark
import com.podpulse.airpods.ui.CardElevated
import com.podpulse.airpods.ui.PodPulseTheme
import com.podpulse.airpods.ui.TextPrimary
import com.podpulse.airpods.ui.TextSecondary

class PopupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PodPulseTheme {
                val state by PodStateStore.state.collectAsState()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {},
                        color = CardDark,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, BorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = state.deviceName,
                                    color = TextPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = TextSecondary)
                                }
                            }
                            Text(
                                text = if (state.lidOpen) "Case open • Ready" else "AirPods Pro 2 Battery Snapshot",
                                color = TextSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.align(Alignment.Start)
                            )
                            Spacer(Modifier.height(22.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                PopupBatteryRing("Left", state.leftBattery ?: state.combinedHfpBattery, state.leftCharging)
                                PopupBatteryRing("Right", state.rightBattery ?: state.combinedHfpBattery, state.rightCharging)
                                PopupBatteryRing("Case", state.caseBattery, state.caseCharging)
                            }
                            Spacer(Modifier.height(22.dp))
                            Button(
                                onClick = { finish() },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentCyan,
                                    contentColor = BgDark
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Done", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupBatteryRing(label: String, level: Int?, charging: Boolean) {
    val progress = ((level ?: 0) / 100f).coerceIn(0f, 1f)
    val color = when {
        level == null -> BorderSubtle
        charging -> AccentAmber
        level <= 20 -> AccentRose
        else -> AccentGreen
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(72.dp)) {
            CircularProgressIndicator(
                progress = { 1f },
                modifier = Modifier.fillMaxSize(),
                color = CardElevated,
                strokeWidth = 6.dp
            )
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxSize(),
                color = color,
                strokeWidth = 6.dp,
                strokeCap = StrokeCap.Round
            )
            if (charging) {
                Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(22.dp))
            } else {
                Icon(Icons.Rounded.Earbuds, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(level?.let { "$it%" } ?: "--", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, color = TextSecondary, fontSize = 12.sp)
    }
}
