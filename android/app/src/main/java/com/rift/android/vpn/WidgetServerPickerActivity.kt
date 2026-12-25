package com.rift.android.vpn

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rift.android.data.AppRepository
import com.rift.android.ui.RiftRadius
import com.rift.android.ui.RiftTheme
import com.rift.android.ui.resolveNodeCountryCode
import com.rift.android.ui.rpPalette
import com.rift.android.ui.stripLeadingFlag

class WidgetServerPickerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = AppRepository.getInstance(applicationContext)
        setContent {
            val state by repo.state.collectAsState()
            val dark = state.theme != "light"
            val p = rpPalette(dark)
            RiftTheme(darkTheme = dark) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { finish() }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .widthIn(max = 380.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            ),
                        shape = RoundedCornerShape(RiftRadius.Panel),
                        color = p.card,
                        border = BorderStroke(1.dp, p.lineStrong),
                        shadowElevation = 16.dp
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Выбрать сервер", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
                                IconButton(onClick = { finish() }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Outlined.Close, null, Modifier.size(18.dp), tint = p.muted)
                                }
                            }
                            if (state.profiles.isEmpty()) {
                                Text(
                                    "Серверы ещё не добавлены. Откройте Rift и добавьте сервер.",
                                    fontSize = 13.sp,
                                    color = p.muted,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 320.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(state.profiles, key = { it.id }) { prof ->
                                        val selected = prof.id == state.activeProfileId
                                        val code = resolveNodeCountryCode(prof.name, null)
                                        val cleanName = stripLeadingFlag(prof.name).ifBlank { prof.name }
                                        Surface(
                                            onClick = {
                                                val prev = state.profiles.find { it.id == state.activeProfileId }
                                                repo.update { it.copy(activeProfileId = prof.id) }
                                                if (RiftVpnService.runtime.value.connected) {
                                                    if (prev?.type.equals("http", true) || prof.type.equals("http", true)) {
                                                        RiftVpnService.start(applicationContext)
                                                    } else {
                                                        RiftVpnService.switchProxy(applicationContext, "node-${prof.id}")
                                                    }
                                                }
                                                RiftWidgetProvider.updateAll(applicationContext)
                                                finish()
                                            },
                                            shape = RoundedCornerShape(RiftRadius.Card),
                                            color = if (selected) p.elevated else p.page,
                                            border = BorderStroke(1.dp, if (selected) p.accent else p.line)
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                if (code.length == 2) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = p.input,
                                                        border = BorderStroke(1.dp, p.line),
                                                        modifier = Modifier.size(30.dp)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Text(code, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = p.secondary)
                                                        }
                                                    }
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(cleanName, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(prof.shortProto, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = p.muted)
                                                }
                                                if (selected) {
                                                    Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = p.accent)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
