package com.echoguard.wear

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.echoguard.shared.AuthenticatedSyncCodec
import com.echoguard.shared.PairingQrCodec
import java.net.Inet4Address
import java.net.NetworkInterface

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF64D8D2),
                    onPrimary = Color(0xFF042029),
                    background = Color(0xFF0B141B),
                    surface = Color(0xFF13222E)
                )
            ) {
                CompanionScreen()
            }
        }
    }
}

private fun detectLocalSubnetPrefix(): String? = runCatching {
    val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
    for (iface in ifaces) {
        if (!iface.isUp || iface.isLoopback) continue
        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr is Inet4Address && !addr.isLoopbackAddress && (addr.isSiteLocalAddress || addr.isLinkLocalAddress)) {
                val ip = addr.hostAddress ?: continue
                val lastDot = ip.lastIndexOf('.')
                if (lastDot > 0) return@runCatching ip.substring(0, lastDot + 1)
            }
        }
    }
    null
}.getOrNull()

private fun formatPairingInput(raw: String): String {
    val clean = raw.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(16)
    return clean.chunked(4).joinToString("-")
}

@Composable
private fun CompanionScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isRound = LocalConfiguration.current.isScreenRound
    val prefs = remember { context.getSharedPreferences("connection_v2", android.content.Context.MODE_PRIVATE) }
    val state by WearRuntime.state.collectAsState()
    val detectedPrefix = remember { detectLocalSubnetPrefix() }
    var edit by remember { mutableStateOf(prefs.getString("code", "").isNullOrBlank()) }
    var host by remember { mutableStateOf(prefs.getString("host", "").orEmpty().ifBlank { detectedPrefix.orEmpty() }) }
    var code by remember { mutableStateOf(prefs.getString("code", "").orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun start() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WearSyncService::class.java)) }
            .onFailure { error = "无法开启连接：" + it.message }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }

    val padH = if (isRound) 24.dp else 18.dp
    val padV = if (isRound) 30.dp else 20.dp

    Surface(color = Color(0xFF060B11), modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        0.0f to Color(0xFF0E2B38),
                        0.85f to Color(0xFF060B11)
                    )
                )
                .verticalScroll(rememberScrollState())
                .padding(horizontal = padH, vertical = padV),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("听界", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center, letterSpacing = 0.5.sp)
            Surface(
                color = if (state.connected) Color(0xFF22D3EE).copy(alpha = 0.16f) else Color(0xFF132230),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, if (state.connected) Color(0xFF22D3EE).copy(alpha = 0.65f) else Color(0xFF263E52))
            ) {
                Row(
                    Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.connected) Color(0xFF34D399) else Color(0xFF8FA7B5))
                    )
                    Text(
                        if (state.connected) "已加密连接主端" else state.message.ifBlank { "等待连接" },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.connected) Color(0xFF67E8F9) else Color(0xFFBFD0DA)
                    )
                }
            }

            if (edit) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { raw ->
                        val parsed = PairingQrCodec.parsePayload(raw)
                        val pHost = parsed?.host
                        val pCode = parsed?.code
                        if (!pHost.isNullOrBlank() && !pCode.isNullOrBlank()) {
                            host = pHost
                            code = pCode
                        } else {
                            host = raw.trim()
                        }
                        error = null
                    },
                    label = { Text("主端地址", fontSize = 12.sp) },
                    placeholder = { Text(detectedPrefix?.let { "${it}10" } ?: "192.168.x.x", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (detectedPrefix != null && host != detectedPrefix) {
                        TextButton(
                            onClick = { if (!host.startsWith(detectedPrefix)) host = detectedPrefix },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text("网段 $detectedPrefix", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            val parsed = PairingQrCodec.parsePayload(clip)
                            if (parsed == null) {
                                error = "剪贴板未发现有效配对信息"
                            } else {
                                parsed.host?.let { host = it }
                                parsed.code?.let { code = it }
                                error = null
                            }
                        },
                        border = BorderStroke(0.8.dp, Color(0xFF22D3EE).copy(alpha = 0.55f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text("粘贴配对信息", fontSize = 11.sp, color = Color(0xFF67E8F9))
                    }
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { raw ->
                        val parsed = PairingQrCodec.parsePayload(raw)
                        val pHost = parsed?.host
                        val pCode = parsed?.code
                        if (!pHost.isNullOrBlank() && !pCode.isNullOrBlank()) {
                            host = pHost
                            code = pCode
                        } else {
                            code = formatPairingInput(raw)
                        }
                        error = null
                    },
                    label = { Text("16 位连接码", fontSize = 12.sp) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "在手机或电脑端「连接手表」查看地址与连接码。",
                    fontSize = 11.sp,
                    color = Color(0xFF9DB2BF),
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = {
                        val normalized = runCatching { AuthenticatedSyncCodec.normalizeCode(code) }.getOrNull()
                        when {
                            WearSyncService.privateAddress(host) == null -> error = "请输入有效的局域网 IPv4 地址"
                            normalized == null -> error = "请核对 16 位连接码"
                            else -> {
                                context.stopService(Intent(context, WearSyncService::class.java))
                                prefs.edit().putString("host", host).putString("code", normalized).apply()
                                edit = false
                                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    start()
                                }
                            }
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("加密连接") }
            } else {
                val accent = if (state.level == "FUZZY_SUSPECT") Color(0xFFFBBF24) else Color(0xFF34D399)
                Surface(
                    color = Color(0xFF0F1E2B),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.2.dp, accent.copy(alpha = 0.58f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to accent.copy(alpha = 0.14f), 0.7f to Color.Transparent))
                            .padding(13.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            state.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            textAlign = TextAlign.Center
                        )
                        if (state.transcript.isNotBlank()) {
                            Text(
                                state.transcript,
                                fontSize = 13.5.sp,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (state.provenance.isNotBlank()) {
                            Text(state.provenance, fontSize = 10.5.sp, color = Color(0xFF8FA7B5))
                        }
                    }
                }
                Button(
                    onClick = {
                        val intent = Intent(context, WearSyncService::class.java).setAction(WearSyncService.REPLAY)
                        if (state.eventReplaySupported && state.eventId.isNotBlank()) {
                            intent.putExtra(WearSyncService.EXTRA_EVENT_ID, state.eventId)
                        }
                        context.startService(intent)
                    },
                    enabled = state.running && state.connected,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (state.eventReplaySupported && state.eventId.isNotBlank()) "重听这条提醒" else "重听最近 5 秒") }
                if (!state.running) {
                    OutlinedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                start()
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("重新连接") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { edit = true }) { Text("修改连接", fontSize = 12.sp) }
                    if (state.running) {
                        TextButton(onClick = {
                            context.stopService(Intent(context, WearSyncService::class.java))
                        }) { Text("断开", fontSize = 12.sp, color = Color(0xFFFFA5A5)) }
                    }
                }
            }
            error?.let {
                Text(it, color = Color(0xFFFFA5A5), fontSize = 11.5.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
