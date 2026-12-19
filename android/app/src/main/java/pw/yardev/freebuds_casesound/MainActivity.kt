package pw.yardev.freebuds_casesound

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val FallbackDarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    background = Color(0xFF141218),
    surface = Color(0xFF141218),
    surfaceVariant = Color(0xFF211F26),
    onSurface = Color(0xFFE6E0E9),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF49454F),
    error = Color(0xFFF2B8B5),
)

private val FallbackLightColors = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
)

private val StatusGreen = Color(0xFF4CAF7D)
private val StatusAmber = Color(0xFFE0A938)

private const val MAX_CLIP_SECS = 6.0f
private val APP_VERSION = BuildConfig.VERSION_NAME
private const val TG_URL = "https://t.me/yardev_code"
private const val RELEASES_API_URL = "https://api.github.com/repos/yardeff/FreeBuds-CaseSound/releases/latest"
private const val RELEASES_PAGE_URL = "https://github.com/yardeff/FreeBuds-CaseSound/releases/latest"

private sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val version: String, val url: String) : UpdateState
    data object Failed : UpdateState
}

private fun parseVersionTuple(ver: String): Triple<Int, Int, Int> {
    val clean = ver.trim().trimStart('v', 'V').substringBefore('-')
    val parts = clean.split('.').map { it.toIntOrNull() ?: 0 }
    return Triple(parts.getOrElse(0) { 0 }, parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
}

private fun isNewerVersion(remote: String, local: String): Boolean {
    val (r0, r1, r2) = parseVersionTuple(remote)
    val (l0, l1, l2) = parseVersionTuple(local)
    if (r0 != l0) return r0 > l0
    if (r1 != l1) return r1 > l1
    return r2 > l2
}

private suspend fun fetchLatestRelease(): UpdateState = withContext(Dispatchers.IO) {
    try {
        val conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FreeBuds-CaseSound/$APP_VERSION")
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext UpdateState.Failed
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trimStart('v', 'V')
            if (tag.isEmpty()) return@withContext UpdateState.Failed
            val url = json.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL }
            if (isNewerVersion(tag, APP_VERSION)) {
                UpdateState.Available(tag, url)
            } else {
                UpdateState.UpToDate
            }
        } finally {
            conn.disconnect()
        }
    } catch (_: Throwable) {
        UpdateState.Failed
    }
}

private enum class WizardStep {
    SelectAudio,
    ConnectEarbuds,
    CheckInCase,
    Flash,
}

private data class CaseBudsStatus(
    val leftInCase: Boolean,
    val rightInCase: Boolean,
    val leftPct: Int,
    val rightPct: Int,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val darkTheme = isSystemInDarkTheme()
            val colorScheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                }
                darkTheme -> FallbackDarkColors
                else -> FallbackLightColors
            }
            MaterialTheme(colorScheme = colorScheme) {
                FreeBudsCaseSoundApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FreeBudsCaseSoundApp() {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val prefs = remember { context.getSharedPreferences("casesound_prefs", Context.MODE_PRIVATE) }
    val previewPlayer = remember { AudioPreviewPlayer() }

    var appLang by remember {
        val saved = prefs.getString("lang", AppLang.System.code)
        mutableStateOf(AppLang.entries.firstOrNull { it.code == saved } ?: AppLang.System)
    }
    val str = remember(appLang) { stringsFor(appLang) }

    var step by remember { mutableStateOf(WizardStep.SelectAudio) }
    var demoMode by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var updateDismissed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        updateState = fetchLatestRelease()
    }

    // Audio state
    var audioHandle by remember { mutableLongStateOf(0L) }
    var fileName by remember { mutableStateOf<String?>(null) }
    var toneName by remember { mutableStateOf("CustomTone") }
    var totalDuration by remember { mutableFloatStateOf(0f) }
    var startSec by remember { mutableFloatStateOf(0f) }
    var durationSec by remember { mutableFloatStateOf(MAX_CLIP_SECS) }
    var waveform by remember { mutableStateOf(FloatArray(0)) }
    var audioError by remember { mutableStateOf<String?>(null) }

    // Bluetooth state
    var hasBtPerm by remember { mutableStateOf(hasBluetoothPermissions(context)) }
    var devices by remember { mutableStateOf<List<FreeBudsDevice>>(emptyList()) }
    var selectedIdx by remember { mutableIntStateOf(0) }

    // In-case state
    var caseStatus by remember { mutableStateOf<CaseBudsStatus?>(null) }
    var monitorError by remember { mutableStateOf<String?>(null) }

    // Flash state
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf(false) }
    var flashError by remember { mutableStateOf<String?>(null) }

    fun refreshDevices() {
        if (demoMode) {
            devices = listOf(
                FreeBudsDevice(
                    name = "HUAWEI FreeBuds Pro 5 (Demo)",
                    mac = "C0:E5:79:5B:41:A4",
                    connected = true,
                )
            )
            selectedIdx = 0
            return
        }
        hasBtPerm = hasBluetoothPermissions(context)
        if (!hasBtPerm) {
            devices = emptyList()
            return
        }
        val prevMac = devices.getOrNull(selectedIdx)?.mac
        val updated = BluetoothCaseClient.listFreeBuds(context)
        devices = updated
        selectedIdx = if (prevMac != null) {
            updated.indexOfFirst { it.mac == prevMac }.coerceAtLeast(0)
        } else {
            0
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer.stop()
            if (audioHandle != 0L) {
                CoreBridge.nativeFreeAudio(audioHandle)
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshDevices()
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        audioError = null
        val displayName = queryDisplayName(context, uri) ?: "audio.mp3"
        val ext = displayName.substringAfterLast('.', "mp3").lowercase()
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (t: Throwable) {
            audioError = "Cannot read file: ${t.message}"
            return@rememberLauncherForActivityResult
        }
        if (bytes == null || bytes.isEmpty()) {
            audioError = "Selected file is empty"
            return@rememberLauncherForActivityResult
        }

        val newHandle = CoreBridge.nativeDecodeAudio(bytes, ext)
        if (newHandle == 0L) {
            audioError = "Unsupported or corrupted audio file"
            return@rememberLauncherForActivityResult
        }
        if (audioHandle != 0L) {
            CoreBridge.nativeFreeAudio(audioHandle)
        }
        audioHandle = newHandle
        fileName = displayName
        toneName = displayName.substringBeforeLast('.')
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }
            .take(32)
            .ifBlank { "CustomTone" }
        val dur = CoreBridge.nativeGetDuration(newHandle)
        totalDuration = dur
        startSec = 0f
        durationSec = dur.coerceIn(0.1f, MAX_CLIP_SECS)
        waveform = CoreBridge.nativeGetWaveform(newHandle, 52)
        done = false
        progress = 0
        flashError = null
    }

    LaunchedEffect(step, demoMode) {
        if (step != WizardStep.ConnectEarbuds) return@LaunchedEffect
        while (isActive) {
            refreshDevices()
            delay(1500)
        }
    }

    LaunchedEffect(step, demoMode, selectedIdx, devices) {
        if (step != WizardStep.CheckInCase) return@LaunchedEffect
        if (demoMode) {
            caseStatus = CaseBudsStatus(true, true, 100, 100)
            monitorError = null
            return@LaunchedEffect
        }
        val dev = devices.getOrNull(selectedIdx) ?: return@LaunchedEffect
        caseStatus = null
        monitorError = null
        withContext(Dispatchers.IO) {
            while (isActive) {
                val conn = BluetoothCaseClient.connect(context, dev.mac)
                if (conn.isFailure) {
                    monitorError = conn.exceptionOrNull()?.message ?: str.openCaseToConnectHint
                    delay(800)
                    continue
                }
                conn.getOrNull()?.use { bridge ->
                    monitorError = null
                    while (isActive) {
                        val arr = CoreBridge.nativeCheckInCase(bridge)
                        if (arr != null && arr.size >= 4) {
                            caseStatus = CaseBudsStatus(
                                leftInCase = arr[0] == 1,
                                rightInCase = arr[1] == 1,
                                leftPct = arr[2],
                                rightPct = arr[3],
                            )
                            monitorError = null
                        } else {
                            monitorError = "Lost connection"
                            break
                        }
                        delay(450)
                    }
                }
                delay(500)
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            // Clean top bar: Title + Settings gear
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "FreeBuds CaseSound",
                        color = cs.onSurface,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = str.stepOf(step.ordinal + 1),
                            color = cs.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                        if (demoMode) {
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusBadge(text = "DEMO", color = cs.primary)
                        }
                    }
                }

                Box {
                    FilledTonalIconButton(
                        onClick = { showSettings = true },
                        enabled = !busy,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = str.settingsTitle,
                            tint = cs.onSecondaryContainer,
                        )
                    }
                    if (updateState is UpdateState.Available) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(cs.primary),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 4-segment step progress bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WizardStep.entries.forEach { s ->
                    val col = when {
                        s == step -> cs.primary
                        s.ordinal < step.ordinal -> StatusGreen
                        else -> cs.surfaceVariant
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(col),
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (slideInHorizontally(tween(220)) { it / 5 * dir } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(180)) { -it / 5 * dir } + fadeOut(tween(180)))
                    },
                    label = "wizard-step",
                ) { currentStep ->
                    when (currentStep) {
                        WizardStep.SelectAudio -> StepSelectAudio(
                            str = str,
                            fileName = fileName,
                            totalDuration = totalDuration,
                            startSec = startSec,
                            durationSec = durationSec,
                            waveform = waveform,
                            error = audioError,
                            onPickFile = {
                                filePicker.launch(
                                    arrayOf(
                                        "audio/*",
                                        "audio/mpeg",
                                        "audio/wav",
                                        "audio/ogg",
                                        "audio/flac",
                                        "audio/mp4",
                                    )
                                )
                            },
                            onRangeChange = { s, d ->
                                startSec = s
                                durationSec = d
                            },
                            onPreview = {
                                if (audioHandle != 0L) {
                                    val pcm = CoreBridge.nativeProcessClip(audioHandle, startSec, durationSec)
                                    if (pcm != null) previewPlayer.play(pcm)
                                }
                            },
                            onStop = { previewPlayer.stop() },
                        )

                        WizardStep.ConnectEarbuds -> StepConnectEarbuds(
                            str = str,
                            hasPermission = hasBtPerm || demoMode,
                            device = devices.getOrNull(selectedIdx),
                            hasMultiple = devices.size > 1,
                            onRequestPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    permLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.BLUETOOTH_CONNECT,
                                            Manifest.permission.BLUETOOTH_SCAN,
                                        )
                                    )
                                } else {
                                    permLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH))
                                }
                            },
                            onRefresh = { refreshDevices() },
                            onSwitch = {
                                if (devices.isNotEmpty()) {
                                    selectedIdx = (selectedIdx + 1) % devices.size
                                }
                            },
                        )

                        WizardStep.CheckInCase -> StepCheckInCase(
                            str = str,
                            status = caseStatus,
                            error = monitorError,
                            demoMode = demoMode,
                            onToggleDemoLeft = {
                                caseStatus = caseStatus?.let { it.copy(leftInCase = !it.leftInCase) }
                            },
                            onToggleDemoRight = {
                                caseStatus = caseStatus?.let { it.copy(rightInCase = !it.rightInCase) }
                            },
                        )

                        WizardStep.Flash -> StepFlash(
                            str = str,
                            busy = busy,
                            progress = progress,
                            done = done,
                            error = flashError,
                            onFlash = {
                                val dev = devices.getOrNull(selectedIdx) ?: return@StepFlash
                                if (audioHandle == 0L) return@StepFlash
                                val pcm = CoreBridge.nativeProcessClip(audioHandle, startSec, durationSec)
                                    ?: return@StepFlash
                                previewPlayer.stop()
                                busy = true
                                done = false
                                progress = 0
                                flashError = null
                                val isDemo = demoMode
                                val name = toneName
                                thread(isDaemon = true, name = "flash-worker") {
                                    val err: String? = if (isDemo) {
                                        for (p in 4..100 step 4) {
                                            progress = p
                                            Thread.sleep(75)
                                        }
                                        null
                                    } else {
                                        val conn = BluetoothCaseClient.connect(context, dev.mac)
                                        if (conn.isFailure) {
                                            conn.exceptionOrNull()?.message ?: "Connection failed"
                                        } else {
                                            conn.getOrNull()!!.use { bridge ->
                                                CoreBridge.nativeFlashCaseSound(
                                                    bridge,
                                                    pcm,
                                                    name,
                                                    15,
                                                    object : CoreProgressCallback {
                                                        override fun onProgress(percent: Int, message: String) {
                                                            progress = percent
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    busy = false
                                    if (err == null) {
                                        progress = 100
                                        done = true
                                    } else {
                                        progress = 0
                                        flashError = err
                                    }
                                }
                            },
                            onReset = {
                                step = WizardStep.SelectAudio
                                done = false
                                progress = 0
                                flashError = null
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Equal-width mobile bottom navigation buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (step != WizardStep.SelectAudio && !(step == WizardStep.Flash && done)) {
                    OutlinedButton(
                        onClick = {
                            step = when (step) {
                                WizardStep.ConnectEarbuds -> WizardStep.SelectAudio
                                WizardStep.CheckInCase -> WizardStep.ConnectEarbuds
                                WizardStep.Flash -> WizardStep.CheckInCase
                                WizardStep.SelectAudio -> WizardStep.SelectAudio
                            }
                        },
                        enabled = !busy,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                    ) {
                        Text(str.back, fontSize = 15.sp, maxLines = 1)
                    }
                }

                when (step) {
                    WizardStep.SelectAudio -> Button(
                        onClick = {
                            previewPlayer.stop()
                            refreshDevices()
                            step = WizardStep.ConnectEarbuds
                        },
                        enabled = audioHandle != 0L,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                    ) {
                        Text(str.next, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    WizardStep.ConnectEarbuds -> {
                        val selectedConnected = devices.getOrNull(selectedIdx)?.connected == true
                        Button(
                            onClick = { step = WizardStep.CheckInCase },
                            enabled = (selectedConnected && hasBtPerm) || demoMode,
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) {
                            Text(str.next, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }

                    WizardStep.CheckInCase -> {
                        val bothIn = caseStatus?.let { it.leftInCase && it.rightInCase } == true
                        Button(
                            onClick = {
                                done = false
                                progress = 0
                                flashError = null
                                step = WizardStep.Flash
                            },
                            enabled = bothIn,
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) {
                            Text(str.next, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }

                    WizardStep.Flash -> {}
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            FilledTonalButton(
                onClick = { showInfo = true },
                enabled = !busy,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text(
                    text = str.infoButton,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }

    if (showSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 28.dp),
            ) {
                Text(
                    text = str.settingsTitle,
                    color = cs.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Language selector
                Text(
                    text = str.languageLabel,
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        AppLang.System to str.langSystem,
                        AppLang.En to str.langEnglish,
                        AppLang.Ru to str.langRussian,
                    ).forEach { (lang, label) ->
                        FilterChip(
                            selected = appLang == lang,
                            onClick = {
                                appLang = lang
                                prefs.edit().putString("lang", lang.code).apply()
                            },
                            label = {
                                Text(
                                    label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Demo mode switch
                Surface(
                    color = cs.surfaceVariant,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                demoMode = !demoMode
                                refreshDevices()
                                if (step == WizardStep.CheckInCase) {
                                    caseStatus = if (demoMode) CaseBudsStatus(true, true, 100, 100) else null
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = str.demoModeLabel,
                                color = cs.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = str.demoModeDesc,
                                color = cs.onSurfaceVariant,
                                fontSize = 12.5.sp,
                            )
                        }
                        Switch(
                            checked = demoMode,
                            onCheckedChange = {
                                demoMode = it
                                refreshDevices()
                                if (step == WizardStep.CheckInCase) {
                                    caseStatus = if (demoMode) CaseBudsStatus(true, true, 100, 100) else null
                                }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // About + Telegram channel
                Text(
                    text = str.aboutLabel,
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = cs.surfaceVariant,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = str.aboutDesc,
                            color = cs.onSurface,
                            fontSize = 13.5.sp,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = str.supportedDevicesLabel,
                            color = cs.onSurfaceVariant,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        listOf(
                            "HUAWEI FreeBuds Pro 5",
                        ).forEach { model ->
                            Text(
                                text = "• $model",
                                color = cs.onSurface,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(str.versionLabel, color = cs.onSurfaceVariant, fontSize = 13.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("v$APP_VERSION", color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                when (val u = updateState) {
                                    UpdateState.Checking -> Text(
                                        text = str.checkingUpdates,
                                        color = cs.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                    is UpdateState.Available -> Text(
                                        text = str.updateAvailable(u.version),
                                        color = cs.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.url)))
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                    UpdateState.UpToDate -> Text(
                                        text = str.upToDate,
                                        color = StatusGreen,
                                        fontSize = 12.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                updateDismissed = false
                                                updateState = UpdateState.Checking
                                                coroutineScope.launch { updateState = fetchLatestRelease() }
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                    UpdateState.Idle, UpdateState.Failed -> Text(
                                        text = if (u is UpdateState.Failed) str.updateCheckFailed else str.checkUpdates,
                                        color = if (u is UpdateState.Failed) StatusAmber else cs.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                updateDismissed = false
                                                updateState = UpdateState.Checking
                                                coroutineScope.launch { updateState = fetchLatestRelease() }
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TG_URL)))
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(str.telegramLabel, color = cs.onSurfaceVariant, fontSize = 13.sp)
                            Text(
                                text = "@yardev_code",
                                color = cs.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showInfo) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showInfo = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = str.infoTitle,
                    color = cs.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    str.infoItems.forEach { (title, body) ->
                        Surface(
                            color = cs.surfaceVariant,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = title,
                                    color = cs.primary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = body,
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedButton(
                    onClick = { showInfo = false },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(str.back, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
    }

    val avail = updateState as? UpdateState.Available
    if (avail != null && !updateDismissed) {
        AlertDialog(
            onDismissRequest = { updateDismissed = true },
            title = {
                Text(
                    text = str.updateDialogTitle,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = str.updateDialogBody(avail.version),
                    fontSize = 15.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        updateDismissed = true
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(avail.url)))
                    },
                    shape = CircleShape,
                ) {
                    Text(str.download)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { updateDismissed = true },
                    shape = CircleShape,
                ) {
                    Text(str.later)
                }
            },
        )
    }
}

@Composable
private fun StepSelectAudio(
    str: AppStrings,
    fileName: String?,
    totalDuration: Float,
    startSec: Float,
    durationSec: Float,
    waveform: FloatArray,
    error: String?,
    onPickFile: () -> Unit,
    onRangeChange: (Float, Float) -> Unit,
    onPreview: () -> Unit,
    onStop: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = str.chooseSoundTitle,
            color = cs.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (fileName == null || totalDuration <= 0f) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable { onPickFile() },
                color = cs.surfaceVariant,
                shape = RoundedCornerShape(24.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(24.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = str.tapToChooseAudio,
                            color = cs.onSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = str.supportedFormatsHint,
                            color = cs.onSurfaceVariant,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            val endSec = (startSec + durationSec).coerceAtMost(totalDuration)
            val estKb = durationSec * 32_000f / 1024f

            Surface(
                color = cs.surfaceVariant,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = fileName,
                            color = cs.primary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = String.format("%.1f KB · %.2fs", estKb, durationSec),
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    WaveformTrimmer(
                        waveform = waveform,
                        totalDuration = totalDuration,
                        startSec = startSec,
                        durationSec = durationSec,
                        onRangeChange = onRangeChange,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = String.format("%.2fs — %.2fs", startSec, endSec),
                            color = cs.onSurface,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = str.dragHandlesHint,
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onPreview,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Text(str.preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onStop,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Text(str.stop, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onPickFile,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Text(str.change, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = error, color = cs.error, fontSize = 13.sp)
        }
    }
}

@Composable
private fun WaveformTrimmer(
    waveform: FloatArray,
    totalDuration: Float,
    startSec: Float,
    durationSec: Float,
    onRangeChange: (Float, Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val curStart by rememberUpdatedState(startSec)
    val curDur by rememberUpdatedState(durationSec)
    val curOnChange by rememberUpdatedState(onRangeChange)

    var dragKind by remember { mutableIntStateOf(0) }
    var anchorOffsetSec by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(124.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cs.background)
            .pointerInput(totalDuration) {
                val padPx = 14.dp.toPx()
                val innerW = (size.width - padPx * 2).coerceAtLeast(1f)
                fun secToX(s: Float) = padPx + (s / totalDuration).coerceIn(0f, 1f) * innerW
                fun xToSec(x: Float) = ((x - padPx) / innerW).coerceIn(0f, 1f) * totalDuration

                detectDragGestures(
                    onDragStart = { offset ->
                        val s = curStart
                        val d = curDur
                        val endSec = (s + d).coerceAtMost(totalDuration)
                        val sl = secToX(s)
                        val sr = secToX(endSec).coerceAtLeast(sl + 16f)
                        val hit = 28.dp.toPx()

                        val distL = abs(offset.x - sl)
                        val distR = abs(offset.x - sr)
                        dragKind = when {
                            distL <= hit && distL <= distR -> 1
                            distR <= hit -> 2
                            offset.x in sl..sr -> {
                                anchorOffsetSec = xToSec(offset.x) - s
                                3
                            }
                            else -> {
                                val t = xToSec(offset.x)
                                val maxS = (totalDuration - d).coerceAtLeast(0f)
                                val newS = (t - d * 0.5f).coerceIn(0f, maxS)
                                curOnChange(newS, d)
                                anchorOffsetSec = t - newS
                                3
                            }
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val s = curStart
                        val d = curDur
                        val t = xToSec(change.position.x)
                        when (dragKind) {
                            1 -> {
                                val curEnd = (s + d).coerceAtMost(totalDuration)
                                val minS = (curEnd - MAX_CLIP_SECS).coerceAtLeast(0f)
                                val maxS = (curEnd - 0.1f).coerceAtLeast(0f)
                                val newS = t.coerceIn(minS, maxS)
                                curOnChange(newS, (curEnd - newS).coerceIn(0.1f, MAX_CLIP_SECS))
                            }
                            2 -> {
                                val minE = (s + 0.1f).coerceAtMost(totalDuration)
                                val maxE = (s + MAX_CLIP_SECS).coerceAtMost(totalDuration)
                                val newE = t.coerceIn(minE, maxE)
                                curOnChange(s, (newE - s).coerceIn(0.1f, MAX_CLIP_SECS))
                            }
                            3 -> {
                                val maxS = (totalDuration - d).coerceAtLeast(0f)
                                curOnChange((t - anchorOffsetSec).coerceIn(0f, maxS), d)
                            }
                        }
                    },
                    onDragEnd = { dragKind = 0 },
                    onDragCancel = { dragKind = 0 },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padX = 14.dp.toPx()
            val padY = 16.dp.toPx()
            val innerW = (size.width - padX * 2).coerceAtLeast(1f)
            val innerH = (size.height - padY * 2).coerceAtLeast(1f)
            val endSec = (startSec + durationSec).coerceAtMost(totalDuration)
            val selLeft = padX + (startSec / totalDuration).coerceIn(0f, 1f) * innerW
            val selRight = (padX + (endSec / totalDuration).coerceIn(0f, 1f) * innerW)
                .coerceAtLeast(selLeft + 12.dp.toPx())

            if (waveform.isNotEmpty()) {
                val stride = innerW / waveform.size
                val barW = (stride * 0.56f).coerceAtLeast(2.dp.toPx())
                val midY = size.height / 2f
                val halfH = innerH * 0.44f
                waveform.forEachIndexed { idx, amp ->
                    val x = padX + idx * stride + (stride - barW) * 0.5f
                    val h = (amp * halfH).coerceAtLeast(2.dp.toPx())
                    val inSel = (x + barW * 0.5f) in selLeft..selRight
                    drawRoundRect(
                        color = if (inSel) cs.primary else cs.outline,
                        topLeft = Offset(x, midY - h),
                        size = Size(barW, h * 2f),
                        cornerRadius = CornerRadius(barW * 0.5f),
                    )
                }
            }

            val boxTop = 6.dp.toPx()
            val boxH = size.height - 12.dp.toPx()
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.14f),
                topLeft = Offset(selLeft, boxTop),
                size = Size(selRight - selLeft, boxH),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
            drawRoundRect(
                color = cs.primary,
                topLeft = Offset(selLeft, boxTop),
                size = Size(selRight - selLeft, boxH),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(width = 2.dp.toPx()),
            )

            val handleW = 8.dp.toPx()
            val handleH = 38.dp.toPx()
            listOf(selLeft, selRight).forEach { hx ->
                drawRoundRect(
                    color = cs.primary,
                    topLeft = Offset(hx - handleW / 2f, size.height / 2f - handleH / 2f),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(handleW / 2f),
                )
            }
        }
    }
}

@Composable
private fun StepConnectEarbuds(
    str: AppStrings,
    hasPermission: Boolean,
    device: FreeBudsDevice?,
    hasMultiple: Boolean,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSwitch: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = str.connectTitle,
            color = cs.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(14.dp))

        if (!hasPermission) {
            Surface(
                color = cs.surfaceVariant,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = str.btPermRequired,
                        color = StatusAmber,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = str.btPermDesc,
                        color = cs.onSurfaceVariant,
                        fontSize = 13.5.sp,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onRequestPermission,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(str.grantPerm, fontSize = 15.sp)
            }
        } else {
            if (device != null) {
                Surface(
                    color = cs.surfaceVariant,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.name,
                                color = cs.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = device.mac,
                                color = cs.onSurfaceVariant,
                                fontSize = 12.5.sp,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusBadge(
                            text = if (device.connected) str.connected else str.standby,
                            color = if (device.connected) StatusGreen else StatusAmber,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = if (device.connected) str.readyToCheckHint else str.openCaseToConnectHint,
                    color = if (device.connected) cs.onSurfaceVariant else StatusAmber,
                    fontSize = 13.5.sp,
                )
            } else {
                Surface(
                    color = cs.surfaceVariant,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = str.noFreeBudsFound,
                            color = StatusAmber,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = str.pairInSettingsHint,
                            color = cs.onSurfaceVariant,
                            fontSize = 13.5.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onRefresh,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Text(str.refresh, maxLines = 1)
                }
                if (hasMultiple) {
                    FilledTonalButton(
                        onClick = onSwitch,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text(str.switchDevice, maxLines = 1)
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                color = cs.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = str.closeOtherAppsHint,
                    color = cs.onSurfaceVariant,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun StepCheckInCase(
    str: AppStrings,
    status: CaseBudsStatus?,
    error: String?,
    demoMode: Boolean,
    onToggleDemoLeft: () -> Unit,
    onToggleDemoRight: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = str.checkCaseTitle,
            color = cs.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BudSideCard(
                str = str,
                label = "L",
                title = str.leftEarbud,
                inCase = status?.leftInCase,
                pct = status?.leftPct,
                clickable = demoMode,
                onClick = onToggleDemoLeft,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            )
            BudSideCard(
                str = str,
                label = "R",
                title = str.rightEarbud,
                inCase = status?.rightInCase,
                pct = status?.rightPct,
                clickable = demoMode,
                onClick = onToggleDemoRight,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        val (msg, col) = when {
            status != null && status.leftInCase && status.rightInCase -> {
                if (demoMode) str.bothInsideDemo to StatusGreen else str.bothInsideReady to StatusGreen
            }
            status != null && !status.leftInCase && !status.rightInCase ->
                str.putBothBack to cs.error
            status != null && !status.leftInCase ->
                str.putLeftBack to cs.error
            status != null ->
                str.putRightBack to cs.error
            error != null ->
                str.waitingForCase(error) to StatusAmber
            else ->
                str.checkingCasePrompt to StatusAmber
        }

        Text(text = msg, color = col, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BudSideCard(
    str: AppStrings,
    label: String,
    title: String,
    inCase: Boolean?,
    pct: Int?,
    clickable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val (accentCol, statusText) = when (inCase) {
        true -> StatusGreen to str.inCasePct(pct ?: 100)
        false -> cs.error to str.putBack
        null -> cs.outline to str.checking
    }

    Surface(
        modifier = modifier.then(if (clickable) Modifier.clickable { onClick() } else Modifier),
        color = cs.surfaceVariant,
        border = BorderStroke(1.5.dp, accentCol),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                color = accentCol,
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                color = cs.onSurfaceVariant,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            StatusBadge(text = statusText, color = accentCol)
        }
    }
}

@Composable
private fun StepFlash(
    str: AppStrings,
    busy: Boolean,
    progress: Int,
    done: Boolean,
    error: String?,
    onFlash: () -> Unit,
    onReset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0, 100) / 100f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "flash-progress",
    )

    val infinite = rememberInfiniteTransition(label = "pulse")
    val pulse1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "p1",
    )
    val pulse2 by infinite.animateFloat(
        initialValue = 0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "p2",
    )

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(230.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseR = 66.dp.toPx()
                val ringW = 6.dp.toPx()

                // Expanding soundwave ripples around the core ring
                if (busy || !done) {
                    val waveColor = if (error != null) cs.error else cs.primary
                    val speedScale = if (busy) 1f else 0.45f
                    listOf(pulse1 % 1f, pulse2 % 1f).forEach { p ->
                        val r = baseR + 10.dp.toPx() + p * 38.dp.toPx()
                        val alpha = (1f - p) * (if (busy) 0.35f else 0.14f) * speedScale + 0.02f
                        drawCircle(
                            color = waveColor.copy(alpha = alpha),
                            radius = r,
                            center = center,
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                } else {
                    // Soft glow when done
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(StatusGreen.copy(alpha = 0.25f), Color.Transparent),
                            center = center,
                            radius = baseR + 36.dp.toPx(),
                        ),
                        radius = baseR + 36.dp.toPx(),
                        center = center,
                    )
                }

                // Inner background disc
                drawCircle(
                    color = cs.surfaceVariant,
                    radius = baseR,
                    center = center,
                )

                // Track ring
                drawCircle(
                    color = cs.outline.copy(alpha = 0.45f),
                    radius = baseR,
                    center = center,
                    style = Stroke(width = ringW),
                )

                if (done) {
                    drawCircle(
                        color = StatusGreen,
                        radius = baseR,
                        center = center,
                        style = Stroke(width = ringW),
                    )
                    drawLine(
                        color = StatusGreen,
                        start = center + Offset(-20.dp.toPx(), 2.dp.toPx()),
                        end = center + Offset(-5.dp.toPx(), 17.dp.toPx()),
                        strokeWidth = 4.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = StatusGreen,
                        start = center + Offset(-5.dp.toPx(), 17.dp.toPx()),
                        end = center + Offset(22.dp.toPx(), -14.dp.toPx()),
                        strokeWidth = 4.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                } else {
                    if (busy && smoothProgress > 0f) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(cs.primary, cs.tertiary, cs.primary),
                                center = center,
                            ),
                            startAngle = -90f,
                            sweepAngle = smoothProgress * 360f,
                            useCenter = false,
                            topLeft = Offset(center.x - baseR, center.y - baseR),
                            size = Size(baseR * 2f, baseR * 2f),
                            style = Stroke(width = ringW, cap = StrokeCap.Round),
                        )
                    }

                    if (!busy) {
                        // Clean upload arrow when idle
                        val arrowCol = if (error != null) cs.error else cs.primary
                        val aw = 3.5.dp.toPx()
                        drawLine(
                            color = arrowCol,
                            start = center + Offset(0f, 16.dp.toPx()),
                            end = center + Offset(0f, -15.dp.toPx()),
                            strokeWidth = aw,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = arrowCol,
                            start = center + Offset(-12.dp.toPx(), -3.dp.toPx()),
                            end = center + Offset(0f, -16.dp.toPx()),
                            strokeWidth = aw,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = arrowCol,
                            start = center + Offset(12.dp.toPx(), -3.dp.toPx()),
                            end = center + Offset(0f, -16.dp.toPx()),
                            strokeWidth = aw,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            if (busy && !done) {
                Text(
                    text = "$progress%",
                    color = cs.primary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        when {
            error != null -> Text(error, color = cs.error, fontSize = 14.sp, textAlign = TextAlign.Center)
            done -> Text(
                text = str.flashDone,
                color = StatusGreen,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            busy -> Text(
                text = str.flashUploading,
                color = cs.onSurfaceVariant,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            else -> Text(
                text = str.flashReadyHint,
                color = cs.onSurfaceVariant,
                fontSize = 14.5.sp,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(modifier = Modifier.height(26.dp))

        if (done && !busy) {
            Button(
                onClick = onReset,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(str.flashAnother, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        } else if (!busy) {
            Button(
                onClick = onFlash,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(str.flashButton, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun hasBluetoothPermissions(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) ==
            PackageManager.PERMISSION_GRANTED
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return c.getString(idx)
        }
    }
    return uri.lastPathSegment
}
