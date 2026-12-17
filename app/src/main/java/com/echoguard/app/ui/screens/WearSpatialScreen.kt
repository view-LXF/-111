package com.echoguard.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.domain.HazardDirection
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoIcon
import com.echoguard.app.ui.components.EchoInsetDivider
import com.echoguard.app.ui.components.EchoKeyValueRow
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.EchoStatusDot
import com.echoguard.app.ui.components.EchoSwitchMark
import com.echoguard.app.ui.components.Motif
import com.echoguard.app.ui.components.echoCardShape
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.components.echoFieldShape
import com.echoguard.app.ui.components.echoSwitchColors
import com.echoguard.app.ui.theme.EchoTheme
import com.echoguard.shared.PairingQrCodec
import java.util.Locale

/**
 * 手表协同页面：以清晰键值行、4 位分组大号配对码与胶囊按钮呈现跨屏连接与传感状态。
 */
@Composable
fun WearSpatialScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onOpenStylePalette: () -> Unit = {},
    onReplay5s: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onTestDirectionalAlert: (HazardDirection) -> Unit,
    onTogglePocketSim: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onToggleLanSync: (Boolean) -> Unit,
    onRotatePairingCode: () -> Unit = {}
) {
    val c = EchoTheme.colors
    val cardShape = echoCardShape()
    val controlShape = echoControlShape()
    val fieldShape = echoFieldShape()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val isPlaying5s = state.activePlaybackTag == "last5s"
    var confirmRotation by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }

    if (confirmRotation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRotation = false },
            title = { Text("更换配对码？") },
            text = { Text("现有连接会断开。重新打开设备连接后，请用新配对码连接。") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { confirmRotation = false; onRotatePairingCode() }) {
                    Text("确认更换")
                }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmRotation = false }) { Text("取消") } }
        )
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            EchoPageHeader(
                title = "设备",
                subtitle = "让手表或另一台手机接收提醒、控制回放",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenStylePalette = onOpenStylePalette
            )
        }

        item {
            val isConnected = state.connectedWearIp != null
            val statusColor = when {
                isConnected -> c.emerald
                state.isLanSyncEnabled -> c.accent
                else -> c.textMuted
            }
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Surface(shape = fieldShape, color = c.console) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        EchoIcon(Motif.Phone, c.onConsole, Modifier.size(26.dp))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.SyncAlt, null, Modifier.size(22.dp), tint = c.signal)
                            Text(when {
                                isConnected -> "设备已连接"
                                state.isLanSyncEnabled -> "等待配对"
                                else -> "局域网同步"
                            }, color = c.consoleMuted, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                        EchoIcon(Motif.Watch, c.onConsole, Modifier.size(26.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = state.isLanSyncEnabled, role = Role.Switch,
                        onValueChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleLanSync(it)
                        }
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("允许设备连接", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            EchoStatusDot(color = statusColor, size = 7.dp)
                            Text(
                                text = when {
                                    isConnected -> "已连接：${state.connectedWearIp}"
                                    state.isLanSyncEnabled -> "局域网同步已开启"
                                    else -> "局域网同步已关闭"
                                },
                                fontSize = 12.5.sp,
                                color = c.textSecondary
                            )
                        }
                    }
                    EchoSwitchMark(state.isLanSyncEnabled)
                }

                if (state.isLanSyncEnabled && state.localLanIp != "未连局域网") {
                    val formattedCode = state.pairingCode
                        .filter { !it.isWhitespace() && it != '-' }
                        .ifBlank { state.pairingCode }
                        .chunked(4)
                        .joinToString("-")
                    val qrUri = remember(state.localLanIp, state.pairingCode) {
                        PairingQrCodec.formatUri(state.localLanIp, state.pairingCode)
                    }
                    val qrMatrix = remember(qrUri) { PairingQrCodec.encodeQr(qrUri) }

                    Spacer(Modifier.height(14.dp))

                    Surface(
                        color = c.cardBgSoft,
                        shape = cardShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("手机局域网地址", fontSize = 13.sp, color = c.textSecondary)
                            Text(state.localLanIp, fontSize = 15.sp, fontFamily = FontFamily.Monospace,
                                color = c.textPrimary, textAlign = TextAlign.Center)
                            Text("配对码", fontSize = 13.sp, color = c.textSecondary)
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                // Keep groups intact when a 16-character code needs two lines.
                                val display = if (maxWidth < (214 * LocalDensity.current.fontScale).dp) {
                                    formattedCode.split('-').chunked(2).joinToString("\n") { it.joinToString("-") }
                                } else formattedCode
                                Text(display, fontSize = 18.sp, lineHeight = 25.sp,
                                    fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                                    letterSpacing = 0.sp, color = c.accent, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth())
                            }
                            Surface(
                                color = Color.White,
                                shape = fieldShape
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Canvas(modifier = Modifier.size(132.dp)) {
                                        val count = qrMatrix.size
                                        val quiet = 4
                                        val cell = size.width / (count + quiet * 2)
                                        for (r in 0 until count) {
                                            for (col in 0 until count) {
                                                if (qrMatrix[r][col]) {
                                                    drawRect(
                                                        color = Color(0xFF09111B),
                                                        topLeft = Offset((col + quiet) * cell, (r + quiet) * cell),
                                                        size = Size(cell + 0.4f, cell + 0.4f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.QrCode2,
                                            contentDescription = null,
                                            tint = Color(0xFF08808A),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "配对二维码",
                                            fontSize = 10.5.sp,
                                            color = Color(0xFF475569)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    FilledTonalButton(
                        onClick = {
                            val endpoint = "地址：${state.localLanIp}  连接码：$formattedCode"
                            clipboard.setText(AnnotatedString(endpoint))
                            Toast.makeText(ctx, "已复制地址与连接码，可在伴侣端一键粘贴", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = c.brand,
                            contentColor = c.onBrand
                        ),
                        shape = controlShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("复制地址和配对码", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(formattedCode))
                                Toast.makeText(ctx, "已复制 16 位连接码", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = c.accentSoft,
                                contentColor = c.brand
                            ),
                            shape = controlShape,
                            contentPadding = PaddingValues(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("复制配对码", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { confirmRotation = true },
                            border = BorderStroke(0.5.dp, c.cardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textSecondary),
                            shape = controlShape,
                            contentPadding = PaddingValues(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("更换配对码", fontSize = 13.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "在另一台设备上粘贴配对信息，或输入上方地址和连接码。",
                        fontSize = 13.sp,
                        color = c.textSecondary,
                        lineHeight = 20.sp
                    )
                } else {
                    Spacer(Modifier.height(12.dp))
                    Text(if (state.isLanSyncEnabled) "未连接局域网。请先让两台设备连上同一 Wi-Fi 或热点。"
                        else "先让两台设备连接同一 Wi-Fi 或热点，再开启连接查看配对码。",
                        color = c.textSecondary, fontSize = 14.sp, lineHeight = 21.sp)
                }
            }
        }

        // 跨应用悬浮提醒
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("跨应用悬浮提醒", Modifier.weight(1f), fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Text(
                        text = if (state.hasOverlayPermission) "已授权" else "待设置",
                        color = if (state.hasOverlayPermission) c.emerald else c.amber,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (state.hasOverlayPermission) {
                        "悬浮提醒已允许，收到叫号时会在其他应用上方弹出核对胶囊。"
                    } else {
                        "可允许在其他应用上方显示提醒，方便戴耳机刷手机时核对叫号。"
                    },
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(14.dp))
                OutlinedButton(
                    onClick = onRequestOverlayPermission,
                    border = BorderStroke(0.5.dp, c.cardBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                    shape = controlShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("设置悬浮提醒权限", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        item {
            TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                Text(if (showDiagnostics) "收起拾音诊断" else "查看拾音诊断", color = c.accent)
            }
        }

        // 拾音传感键值面板与伴侣字幕预览
        if (showDiagnostics) item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Text("拾音与传感状态", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(8.dp))

                EchoKeyValueRow(
                    label = "当前拾音链路",
                    value = state.inputRouteLabel,
                    valueColor = c.accent
                )
                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                EchoKeyValueRow(
                    label = "拾音场景模式",
                    value = state.sensorTelemetry.pickupMode.label
                )
                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                EchoKeyValueRow(
                    label = "环境光照度",
                    value = String.format(Locale.US, "%.0f Lux", state.sensorTelemetry.lightLux)
                )
                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                EchoKeyValueRow(
                    label = "距离遮挡感知",
                    value = if (state.sensorTelemetry.isProximityNear) "贴近遮挡" else "无遮挡"
                )
                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("模拟进兜遮挡", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                        Text("用于测试 200Hz 高通滤除衣物摩擦声", fontSize = 12.sp, color = c.textMuted)
                    }
                    Switch(
                        checked = state.sensorTelemetry.manualPocketSimulation,
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTogglePocketSim(it)
                        },
                        colors = echoSwitchColors()
                    )
                }

                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                Spacer(Modifier.height(14.dp))

                Text("伴侣端实时字幕预览", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = c.cardBgSoft,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.activeCapsuleEvent?.recognizedTranscript ?: "收到提醒后，这里会同步显示对应字幕。",
                        color = c.textSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    onClick = onReplay5s,
                    enabled = state.bufferedSeconds > 0 || isPlaying5s,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isPlaying5s) c.accentSoft else c.cardBgSoft,
                        contentColor = if (isPlaying5s) c.brand else c.textPrimary,
                        disabledContainerColor = c.cardBgSoft,
                        disabledContentColor = c.textMuted
                    ),
                    shape = controlShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying5s) Icons.Rounded.Stop else Icons.Rounded.Replay,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isPlaying5s) "停止回放" else "重听刚才 5 秒",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
