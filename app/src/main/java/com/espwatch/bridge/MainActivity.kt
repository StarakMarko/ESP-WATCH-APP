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
import android.bluetooth.BluetoothDevice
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
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AlarmState(
    val time: String,
    val daysBitmask: Int,
    val enabled: Boolean
)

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
    var useMmol by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_UNITS, "mmol") == "mmol") }
    var permissionsGranted by remember { mutableStateOf(false) }

    // ── Watch settings ──
    var screenTimeout by remember { mutableFloatStateOf(prefs.getFloat("screen_timeout", 15f)) }
    var nightMode by remember { mutableStateOf(prefs.getBoolean("night_mode", false)) }
    var targetMax by remember { mutableStateOf(prefs.getFloat("target_max", 10.0f).toString()) }
    var targetMin by remember { mutableStateOf(prefs.getFloat("target_min", 3.9f).toString()) }
    val alarmStates = remember {
        val count = prefs.getInt("alarm_count", 0)
        val initialList = if (count > 0) {
            List(count) { i ->
                AlarmState(
                    prefs.getString("alarm_${i}_time", "07:30") ?: "07:30",
                    prefs.getInt("alarm_${i}_days", 62),
                    prefs.getBoolean("alarm_${i}_enabled", false)
                )
            }
        } else emptyList()
        mutableStateListOf(*initialList.toTypedArray())
    }
    var syncingSettings by remember { mutableStateOf(false) }
    var currentSyncJob by remember { mutableStateOf<Job?>(null) }
    
    // ── BLE Sync & MAC ──
    var syncStatus by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_SYNC_STATUS, "Waiting...")) }
    var watchMac by remember { mutableStateOf(prefs.getString(BleWatchService.KEY_WATCH_MAC, null)) }
    var showScannerDialog by remember { mutableStateOf(false) }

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
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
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
            syncStatus = prefs.getString(BleWatchService.KEY_SYNC_STATUS, "Waiting...")
            watchMac = prefs.getString(BleWatchService.KEY_WATCH_MAC, null)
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
                            add(Manifest.permission.BLUETOOTH_ADVERTISE)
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
                syncStatus = syncStatus ?: "Waiting...",
                watchMac = watchMac,
                isScanning = showScannerDialog,
                onScanClick = {
                    showScannerDialog = true
                },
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
                lastSyncTime = lastSyncTime,
                useMmol = useMmol,
                onToggleUnits = {
                    useMmol = !useMmol
                    val unitStr = if (useMmol) "mmol" else "mgdl"
                    prefs.edit().putString(BleWatchService.KEY_UNITS, unitStr).apply()
                    // Re-convert the stored raw BG value to update display immediately
                    val rawBg = prefs.getFloat(BleWatchService.KEY_LAST_BG_RAW, 0f)
                    if (rawBg > 0f) {
                        lastBg = if (useMmol) {
                            String.format("%.1f", rawBg / BleWatchService.MGDL_TO_MMOL)
                        } else {
                            rawBg.toInt().toString()
                        }
                    }
                },
                onTestSync = {
                    if (watchMac.isNullOrEmpty()) return@GlucoseDataCard
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val timestamp = System.currentTimeMillis() / 1000
                        val safeBg = lastBg.replace(",", ".")
                        val safeDelta = lastDelta.replace(",", ".")
                        val payload = "${safeBg},${lastDirection},${safeDelta},${timestamp}"
                        val manager = BleManager(context)
                        BleWatchService.syncGlucoseToWatch(payload, context, manager, prefs)
                    }
                }
            )

            // ── 3. Watch Settings Card ──
            WatchSettingsCard(
                screenTimeout = screenTimeout,
                onTimeoutChange = { screenTimeout = it },
                nightMode = nightMode,
                onNightModeChange = { nightMode = it },
                targetMax = targetMax,
                onTargetMaxChange = { targetMax = it },
                targetMin = targetMin,
                onTargetMinChange = { targetMin = it },
                alarmStates = alarmStates,
                onAlarmStateChange = { index, newState ->
                    alarmStates[index] = newState
                },
                onAddAlarm = {
                    if (alarmStates.size < 10) {
                        alarmStates.add(AlarmState("07:30", 127, false))
                    }
                },
                onDeleteAlarm = { index ->
                    if (index in alarmStates.indices) {
                        alarmStates.removeAt(index)
                    }
                },
                isSyncing = syncingSettings,
                onCancelSync = {
                    currentSyncJob?.cancel()
                    currentSyncJob = null
                    syncingSettings = false
                    syncStatus = "Sync cancelled"
                },
                syncStatus = syncStatus,
                onSyncSettings = {
                    if (watchMac.isNullOrEmpty()) return@WatchSettingsCard
                    
                    val maxVal = targetMax.toFloatOrNull() ?: 10.0f
                    val minVal = targetMin.toFloatOrNull() ?: 3.9f

                    val editor = prefs.edit()
                    editor.putFloat("screen_timeout", screenTimeout)
                    editor.putBoolean("night_mode", nightMode)
                    editor.putFloat("target_max", maxVal)
                    editor.putFloat("target_min", minVal)
                    editor.putInt("alarm_count", alarmStates.size)
                    alarmStates.forEachIndexed { i, state ->
                        editor.putBoolean("alarm_${i}_enabled", state.enabled)
                        editor.putString("alarm_${i}_time", state.time)
                        editor.putInt("alarm_${i}_days", state.daysBitmask)
                    }
                    editor.apply()

                    currentSyncJob = scope.launch {
                        try {
                            syncingSettings = true
                            val maxStr = String.format(Locale.US, "%.1f", maxVal)
                            val minStr = String.format(Locale.US, "%.1f", minVal)
                            
                            var configPayload = "CONF:TIMEOUT=${screenTimeout.toInt()};NIGHT=${if (nightMode) 1 else 0};MAX=${maxStr};MIN=${minStr};ALMCLEAR=1;"
                            alarmStates.forEachIndexed { i, state ->
                                val stateEnabled = if (state.enabled) 1 else 0
                                configPayload += "ALM$i=${state.time},${state.daysBitmask},${stateEnabled};"
                            }
                            
                            val timestamp = System.currentTimeMillis() / 1000
                            val timePayload = "TIME:$timestamp"
                            
                            val manager = BleManager(context)
                            val writes = listOf(
                                Pair(BleManager.SETTINGS_CHAR_UUID, timePayload),
                                Pair(BleManager.SETTINGS_CHAR_UUID, configPayload)
                            )
                            val result = manager.connectAndWriteMultiple(watchMac!!, writes)
                            
                            if (result is BleManager.BleResult.Success) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Settings synced successfully").apply()
                            } else if (result is BleManager.BleResult.Error) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Failed to sync settings: ${result.message}").apply()
                            }
                        } finally {
                            syncingSettings = false
                            currentSyncJob = null
                        }
                    }
                },
                onSyncTime = {
                    if (watchMac.isNullOrEmpty()) return@WatchSettingsCard
                    currentSyncJob = scope.launch {
                        try {
                            syncingSettings = true
                            val timestamp = System.currentTimeMillis() / 1000
                            val timePayload = "TIME:$timestamp"
                            val manager = BleManager(context)
                            val result = manager.connectAndWrite(watchMac!!, BleManager.SETTINGS_CHAR_UUID, timePayload)
                            if (result is BleManager.BleResult.Success) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Time synced successfully").apply()
                            } else if (result is BleManager.BleResult.Error) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Failed to sync time: ${result.message}").apply()
                            }
                        } finally {
                            syncingSettings = false
                            currentSyncJob = null
                        }
                    }
                }
            )

            Spacer(Modifier.height(24.dp))
        }
        
        if (showScannerDialog) {
            DeviceScannerDialog(
                onDismiss = { showScannerDialog = false },
                onDeviceSelected = { mac ->
                    prefs.edit().putString(BleWatchService.KEY_WATCH_MAC, mac).apply()
                    watchMac = mac
                    showScannerDialog = false
                    
                    // Trigger immediate sync to verify connection
                    val maxVal = targetMax.toFloatOrNull() ?: 10.0f
                    val minVal = targetMin.toFloatOrNull() ?: 3.9f
                    val editor = prefs.edit()
                    editor.putFloat("screen_timeout", screenTimeout)
                    editor.putBoolean("night_mode", nightMode)
                    editor.putFloat("target_max", maxVal)
                    editor.putFloat("target_min", minVal)
                    editor.putInt("alarm_count", alarmStates.size)
                    alarmStates.forEachIndexed { i, state ->
                        editor.putBoolean("alarm_${i}_enabled", state.enabled)
                        editor.putString("alarm_${i}_time", state.time)
                        editor.putInt("alarm_${i}_days", state.daysBitmask)
                    }
                    editor.apply()

                    currentSyncJob = scope.launch {
                        try {
                            syncingSettings = true
                            val maxStr = String.format(Locale.US, "%.1f", maxVal)
                            val minStr = String.format(Locale.US, "%.1f", minVal)
                            var configPayload = "CONF:TIMEOUT=${screenTimeout.toInt()};NIGHT=${if (nightMode) 1 else 0};MAX=${maxStr};MIN=${minStr};ALMCLEAR=1;"
                            alarmStates.forEachIndexed { i, state ->
                                val stateEnabled = if (state.enabled) 1 else 0
                                configPayload += "ALM$i=${state.time},${state.daysBitmask},${stateEnabled};"
                            }
                            
                            val timestamp = System.currentTimeMillis() / 1000
                            val timePayload = "TIME:$timestamp"
                            
                            val manager = BleManager(context)
                            val writes = listOf(
                                Pair(BleManager.SETTINGS_CHAR_UUID, timePayload),
                                Pair(BleManager.SETTINGS_CHAR_UUID, configPayload)
                            )
                            val result = manager.connectAndWriteMultiple(mac, writes)
                            
                            if (result is BleManager.BleResult.Success) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Settings synced successfully").apply()
                            } else if (result is BleManager.BleResult.Error) {
                                prefs.edit().putString(BleWatchService.KEY_SYNC_STATUS, "Failed to sync: ${result.message}").apply()
                            }
                        } finally {
                            syncingSettings = false
                            currentSyncJob = null
                        }
                    }
                }
            )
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
fun ServiceStatusCard(
    isRunning: Boolean, 
    syncStatus: String, 
    watchMac: String?,
    isScanning: Boolean,
    onScanClick: () -> Unit,
    onToggle: () -> Unit
) {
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
                            if (isRunning) {
                                Text(
                                    "Watch MAC: ${watchMac ?: "Not Paired"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (watchMac != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                                )
                                Text(
                                    "Status: $syncStatus",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (syncStatus.contains("Success"))
                                        Color(0xFF4CAF50)
                                    else if (syncStatus.contains("Failed"))
                                        MaterialTheme.colorScheme.error
                                    else
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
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
                        
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = onScanClick,
                            enabled = !isScanning,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            )
                        ) {
                            if (isScanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Scanning...", fontSize = 12.sp)
                            } else {
                                Icon(
                                    Icons.Outlined.Bluetooth,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (watchMac == null) "Pair Watch" else "Re-Pair", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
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
fun GlucoseDataCard(
    bg: String,
    direction: String,
    delta: String,
    lastSyncTime: Long,
    useMmol: Boolean,
    onToggleUnits: () -> Unit,
    onTestSync: () -> Unit
) {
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

    val unitLabel = if (useMmol) "mmol/L" else "mg/dL"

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
            // Header with unit toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                // Unit toggle button
                FilledTonalButton(
                    onClick = onToggleUnits,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.height(32.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Text(
                        unitLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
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
                        unitLabel,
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

            // Last sync time & Test Sync button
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
                        Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Last sync: $syncTimeFormatted",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FilledTonalButton(
                    onClick = onTestSync,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    modifier = Modifier.height(32.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(
                        Icons.Outlined.Send,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Test Sync",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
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
    targetMax: String,
    onTargetMaxChange: (String) -> Unit,
    targetMin: String,
    onTargetMinChange: (String) -> Unit,
    alarmStates: List<AlarmState>,
    onAlarmStateChange: (Int, AlarmState) -> Unit,
    onAddAlarm: () -> Unit,
    onDeleteAlarm: (Int) -> Unit,
    isSyncing: Boolean,
    onCancelSync: () -> Unit,
    syncStatus: String?,
    onSyncSettings: () -> Unit,
    onSyncTime: () -> Unit
) {
    val context = LocalContext.current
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
                valueRange = 5f..60f,
                steps = 54,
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

            Spacer(Modifier.height(16.dp))

            // ── Target MAX ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = targetMax,
                    onValueChange = onTargetMaxChange,
                    label = { Text("Target MAX (mmol/L)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            Spacer(Modifier.height(8.dp))
            
            // ── Target MIN ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = targetMin,
                    onValueChange = onTargetMinChange,
                    label = { Text("Target MIN (mmol/L)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            Spacer(Modifier.height(16.dp))

            // ── Multi-Alarms ──
            // ── Multi-Alarms ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Alarms",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (alarmStates.size < 10) {
                    TextButton(onClick = onAddAlarm) {
                        Text("+ Add")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            
            val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
            
            for (i in alarmStates.indices) {
                val state = alarmStates[i]
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .background(
                            MaterialTheme.colorScheme.surface,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            state.time,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (state.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable {
                                val parts = state.time.split(":")
                                val hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
                                val min = parts.getOrNull(1)?.toIntOrNull() ?: 30
                                android.app.TimePickerDialog(
                                    context,
                                    { _, hourOfDay, minute ->
                                        onAlarmStateChange(i, state.copy(time = String.format(Locale.US, "%02d:%02d", hourOfDay, minute)))
                                    },
                                    hour,
                                    min,
                                    true
                                ).show()
                            }
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onDeleteAlarm(i) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                            }
                            Switch(
                                checked = state.enabled,
                                onCheckedChange = { 
                                    onAlarmStateChange(i, state.copy(enabled = it))
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.primary,
                                    checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            )
                        }
                    }
                    
                    Spacer(Modifier.height(8.dp))
                    
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        days.forEachIndexed { dayIndex, dayName ->
                            val isSelected = (state.daysBitmask and (1 shl dayIndex)) != 0
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    val newBitmask = if (isSelected) {
                                        state.daysBitmask and (1 shl dayIndex).inv()
                                    } else {
                                        state.daysBitmask or (1 shl dayIndex)
                                    }
                                    onAlarmStateChange(i, state.copy(daysBitmask = newBitmask))
                                },
                                label = { Text(dayName, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // ── Sync Result message ──
            if (syncStatus != null) {
                Text(
                    syncStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (syncStatus.contains("Success"))
                        Color(0xFF81C784) else if (syncStatus.contains("Failed")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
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

            Spacer(Modifier.height(8.dp))

            // ── Sync Time Button ──
            Button(
                onClick = onSyncTime,
                enabled = !isSyncing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                )
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Connecting to watch…")
                } else {
                    Icon(
                        Icons.Outlined.Timer,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Sync Time to Watch")
                }
            }

            // ── Cancel Sync Button ──
            if (isSyncing) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onCancelSync,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        Icons.Outlined.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Cancel Sync")
                }
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────────────────
// Device Scanner Dialog
// ────────────────────────────────────────────────────────────────────────────────

@Composable
fun DeviceScannerDialog(
    onDismiss: () -> Unit,
    onDeviceSelected: (String) -> Unit
) {
    val context = LocalContext.current
    val devices = remember { mutableStateListOf<BluetoothDevice>() }
    val bleManager = remember { BleManager(context) }

    LaunchedEffect(Unit) {
        bleManager.startScan { device, _ ->
            // Add if not already in the list
            if (devices.none { it.address == device.address }) {
                devices.add(device)
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            bleManager.stopScan()
            onDismiss()
        },
        title = {
            Text(
                "Select ESPWatch",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary
            )
        },
        text = {
            Column {
                if (devices.isEmpty()) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            "Scanning for devices...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.height(300.dp)) {
                        items(devices) { device ->
                            @Suppress("DEPRECATION")
                            val name = device.name ?: "Unknown Device"
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        bleManager.stopScan()
                                        onDeviceSelected(device.address)
                                    }
                                    .padding(vertical = 12.dp, horizontal = 8.dp)
                            ) {
                                Text(
                                    name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    device.address,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = {
                    bleManager.stopScan()
                    onDismiss()
                }
            ) {
                Text("Cancel", color = MaterialTheme.colorScheme.primary)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        titleContentColor = MaterialTheme.colorScheme.primary,
        textContentColor = MaterialTheme.colorScheme.onSurface
    )
}
