package com.espwatch.bridge

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Foreground Service that acts as the bridge between xDrip+ and the ESP32 watch.
 *
 * Lifecycle:
 * 1. Started via [Context.startForegroundService] from the UI
 * 2. Immediately calls [startForeground] with a persistent notification
 * 3. Registers a [BroadcastReceiver] for `com.eveningoutpost.dexdrip.BgEstimate`
 * 4. On each BG reading from xDrip+:
 *    a. Extracts glucose data from the intent extras
 *    b. Fetches 5-day weather forecast from Open-Meteo
 *    c. Constructs a CSV payload string
 *    d. Writes the CSV to the ESP32 watch via BLE
 * 5. Saves last data + sync timestamp to SharedPreferences for UI display
 */
class BleWatchService : Service() {

    companion object {
        const val NOTIFICATION_ID = 101
        const val XDRIP_ACTION = "com.eveningoutpost.dexdrip.BgEstimate"

        const val PREFS_NAME = "esp_watch_prefs"
        const val KEY_SERVICE_RUNNING = "service_running"
        const val KEY_LAST_BG = "last_bg"
        const val KEY_LAST_BG_RAW = "last_bg_raw"
        const val KEY_LAST_DIRECTION = "last_direction"
        const val KEY_LAST_DELTA = "last_delta"
        const val KEY_LAST_SYNC_TIME = "last_sync_time"
        const val KEY_UNITS = "units"
        const val KEY_WATCH_MAC = "watch_mac"
        const val KEY_SYNC_STATUS = "sync_status" // "Syncing", "Success", "Failed"

        const val MGDL_TO_MMOL = 18.0182
        private const val TAG = "BleWatchService"

        fun mapDirection(dir: String?): String {
            if (dir == null) return "Flat"
            val d = dir.lowercase()
            return when {
                d.contains("fortyfiveup") || d.contains("45up") || d.contains("up45") -> "FortyFiveUp"
                d.contains("fortyfivedown") || d.contains("45down") || d.contains("down45") -> "FortyFiveDown"
                d.contains("doubleup") || d == "upup" -> "DoubleUp"
                d.contains("doubledown") || d == "downdown" -> "DoubleDown"
                d.contains("singleup") || d == "up" -> "SingleUp"
                d.contains("singledown") || d == "down" -> "SingleDown"
                d.contains("flat") -> "Flat"
                else -> "Flat"
            }
        }

        /**
         * Dedicated function to execute BLE transmission isolated from receiver lifecycles.
         */
        suspend fun syncGlucoseToWatch(
            payload: String, 
            context: Context, 
            bleManager: BleManager, 
            prefs: SharedPreferences
        ): Boolean {
            val mac = prefs.getString(KEY_WATCH_MAC, null)
            if (mac.isNullOrEmpty()) {
                Log.w(TAG, "No Watch MAC address configured - cannot send to watch.")
                return false
            }

            prefs.edit().putString(KEY_SYNC_STATUS, "Fetching weather...").apply()
            
            var finalPayload = payload
            try {
                // Fetch weather forecast (returns 7 days by default from this API call, we need first 5)
                val response = RetrofitClient.weatherApi.getForecast()
                val daily = response.daily
                
                // Ensure we have at least 5 days of data
                if (daily.weathercode.size >= 5 && daily.temperatureMax.size >= 5 && daily.temperatureMin.size >= 5) {
                    val weatherPart = java.lang.StringBuilder()
                    for (i in 0 until 5) {
                        weatherPart.append(",${daily.weathercode[i]}")
                        weatherPart.append(",${daily.temperatureMax[i].roundToInt()}")
                        weatherPart.append(",${daily.temperatureMin[i].roundToInt()}")
                    }
                    finalPayload += weatherPart.toString()
                    Log.d(TAG, "Successfully fetched weather. Using full payload (19 values).")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to fetch weather: ${e.message}. Falling back to short payload (4 values).")
            }

            prefs.edit().putString(KEY_SYNC_STATUS, "Waiting for watch to wake...").apply()
            Log.d(TAG, "Exact Background Glucose Payload being sent: $finalPayload")

            // Write to GATT Client (Data and Settings Characteristics sequentially)
            val realTimestamp = System.currentTimeMillis() / 1000
            val timePayload = "TIME:$realTimestamp"

            val writes = listOf(
                Pair(BleManager.SETTINGS_CHAR_UUID, timePayload),
                Pair(BleManager.DATA_CHAR_UUID, finalPayload)
            )

            val result = bleManager.connectAndWriteMultiple(mac, writes)

            val now = System.currentTimeMillis()
            when (result) {
                is BleManager.BleResult.Success -> {
                    prefs.edit()
                        .putLong(KEY_LAST_SYNC_TIME, now)
                        .putString(KEY_SYNC_STATUS, "Success")
                        .apply()
                    Log.d(TAG, "✓ Payload updated on GATT server")
                    return true
                }
                is BleManager.BleResult.Error -> {
                    prefs.edit().putString(KEY_SYNC_STATUS, "Failed: ${result.message}").apply()
                    Log.e(TAG, "BLE Write failed: ${result.message}")
                    return false
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeSyncJob: kotlinx.coroutines.Job? = null
    private lateinit var prefs: SharedPreferences
    private lateinit var bleManager: BleManager

    // ────────────────────────────────────────────────────────────────────────────
    // BroadcastReceiver for xDrip+ BG estimates
    // ────────────────────────────────────────────────────────────────────────────

    private val bgReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.d(TAG, "BroadcastReceiver onReceive FIRED for action: ${intent.action}")
            if (intent.action != XDRIP_ACTION) return

            // Debug: log ALL extras from the intent so we can verify the exact keys
            val extras = intent.extras
            if (extras != null) {
                Log.d(TAG, "═══ xDrip+ broadcast received with ${extras.size()} extras ═══")
                for (key in extras.keySet()) {
                    Log.d(TAG, "  Extra: '$key' = ${extras.get(key)} (${extras.get(key)?.javaClass?.simpleName})")
                }
            } else {
                Log.w(TAG, "xDrip+ broadcast received but extras bundle is NULL!")
            }

            // Extract glucose data from xDrip+ intent extras
            val bgEstimate = intent.getDoubleExtra("bg_estimate",
                intent.getDoubleExtra("com.eveningoutpost.dexdrip.Extras.BgEstimate",
                    intent.getDoubleExtra("extra_bg_estimate", 0.0)
                )
            )

            val bgDeltaRaw = intent.getDoubleExtra("bgdelta",
                intent.getDoubleExtra("com.eveningoutpost.dexdrip.Extras.BgSlope",
                    intent.getDoubleExtra("extra_bg_slope", 0.0)
                )
            )
            // Fallback: If delta is actually slope, convert it
            val bgDelta = if (kotlin.math.abs(bgDeltaRaw) < 1.0 && bgDeltaRaw != 0.0) {
                bgDeltaRaw * 1000.0 * 60.0 * 5.0
            } else {
                bgDeltaRaw
            }

            val directionStr = intent.getStringExtra("direction")
                ?: intent.getStringExtra("bg_delta_name")
                ?: intent.getStringExtra("com.eveningoutpost.dexdrip.Extras.BgSlopeName")
                ?: "Flat"
                
            val bgSlopeName = mapDirection(directionStr)

            val timestamp = System.currentTimeMillis() / 1000

            Log.d(TAG, "xDrip+ BG parsed: bg=$bgEstimate, direction=$bgSlopeName, delta=$bgDelta")

            // Persist for UI display — convert to user's preferred units
            val useMmol = prefs.getString(KEY_UNITS, "mmol") == "mmol"
            val displayBg = if (useMmol) {
                String.format("%.1f", bgEstimate / MGDL_TO_MMOL)
            } else {
                bgEstimate.roundToInt().toString()
            }
            val displayDelta = if (useMmol) {
                String.format("%.1f", bgDelta / MGDL_TO_MMOL)
            } else {
                String.format("%.1f", bgDelta)
            }

            prefs.edit()
                .putString(KEY_LAST_BG, displayBg)
                .putFloat(KEY_LAST_BG_RAW, bgEstimate.toFloat())  // always mg/dL
                .putString(KEY_LAST_DIRECTION, bgSlopeName)
                .putString(KEY_LAST_DELTA, displayDelta)
                .apply()

            // Extract BLE logic to a dedicated coroutine and track it
            activeSyncJob?.cancel()
            activeSyncJob = serviceScope.launch {
                Log.d(TAG, "Launched IO Coroutine to sync glucose data")
                
                // Build CSV payload
                val useMmol = prefs.getString(KEY_UNITS, "mmol") == "mmol"
                val formattedBg = if (useMmol) {
                    String.format(Locale.US, "%.1f", bgEstimate / MGDL_TO_MMOL)
                } else {
                    bgEstimate.roundToInt().toString()
                }
                
                val formattedDelta = if (useMmol) {
                    String.format(Locale.US, "%.1f", bgDelta / MGDL_TO_MMOL)
                } else {
                    bgDelta.roundToInt().toString()
                }

                // Exactly as requested by ESP32 parser: No spaces, no prefixes.
                val payload = "${formattedBg},${bgSlopeName},${formattedDelta},${timestamp}"
                
                var success = false
                while (!success && isActive) {
                    Log.d(TAG, "Attempting BLE sync for payload...")
                    success = syncGlucoseToWatch(payload, this@BleWatchService, bleManager, prefs)
                    if (!success) {
                        Log.d(TAG, "Sync failed. Waiting 60 seconds before retrying...")
                        kotlinx.coroutines.delay(60_000)
                    }
                }
            }
        }
    }

    // ────────────────────────────────────────────────────────────────────────────
    // Service Lifecycle
    // ────────────────────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        bleManager = BleManager(this)
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Register receiver for xDrip+ broadcasts
        val filter = IntentFilter(XDRIP_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bgReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(bgReceiver, filter)
        }

        Log.d(TAG, "Service created — xDrip+ receiver registered")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "ACTION_SYNC_SETTINGS") {
            val timeout = intent.getIntExtra("timeout", 15)
            val nightMode = intent.getBooleanExtra("night_mode", false)
            syncSettings(timeout, nightMode)
            return START_STICKY
        }
        
        startForeground(NOTIFICATION_ID, createNotification("Listening for xDrip+ glucose data…"))
        prefs.edit().putBoolean(KEY_SERVICE_RUNNING, true).apply()
        Log.d(TAG, "Service started in foreground mode")
        return START_STICKY
    }

    private fun syncSettings(timeout: Int, nightMode: Boolean) {
        serviceScope.launch {
            val mac = prefs.getString(KEY_WATCH_MAC, null)
            if (mac.isNullOrEmpty()) {
                Log.w(TAG, "No Watch MAC address configured.")
                return@launch
            }
            
            val targetMax = prefs.getFloat("target_max", 10.0f)
            val targetMin = prefs.getFloat("target_min", 3.9f)
            val timeoutClamped = timeout.coerceIn(5, 60)
            val night = if (nightMode) 1 else 0
            val maxStr = String.format(Locale.US, "%.1f", targetMax)
            val minStr = String.format(Locale.US, "%.1f", targetMin)
            
            var payload = "CONF:TIMEOUT=$timeoutClamped;NIGHT=$night;MAX=$maxStr;MIN=$minStr;ALMCLEAR=1;"
            val alarmCount = prefs.getInt("alarm_count", 0)
            for (i in 0 until alarmCount) {
                val stateEnabled = if (prefs.getBoolean("alarm_${i}_enabled", false)) 1 else 0
                val stateTime = prefs.getString("alarm_${i}_time", "07:30") ?: "07:30"
                val stateDays = prefs.getInt("alarm_${i}_days", 62)
                payload += "ALM$i=$stateTime,$stateDays,$stateEnabled;"
            }
            
            val timestamp = System.currentTimeMillis() / 1000
            val timePayload = "TIME:$timestamp"
            
            Log.d(TAG, "Syncing settings: $payload and $timePayload")
            val writes = listOf(
                Pair(BleManager.SETTINGS_CHAR_UUID, timePayload),
                Pair(BleManager.SETTINGS_CHAR_UUID, payload)
            )
            val result = bleManager.connectAndWriteMultiple(mac, writes)
            if (result is BleManager.BleResult.Success) {
                Log.d(TAG, "✓ Settings synced successfully")
            } else {
                Log.e(TAG, "⚠ Failed to sync settings: ${(result as BleManager.BleResult.Error).message}")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(bgReceiver)
        } catch (e: Exception) {
            Log.w(TAG, "Receiver already unregistered", e)
        }
        serviceScope.cancel()
        prefs.edit().putBoolean(KEY_SERVICE_RUNNING, false).apply()
        Log.d(TAG, "Service destroyed")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ────────────────────────────────────────────────────────────────────────────
    // Notification Helpers
    // ────────────────────────────────────────────────────────────────────────────

    private fun createNotification(contentText: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, MainApplication.CHANNEL_ID)
            .setContentTitle("ESP Watch Bridge")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val notification = createNotification(contentText)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }
}
