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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
        private const val TAG = "BleWatchService"
        private const val NOTIFICATION_ID = 1

        // SharedPreferences keys — read by the UI to display status
        const val PREFS_NAME = "esp_watch_prefs"
        const val KEY_LAST_BG = "last_bg"
        const val KEY_LAST_DIRECTION = "last_direction"
        const val KEY_LAST_DELTA = "last_delta"
        const val KEY_LAST_SYNC_TIME = "last_sync_time"
        const val KEY_SERVICE_RUNNING = "service_running"

        /** xDrip+ broadcast action for new BG readings */
        private const val XDRIP_ACTION = "com.eveningoutpost.dexdrip.BgEstimate"
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var bleManager: BleManager
    private lateinit var prefs: SharedPreferences

    // ────────────────────────────────────────────────────────────────────────────
    // BroadcastReceiver for xDrip+ BG estimates
    // ────────────────────────────────────────────────────────────────────────────

    private val bgReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != XDRIP_ACTION) return

            // Extract glucose data from xDrip+ intent extras
            val bgEstimate = intent.getDoubleExtra("bg_estimate", 0.0)
            val bgDeltaName = intent.getStringExtra("bg_delta_name") ?: "Unknown"
            val bgDelta = intent.getDoubleExtra("bgdelta", 0.0)
            val timestamp = System.currentTimeMillis() / 1000

            Log.d(TAG, "xDrip+ BG received: bg=$bgEstimate, direction=$bgDeltaName, delta=$bgDelta")

            // Persist for UI display
            prefs.edit()
                .putString(KEY_LAST_BG, bgEstimate.roundToInt().toString())
                .putString(KEY_LAST_DIRECTION, bgDeltaName)
                .putString(KEY_LAST_DELTA, String.format("%.1f", bgDelta))
                .apply()

            // Fetch weather + construct CSV + BLE write (all async)
            serviceScope.launch {
                processAndSend(bgEstimate, bgDeltaName, bgDelta, timestamp)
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
        startForeground(NOTIFICATION_ID, createNotification("Listening for xDrip+ glucose data…"))
        prefs.edit().putBoolean(KEY_SERVICE_RUNNING, true).apply()
        Log.d(TAG, "Service started in foreground mode")
        return START_STICKY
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
    // Core Logic: Fetch Weather → Build CSV → BLE Write
    // ────────────────────────────────────────────────────────────────────────────

    private suspend fun processAndSend(
        bgEstimate: Double,
        bgDeltaName: String,
        bgDelta: Double,
        timestamp: Long
    ) {
        try {
            // ── Step 1: Fetch weather forecast ──
            updateNotification("Fetching weather data…")
            val weather = try {
                RetrofitClient.weatherApi.getForecast()
            } catch (e: Exception) {
                Log.e(TAG, "Weather API call failed — will use zeros", e)
                null
            }

            // ── Step 2: Build CSV payload ──
            // Format: BG,Direction,Delta,Timestamp,Code0,Max0,Min0,...,Code4,Max4,Min4
            val csv = buildString {
                append(bgEstimate.roundToInt())
                append(',').append(bgDeltaName)
                append(',').append(bgDelta.roundToInt())
                append(',').append(timestamp)

                if (weather != null && weather.daily.weathercode.size >= 5) {
                    for (i in 0 until 5) {
                        append(',').append(weather.daily.weathercode[i])
                        append(',').append(weather.daily.temperatureMax[i].roundToInt())
                        append(',').append(weather.daily.temperatureMin[i].roundToInt())
                    }
                } else {
                    // Fill with zeros if weather data unavailable
                    repeat(5) { append(",0,0,0") }
                }
            }
            Log.d(TAG, "CSV payload (${ csv.length} chars): $csv")

            // ── Step 3: Send via BLE ──
            updateNotification("Connecting to ESP32 watch…")
            val result = bleManager.writeToCharacteristic(BleManager.DATA_CHAR_UUID, csv)

            when (result) {
                is BleManager.BleResult.Success -> {
                    val now = System.currentTimeMillis()
                    prefs.edit().putLong(KEY_LAST_SYNC_TIME, now).apply()

                    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(now))
                    updateNotification("Last sync: $timeStr  •  BG: ${bgEstimate.roundToInt()} mg/dL")
                    Log.d(TAG, "✓ BLE write successful, synced at $timeStr")
                }

                is BleManager.BleResult.Error -> {
                    updateNotification("⚠ BLE error: ${result.message}")
                    Log.e(TAG, "✗ BLE write failed: ${result.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "processAndSend() failed unexpectedly", e)
            updateNotification("⚠ Error: ${e.message}")
        }
    }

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
