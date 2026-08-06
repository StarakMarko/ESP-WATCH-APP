package com.espwatch.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EspWatchBridgeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen()
                }
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Theme
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun EspWatchBridgeTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Color(0xFF80CBC4),
        onPrimary = Color(0xFF003735),
        primaryContainer = Color(0xFF004F4D),
        onPrimaryContainer = Color(0xFFA0F0ED),
        secondary = Color(0xFFB0CCC9),
        onSecondary = Color(0xFF1B3533),
        secondaryContainer = Color(0xFF324B49),
        onSecondaryContainer = Color(0xFFCCE8E5),
        tertiary = Color(0xFFADCAE6),
        onTertiary = Color(0xFF153349),
        surface = Color(0xFF101918),
        onSurface = Color(0xFFDDE4E2),
        surfaceVariant = Color(0xFF1E2726),
        onSurfaceVariant = Color(0xFFBEC9C7),
        background = Color(0xFF0A1210),
        onBackground = Color(0xFFDDE4E2),
        error = Color(0xFFFFB4AB),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF899391),
    )

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}

// ────────────────────────────────────────────────────────────────────────────────
// Main Screen
// ────────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(BleWatchService.PREFS_NAME, Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()

    // ── Observable state ──
    var serviceRunning by remember {
        mutableStateOf(prefs.getBoolean(BleWatchService.KEY_SERVICE_RUNNING, false))
    }
    var lastBg by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_LAST_BG, "--") ?: "--") }
    var lastDirection by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_LAST_DIRECTION, "--") ?: "--") }
    var lastDelta by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_LAST_DELTA, "--") ?: "--") }
    var lastSyncTime by remember { mutableLongStateOf(prefs.getLong(BleWatchService.KEY_LAST_SYNC_TIME, 0L)) }
    var permissionsGranted by remember { mutableStateOf(false) }

    // ── Watch settings ──
    var screenTimeout by remember { mutableFloatStateOf(15f) }
    var nightMode by remember { mutableStateOf(false) }
    var syncingSettings by remember { mutableStateOf(false) }
    var syncResult by remember { mutableStateOf<String?>(null) }

    // ── Permission launcher ──
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionsGranted = results.values.all { it }
    }

    // ── Check and request permissions on launch ──
    LaunchedEffect(Unit) {
        val requiredPerms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val allGranted = requiredPerms.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            permissionsGranted = true
        } else {
            permissionLauncher.launch(requiredPerms.toTypedArray())
        }
    }

    // ── Poll SharedPreferences for service updates (every 2s) ──
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            serviceRunning = prefs.getBoolean(BleWatchService.KEY_SERVICE_RUNNING, false)
            lastBg = prefs.getString(BleWatchService.KEY_LAST_BG, "--") ?: "--"
            lastDirection = prefs.getString(BleWatchService.KEY_LAST_DIRECTION, "--") ?: "--"
            lastDelta = prefs.getString(BleWatchService.KEY_LAST_DELTA, "--") ?: "--"
            lastSyncTime = prefs.getLong(BleWatchService.KEY_LAST_SYNC_TIME, 0L)
        }
    }

    // ── UI ──
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.Watch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "ESP Watch Bridge",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(4.dp))

            // ── Permissions Warning ──
            if (!permissionsGranted) {
                PermissionsWarningCard {
                    val perms = buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            add(Manifest.permission.BLUETOOTH_SCAN)
                            add(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    permissionLauncher.launch(perms.toTypedArray())
                }
            }

            // ── 1. Service Status Card ──
            ServiceStatusCard(
                isRunning = serviceRunning,
                onToggle = {
                    val serviceIntent = Intent(context, BleWatchService::class.java)
                    if (serviceRunning) {
                        context.stopService(serviceIntent)
                        serviceRunning = false
                    } else {
                        ContextCompat.startForegroundService(context, serviceIntent)
                        serviceRunning = true
                    }
                }
            )

            // ── 2. Glucose Data Card ──
            GlucoseDataCard(
                bg = lastBg,
                direction = lastDirection,
                delta = lastDelta,
                lastSyncTime = lastSyncTime
            )

            // ── 3. Watch Settings Card ──
            WatchSettingsCard(
                screenTimeout = screenTimeout,
                onTimeoutChange = { screenTimeout = it },
                nightMode = nightMode,
                onNightModeChange = { nightMode = it },
                isSyncing = syncingSettings,
                syncResult = syncResult,
                onSyncSettings = {
                    scope.launch {
                        syncingSettings = true
                        syncResult = null
                        val configPayload = "CONF:TIMEOUT=${screenTimeout.toInt()};NIGHT=${if (nightMode) 1 else 0}"
                        val bleManager = BleManager(context)
                        val result = bleManager.writeToCharacteristic(
                            BleManager.CONFIG_CHAR_UUID,
                            configPayload
                        )
                        syncResult = when (result) {
                            is BleManager.BleResult.Success -> "✓ Settings synced!"
                            is BleManager.BleResult.Error -> "✗ ${result.message}"
                        }
                        syncingSettings = false
                    }
                }
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Permissions Warning Card
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun PermissionsWarningCard(onRequestPermissions: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.Outlined.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Permissions Required",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    "Bluetooth and notification permissions are needed for the app to work.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                )
            }
            FilledTonalButton(onClick = onRequestPermissions) {
                Text("Grant")
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Service Status Card
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun ServiceStatusCard(isRunning: Boolean, onToggle: () -> Unit) {
    val gradientColors = if (isRunning) {
        listOf(Color(0xFF004D40).copy(alpha = 0.4f), Color(0xFF00695C).copy(alpha = 0.15f))
    } else {
        listOf(Color(0xFF37474F).copy(alpha = 0.3f), Color(0xFF455A64).copy(alpha = 0.1f))
    }

    // Pulsing animation for the "running" dot
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    val dotColor by animateColorAsState(
        targetValue = if (isRunning) Color(0xFF4CAF50) else Color(0xFF757575),
        label = "dotColor"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.horizontalGradient(gradientColors),
                    shape = RoundedCornerShape(20.dp)
                )
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Animated status dot
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .alpha(if (isRunning) pulseAlpha else 1f)
                                .background(dotColor, CircleShape)
                        )
                        Column {
                            Text(
                                "Background Service",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                if (isRunning) "Running — listening for xDrip+" else "Stopped",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isRunning) Color(0xFF81C784)
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = onToggle,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (isRunning)
                                MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                            else
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                        )
                    ) {
                        Icon(
                            if (isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (isRunning) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isRunning) "Stop" else "Start",
                            color = if (isRunning) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Glucose Data Card
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun GlucoseDataCard(bg: String, direction: String, delta: String, lastSyncTime: Long) {
    val directionArrow = when (direction) {
        "DoubleUp" -> "⇈"
        "SingleUp" -> "↑"
        "FortyFiveUp" -> "↗"
        "Flat" -> "→"
        "FortyFiveDown" -> "↘"
        "SingleDown" -> "↓"
        "DoubleDown" -> "⇊"
        else -> "?"
    }

    val syncTimeFormatted = if (lastSyncTime > 0) {
        SimpleDateFormat("HH:mm:ss, MMM dd", Locale.getDefault()).format(Date(lastSyncTime))
    } else {
        "Never synced"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Bluetooth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Last Glucose Data",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(20.dp))

            // BG / Direction / Delta in a row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // BG Value
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        bg,
                        fontSize = 48.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "mg/dL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Direction arrow
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        directionArrow,
                        fontSize = 40.sp,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        direction,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Delta
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        delta,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        "delta",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            Spacer(Modifier.height(12.dp))

            // Last sync time
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Last watch sync: $syncTimeFormatted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Watch Settings Card
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun WatchSettingsCard(
    screenTimeout: Float,
    onTimeoutChange: (Float) -> Unit,
    nightMode: Boolean,
    onNightModeChange: (Boolean) -> Unit,
    isSyncing: Boolean,
    syncResult: String?,
    onSyncSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Watch,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Watch Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(20.dp))

            // ── Screen Timeout ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.Timer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "Screen Timeout",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${screenTimeout.toInt()}s",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Slider(
                value = screenTimeout,
                onValueChange = onTimeoutChange,
                valueRange = 5f..30f,
                steps = 24,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                )
            )

            Spacer(Modifier.height(8.dp))

            // ── Night Mode ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.DarkMode,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            "Night Mode",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "Invert display colors",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = nightMode,
                    onCheckedChange = onNightModeChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.primary,
                        checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                        uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            }

            Spacer(Modifier.height(20.dp))

            // ── Sync Result message ──
            if (syncResult != null) {
                Text(
                    syncResult,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (syncResult.startsWith("✓"))
                        Color(0xFF81C784) else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            // ── Sync Button ──
            Button(
                onClick = onSyncSettings,
                enabled = !isSyncing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                )
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Connecting to watch…")
                } else {
                    Icon(
                        Icons.Outlined.BluetoothConnected,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Sync Settings to Watch")
                }
            }
        }
    }
}
