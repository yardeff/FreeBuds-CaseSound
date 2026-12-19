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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextAlign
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

@Composable
private fun FreeBudsCaseSoundApp() {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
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
        waveform = CoreBridge.nativeGetWaveform(newHandle, 52)
        done = false
        progress = 0
        flashError = null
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
        color = cs.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            // Clean mobile top bar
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
                    Text(
                        text = "Step ${step.ordinal + 1} of 4",
                        color = cs.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }

                FilterChip(
                    selected = demoMode,
                    enabled = !busy,
                    onClick = {
                        demoMode = !demoMode
                        refreshDevices()
                        if (step == WizardStep.CheckInCase) {
                            caseStatus = if (demoMode) CaseBudsStatus(true, true, 100, 100) else null
                        }
                    },
                    label = { Text("Demo", fontSize = 12.sp) },
                )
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

            // Main step content directly on native layout (no cramped desktop frame)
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

            Spacer(modifier = Modifier.height(16.dp))

            // Equal-width mobile bottom navigation buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (step != WizardStep.SelectAudio) {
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
                        Text("Back", fontSize = 15.sp, maxLines = 1)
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
                        Text("Next", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    WizardStep.ConnectEarbuds -> Button(
                        onClick = { step = WizardStep.CheckInCase },
                        enabled = devices.isNotEmpty() && (hasBtPerm || demoMode),
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                    ) {
                        Text("Next", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                            Text("Next", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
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
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Choose your sound",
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
                            text = "Tap to choose audio file",
                            color = cs.onSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "MP3, WAV, OGG, FLAC, M4A (up to 6s)",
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
                            text = "Drag handles to trim",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Equal-width action buttons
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
                    Text("Preview", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onStop,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Text("Stop", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onPickFile,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Text("Change", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    // Keep latest values via rememberUpdatedState so pointerInput never restarts mid-drag!
    val curStart by rememberUpdatedState(startSec)
    val curDur by rememberUpdatedState(durationSec)
    val curOnChange by rememberUpdatedState(onRangeChange)

    var dragKind by remember { mutableIntStateOf(0) } // 1=left, 2=right, 3=move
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
            text = "Connect your earbuds",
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
                        text = "Bluetooth permission required",
                        color = StatusAmber,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Grant Bluetooth access so the app can find and flash your FreeBuds.",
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
                Text("Grant permission", fontSize = 15.sp)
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
                            text = if (device.connected) "Connected" else "Standby",
                            color = if (device.connected) StatusGreen else StatusAmber,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = if (device.connected) {
                        "Ready. Tap Next to verify earbuds are in the case."
                    } else {
                        "Open the charging case with both earbuds inside, then tap Refresh."
                    },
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
                            text = "No FreeBuds found",
                            color = StatusAmber,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Pair your FreeBuds in Android Bluetooth settings, then tap Refresh.",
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
                    Text("Refresh", maxLines = 1)
                }
                if (hasMultiple) {
                    FilledTonalButton(
                        onClick = onSwitch,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text("Switch device", maxLines = 1)
                    }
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
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Place both earbuds in case",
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
                    "Both earbuds are inside. (Tap L or R card to test)" to StatusGreen
                } else {
                    "Both earbuds are inside the open case. Tap Next to flash!" to StatusGreen
                }
            }
            status != null && !status.leftInCase && !status.rightInCase ->
                "Put both earbuds back into the open case!" to cs.error
            status != null && !status.leftInCase ->
                "Left earbud removed — put it back into the case!" to cs.error
            status != null ->
                "Right earbud removed — put it back into the case!" to cs.error
            error != null ->
                "Waiting for case... ($error)" to StatusAmber
            else ->
                "Checking if both earbuds are inside the open case..." to StatusAmber
        }

        Text(text = msg, color = col, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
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
    val cs = MaterialTheme.colorScheme
    val (accentCol, statusText) = when (inCase) {
        true -> StatusGreen to "In case (${pct ?: 100}%)"
        false -> cs.error to "Put back!"
        null -> cs.outline to "Checking..."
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
    busy: Boolean,
    progress: Int,
    done: Boolean,
    error: String?,
    onFlash: () -> Unit,
    onReset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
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
        Canvas(modifier = Modifier.size(120.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = 48.dp.toPx()
            val strokeW = 4.5.dp.toPx()

            drawCircle(
                color = cs.surfaceVariant,
                radius = radius,
                center = center,
                style = Stroke(width = strokeW),
            )

            if (done) {
                drawCircle(
                    color = StatusGreen,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeW),
                )
                drawLine(
                    color = StatusGreen,
                    start = center + Offset(-14.dp.toPx(), 2.dp.toPx()),
                    end = center + Offset(-4.dp.toPx(), 12.dp.toPx()),
                    strokeWidth = 3.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = StatusGreen,
                    start = center + Offset(-4.dp.toPx(), 12.dp.toPx()),
                    end = center + Offset(15.dp.toPx(), -9.dp.toPx()),
                    strokeWidth = 3.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            } else {
                if (busy && progress > 0) {
                    drawArc(
                        color = cs.primary,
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
                val arrowCol = if (error != null) cs.error else cs.primary
                val arrowW = 3.dp.toPx()
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(0f, 14.dp.toPx()),
                    end = ac + Offset(0f, -13.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(-10.dp.toPx(), -2.dp.toPx()),
                    end = ac + Offset(0f, -14.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = arrowCol,
                    start = ac + Offset(10.dp.toPx(), -2.dp.toPx()),
                    end = ac + Offset(0f, -14.dp.toPx()),
                    strokeWidth = arrowW,
                    cap = StrokeCap.Round,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when {
            error != null -> Text(error, color = cs.error, fontSize = 13.5.sp, textAlign = TextAlign.Center)
            done -> Text(
                "Done! Close & open the case to hear it",
                color = StatusGreen,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            busy -> Text(
                "$progress%",
                color = cs.primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            else -> Text(
                "Ready to flash",
                color = cs.onSurfaceVariant,
                fontSize = 14.5.sp,
            )
        }

        Spacer(modifier = Modifier.height(22.dp))

        if (done && !busy) {
            Button(
                onClick = onReset,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth(0.65f)
                    .height(48.dp),
            ) {
                Text("Flash another", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        } else if (!busy) {
            Button(
                onClick = onFlash,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth(0.65f)
                    .height(48.dp),
            ) {
                Text("Flash", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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
