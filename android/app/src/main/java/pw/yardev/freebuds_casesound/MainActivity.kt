package pw.yardev.freebuds_casesound

import android.Manifest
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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
import kotlin.math.abs

private val M3Surface = Color(0xFF141218)
private val M3SurfaceContainer = Color(0xFF211F26)
private val M3SurfaceHigh = Color(0xFF2B2930)
private val M3SecondaryContainer = Color(0xFF4A4458)
private val M3OnSecondaryContainer = Color(0xFFE8DEF8)
private val M3Primary = Color(0xFFD0BCFF)
private val M3OnPrimary = Color(0xFF381E72)
private val M3OnSurface = Color(0xFFE6E0E9)
private val M3OnSurfaceVariant = Color(0xFFCAC4D0)
private val M3Outline = Color(0xFF49454F)
private val M3Green = Color(0xFF81D4A8)
private val M3Amber = Color(0xFFF5C56C)
private val M3Red = Color(0xFFF2B8B5)

private const val MAX_CLIP_SECS = 6.0f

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
            MaterialTheme {
                FreeBudsCaseSoundApp()
            }
        }
    }
}

@Composable
private fun FreeBudsCaseSoundApp() {
    val context = LocalContext.current
    val previewPlayer = remember { AudioPreviewPlayer() }

    var step by remember { mutableStateOf(WizardStep.SelectAudio) }
    var demoMode by remember { mutableStateOf(false) }

    // Audio state
    var audioHandle by remember { mutableLongStateOf(0L) }
    var fileName by remember { mutableStateOf<String?>(null) }
    var toneName by remember { mutableStateOf("CustomTone") }
    var totalDuration by remember { mutableFloatStateOf(0f) }
    var startSec by remember { mutableFloatStateOf(0f) }
    var durationSec by remember { mutableFloatStateOf(MAX_CLIP_SECS) }
    var waveform by remember { mutableStateOf(FloatArray(0)) }
    var audioError by remember { mutableStateOf<String?>(null) }

    // Bluetooth & device state
    var hasBtPerm by remember {
        mutableStateOf(hasBluetoothPermissions(context))
    }
    var devices by remember { mutableStateOf<List<FreeBudsDevice>>(emptyList()) }
    var selectedIdx by remember { mutableIntStateOf(0) }

    // In-case check state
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
        devices = BluetoothCaseClient.listFreeBuds(context)
        selectedIdx = 0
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
        waveform = CoreBridge.nativeGetWaveform(newHandle, 56)
        done = false
        progress = 0
        flashError = null
    }

    // Real-time in-case monitor while on CheckInCase step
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
                    monitorError = conn.exceptionOrNull()?.message ?: "Open case to connect"
                    delay(1000)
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
                            monitorError = "Lost connection to case"
                            break
                        }
                        delay(700)
                    }
                }
                delay(700)
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = M3Surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            // Top bar: Title + DEMO pill + 4 step dots
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "FreeBuds CaseSound",
                    color = M3OnSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (demoMode) M3Primary else M3SurfaceHigh)
                        .clickable(enabled = !busy) {
                            demoMode = !demoMode
                            refreshDevices()
                            if (step == WizardStep.CheckInCase) {
                                caseStatus = if (demoMode) CaseBudsStatus(true, true, 100, 100) else null
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "DEMO",
                        color = if (demoMode) M3OnPrimary else M3OnSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WizardStep.entries.forEach { s ->
                        val active = s == step
                        val passed = s.ordinal < step.ordinal
                        val color = when {
                            active -> M3Primary
                            passed -> M3Green
                            else -> M3SurfaceHigh
                        }
                        Box(
                            modifier = Modifier
                                .height(8.dp)
                                .width(if (active) 22.dp else 8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(color),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Main single-step card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                color = M3SurfaceContainer,
                shape = RoundedCornerShape(24.dp),
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (slideInHorizontally(tween(220)) { it / 6 * dir } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(180)) { -it / 6 * dir } + fadeOut(tween(180)))
                    },
                    label = "wizard-step",
                ) { currentStep ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                    ) {
                        when (currentStep) {
                            WizardStep.SelectAudio -> StepSelectAudio(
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
                                            for (p in 5..100 step 5) {
                                                progress = p
                                                Thread.sleep(90)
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
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom navigation bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step != WizardStep.SelectAudio) {
                    M3PillButton(
                        text = "Back",
                        primary = false,
                        enabled = !busy,
                        onClick = {
                            step = when (step) {
                                WizardStep.ConnectEarbuds -> WizardStep.SelectAudio
                                WizardStep.CheckInCase -> WizardStep.ConnectEarbuds
                                WizardStep.Flash -> WizardStep.CheckInCase
                                WizardStep.SelectAudio -> WizardStep.SelectAudio
                            }
                        },
                    )
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                when (step) {
                    WizardStep.SelectAudio -> M3PillButton(
                        text = "Next",
                        primary = true,
                        enabled = audioHandle != 0L,
                        onClick = {
                            previewPlayer.stop()
                            refreshDevices()
                            step = WizardStep.ConnectEarbuds
                        },
                    )

                    WizardStep.ConnectEarbuds -> M3PillButton(
                        text = "Next",
                        primary = true,
                        enabled = devices.isNotEmpty() && (hasBtPerm || demoMode),
                        onClick = {
                            step = WizardStep.CheckInCase
                        },
                    )

                    WizardStep.CheckInCase -> {
                        val bothIn = caseStatus?.let { it.leftInCase && it.rightInCase } == true
                        M3PillButton(
                            text = "Next",
                            primary = true,
                            enabled = bothIn,
                            onClick = {
                                done = false
                                progress = 0
                                flashError = null
                                step = WizardStep.Flash
                            },
                        )
                    }

                    WizardStep.Flash -> {}
                }
            }
        }
    }
}

@Composable
private fun StepSelectAudio(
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
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Choose your sound",
            color = M3OnSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(14.dp))

        if (fileName == null || totalDuration <= 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(M3Surface)
                    .clickable { onPickFile() },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Tap to choose audio file",
                        color = M3OnSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "MP3, WAV, OGG, FLAC, M4A (up to 6s)",
                        color = M3OnSurfaceVariant,
                        fontSize = 12.5.sp,
                    )
                }
            }
        } else {
            val endSec = (startSec + durationSec).coerceAtMost(totalDuration)
            val estKb = durationSec * 32_000f / 1024f

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = fileName,
                    color = M3Primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = String.format("%.1f / 187.5 KB  |  %.2fs", estKb, durationSec),
                    color = M3OnSurfaceVariant,
                    fontSize = 12.sp,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            WaveformTrimmer(
                waveform = waveform,
                totalDuration = totalDuration,
                startSec = startSec,
                durationSec = durationSec,
                onRangeChange = onRangeChange,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = String.format("%.2fs  -  %.2fs", startSec, endSec),
                    color = M3OnSurface,
                    fontSize = 13.sp,
                )
                Text(
                    text = "Drag handles to trim",
                    color = M3OnSurfaceVariant,
                    fontSize = 12.sp,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                M3PillButton("Preview", primary = false, enabled = true, onClick = onPreview)
                M3PillButton("Stop", primary = false, enabled = true, onClick = onStop)
                M3PillButton("Change file", primary = false, enabled = true, onClick = onPickFile)
            }
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = error, color = M3Red, fontSize = 12.5.sp)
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
    var dragKind by remember { mutableIntStateOf(0) } // 1=left, 2=right, 3=move
    var anchorOffsetSec by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(M3Surface)
            .pointerInput(totalDuration, startSec, durationSec) {
                val padPx = 12.dp.toPx()
                val innerW = (size.width - padPx * 2).coerceAtLeast(1f)
                fun secToX(s: Float) = padPx + (s / totalDuration).coerceIn(0f, 1f) * innerW
                fun xToSec(x: Float) = ((x - padPx) / innerW).coerceIn(0f, 1f) * totalDuration

                detectDragGestures(
                    onDragStart = { offset ->
                        val endSec = (startSec + durationSec).coerceAtMost(totalDuration)
                        val sl = secToX(startSec)
                        val sr = secToX(endSec).coerceAtLeast(sl + 12f)
                        val hit = 26.dp.toPx()
                        dragKind = when {
                            abs(offset.x - sl) <= hit -> 1
                            abs(offset.x - sr) <= hit -> 2
                            offset.x in sl..sr -> {
                                anchorOffsetSec = xToSec(offset.x) - startSec
                                3
                            }
                            else -> {
                                val t = xToSec(offset.x)
                                val maxS = (totalDuration - durationSec).coerceAtLeast(0f)
                                val newS = (t - durationSec * 0.5f).coerceIn(0f, maxS)
                                onRangeChange(newS, durationSec)
                                anchorOffsetSec = t - newS
                                3
                            }
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val t = xToSec(change.position.x)
                        when (dragKind) {
                            1 -> {
                                val curEnd = (startSec + durationSec).coerceAtMost(totalDuration)
                                val minS = (curEnd - MAX_CLIP_SECS).coerceAtLeast(0f)
                                val maxS = (curEnd - 0.1f).coerceAtLeast(0f)
                                val newS = t.coerceIn(minS, maxS)
                                onRangeChange(newS, (curEnd - newS).coerceIn(0.1f, MAX_CLIP_SECS))
                            }
                            2 -> {
                                val minE = (startSec + 0.1f).coerceAtMost(totalDuration)
                                val maxE = (startSec + MAX_CLIP_SECS).coerceAtMost(totalDuration)
                                val newE = t.coerceIn(minE, maxE)
                                onRangeChange(startSec, (newE - startSec).coerceIn(0.1f, MAX_CLIP_SECS))
                            }
                            3 -> {
                                val maxS = (totalDuration - durationSec).coerceAtLeast(0f)
                                onRangeChange((t - anchorOffsetSec).coerceIn(0f, maxS), durationSec)
                            }
                        }
                    },
                    onDragEnd = { dragKind = 0 },
                    onDragCancel = { dragKind = 0 },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padX = 12.dp.toPx()
            val padY = 14.dp.toPx()
            val innerW = (size.width - padX * 2).coerceAtLeast(1f)
            val innerH = (size.height - padY * 2).coerceAtLeast(1f)
            val endSec = (startSec + durationSec).coerceAtMost(totalDuration)
            val selLeft = padX + (startSec / totalDuration).coerceIn(0f, 1f) * innerW
            val selRight = (padX + (endSec / totalDuration).coerceIn(0f, 1f) * innerW)
                .coerceAtLeast(selLeft + 10.dp.toPx())

            if (waveform.isNotEmpty()) {
                val stride = innerW / waveform.size
                val barW = (stride * 0.58f).coerceAtLeast(2.dp.toPx())
                val midY = size.height / 2f
                val halfH = innerH * 0.44f
                waveform.forEachIndexed { idx, amp ->
                    val x = padX + idx * stride + (stride - barW) * 0.5f
                    val h = (amp * halfH).coerceAtLeast(2.dp.toPx())
                    val inSel = (x + barW * 0.5f) in selLeft..selRight
                    drawRoundRect(
                        color = if (inSel) M3Primary else M3Outline,
                        topLeft = Offset(x, midY - h),
                        size = Size(barW, h * 2f),
                        cornerRadius = CornerRadius(barW * 0.5f),
                    )
                }
            }

            val boxTop = 6.dp.toPx()
            val boxH = size.height - 12.dp.toPx()
            drawRoundRect(
                color = M3Primary.copy(alpha = 0.12f),
                topLeft = Offset(selLeft, boxTop),
                size = Size(selRight - selLeft, boxH),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
            drawRoundRect(
                color = M3Primary,
                topLeft = Offset(selLeft, boxTop),
                size = Size(selRight - selLeft, boxH),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(width = 2.dp.toPx()),
            )

            val handleW = 8.dp.toPx()
            val handleH = 38.dp.toPx()
            listOf(selLeft, selRight).forEach { hx ->
                drawRoundRect(
                    color = M3Primary,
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
    hasPermission: Boolean,
    device: FreeBudsDevice?,
    hasMultiple: Boolean,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSwitch: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Connect your earbuds",
            color = M3OnSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(16.dp))

        if (!hasPermission) {
            Surface(
                color = M3Surface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Bluetooth permission required",
                        color = M3Amber,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Grant Bluetooth access so the app can find and flash your FreeBuds.",
                        color = M3OnSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            M3PillButton("Grant permission", primary = true, enabled = true, onClick = onRequestPermission)
        } else {
            if (device != null) {
                Surface(
                    color = M3Surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.name,
                                color = M3OnSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = device.mac,
                                color = M3OnSurfaceVariant,
                                fontSize = 12.5.sp,
                            )
                        }
                        M3Badge(
                            text = if (device.connected) "Connected" else "Standby",
                            bg = if (device.connected) Color(0xFF1C3E2E) else Color(0xFF42341A),
                            fg = if (device.connected) M3Green else M3Amber,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = if (device.connected) {
                        "Ready. Tap Next to verify earbuds are in the case."
                    } else {
                        "Open the charging case with both earbuds inside, then tap Refresh."
                    },
                    color = if (device.connected) M3OnSurfaceVariant else M3Amber,
                    fontSize = 13.sp,
                )
            } else {
                Surface(
                    color = M3Surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "No FreeBuds found",
                            color = M3Amber,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Pair your FreeBuds in Android Bluetooth settings, then tap Refresh.",
                            color = M3OnSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                M3PillButton("Refresh", primary = false, enabled = true, onClick = onRefresh)
                if (hasMultiple) {
                    M3PillButton("Switch device", primary = false, enabled = true, onClick = onSwitch)
                }
            }
        }
    }
}

@Composable
private fun StepCheckInCase(
    status: CaseBudsStatus?,
    error: String?,
    demoMode: Boolean,
    onToggleDemoLeft: () -> Unit,
    onToggleDemoRight: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Place both earbuds in case",
            color = M3OnSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BudSideCard(
                label = "L",
                title = "Left Earbud",
                inCase = status?.leftInCase,
                pct = status?.leftPct,
                clickable = demoMode,
                onClick = onToggleDemoLeft,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            )
            BudSideCard(
                label = "R",
                title = "Right Earbud",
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
                if (demoMode) {
                    "Both earbuds are inside. (Tap L or R card to test)" to M3Green
                } else {
                    "Both earbuds are inside the open case. Tap Next to flash!" to M3Green
                }
            }
            status != null && !status.leftInCase && !status.rightInCase ->
                "Put both earbuds back into the open case!" to M3Red
            status != null && !status.leftInCase ->
                "Left earbud removed — put it back into the case!" to M3Red
            status != null ->
                "Right earbud removed — put it back into the case!" to M3Red
            error != null ->
                "Waiting for case... ($error)" to M3Amber
            else ->
                "Checking if both earbuds are inside the open case..." to M3Amber
        }

        Text(text = msg, color = col, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BudSideCard(
    label: String,
    title: String,
    inCase: Boolean?,
    pct: Int?,
    clickable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (bg, borderCol, badgeBg, badgeFg, statusText) = when (inCase) {
        true -> listOf(
            Color(0xFF16241E),
            M3Green,
            Color(0xFF1C3E2E),
            M3Green,
            "In case (${pct ?: 100}%)",
        )
        false -> listOf(
            Color(0xFF2C181C),
            M3Red,
            Color(0xFF4A2226),
            M3Red,
            "Put back in case!",
        )
        null -> listOf(
            M3Surface,
            M3Outline,
            M3SurfaceHigh,
            M3OnSurfaceVariant,
            "Checking...",
        )
    }

    Surface(
        modifier = modifier.then(if (clickable) Modifier.clickable { onClick() } else Modifier),
        color = bg as Color,
        border = BorderStroke(1.5.dp, borderCol as Color),
        shape = RoundedCornerShape(20.dp),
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
                color = borderCol,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                color = M3OnSurfaceVariant,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            M3Badge(
                text = statusText as String,
                bg = badgeBg as Color,
                fg = badgeFg as Color,
            )
        }
    }
}

@Composable
private fun StepFlash(
    busy: Boolean,
    progress: Int,
    done: Boolean,
    error: String?,
    onFlash: () -> Unit,
    onReset: () -> Unit,
) {
    val infinite = rememberInfiniteTransition(label = "upload-arrow")
    val arrowPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(modifier = Modifier.size(110.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = 44.dp.toPx()
            val strokeW = 4.dp.toPx()

            drawCircle(
                color = M3SurfaceHigh,
                radius = radius,
                center = center,
                style = Stroke(width = strokeW),
            )

            if (done) {
                drawCircle(
                    color = M3Green,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeW),
                )
                drawLine(
                    color = M3Green,
                    start = center + Offset(-14.dp.toPx(), 2.dp.toPx()),
                    end = center + Offset(-4.dp.toPx(), 12.dp.toPx()),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = M3Green,
                    start = center + Offset(-4.dp.toPx(), 12.dp.toPx()),
                    end = center + Offset(15.dp.toPx(), -9.dp.toPx()),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            } else {
                if (busy && progress > 0) {
                    drawArc(
                        color = M3Primary,
                        startAngle = -90f,
                        sweepAngle = (progress.coerceIn(0, 100) / 100f) * 360f,
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                    )
                }

                val offsetY = if (busy) 6.dp.toPx() - arrowPhase * 14.dp.toPx() else 0f
                val ac = center + Offset(0f, offsetY)
                val arrowCol = if (error != null) M3Red else M3Primary
                val arrowW = 2.8.dp.toPx()
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(0f, 13.dp.toPx()),
                    end = ac + Offset(0f, -12.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(-10.dp.toPx(), -2.dp.toPx()),
                    end = ac + Offset(0f, -13.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(10.dp.toPx(), -2.dp.toPx()),
                    end = ac + Offset(0f, -13.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        when {
            error != null -> Text(error, color = M3Red, fontSize = 13.5.sp)
            done -> Text(
                "Done! Close & open the case to hear it",
                color = M3Green,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            busy -> Text(
                "$progress%",
                color = M3Primary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
            else -> Text(
                "Ready to flash",
                color = M3OnSurfaceVariant,
                fontSize = 14.sp,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        if (done && !busy) {
            M3PillButton("Flash another", primary = true, enabled = true, onClick = onReset)
        } else if (!busy) {
            M3PillButton("Flash", primary = true, enabled = true, onClick = onFlash)
        }
    }
}

@Composable
private fun M3PillButton(
    text: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> M3SurfaceHigh
        primary -> M3Primary
        else -> M3SecondaryContainer
    }
    val fg = when {
        !enabled -> M3Outline
        primary -> M3OnPrimary
        else -> M3OnSecondaryContainer
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = bg,
            contentColor = fg,
            disabledContainerColor = M3SurfaceHigh,
            disabledContentColor = M3Outline,
        ),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun M3Badge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text = text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun hasBluetoothPermissions(context: android.content.Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) ==
            PackageManager.PERMISSION_GRANTED
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return c.getString(idx)
        }
    }
    return uri.lastPathSegment
}
