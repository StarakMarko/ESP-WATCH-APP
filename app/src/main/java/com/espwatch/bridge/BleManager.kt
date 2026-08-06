package com.espwatch.bridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Manages BLE scan, connect, MTU negotiation, and characteristic write operations.
 *
 * All Android BLE callbacks are bridged into Kotlin coroutines using [CompletableDeferred]
 * and [suspendCancellableCoroutine]. This class is used by both the foreground service
 * (to write glucose + weather CSV data) and the UI (to write config settings).
 */
@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    companion object {
        private const val TAG = "BleManager"

        /** ESP32 watch advertised service UUID */
        val SERVICE_UUID: UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")

        /** Characteristic for glucose + weather CSV data */
        val DATA_CHAR_UUID: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")

        /** Characteristic for configuration commands */
        val CONFIG_CHAR_UUID: UUID = UUID.fromString("a1b2c3d4-e5f6-7890-1234-56789abcdef0")

        private const val SCAN_TIMEOUT_MS = 10_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
    }

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    /** Result of a BLE write operation */
    sealed class BleResult {
        data object Success : BleResult()
        data class Error(val message: String) : BleResult()
    }

    // ────────────────────────────────────────────────────────────────────────────
    // Public API
    // ────────────────────────────────────────────────────────────────────────────

    /**
     * Scans for the ESP32 watch, connects, negotiates MTU, and writes [payload]
     * to the given [characteristicUuid]. Disconnects immediately after write.
     *
     * This is a suspend function safe to call from any coroutine scope.
     */
    suspend fun writeToCharacteristic(
        characteristicUuid: UUID,
        payload: String
    ): BleResult = withContext(Dispatchers.IO) {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            return@withContext BleResult.Error("Bluetooth is disabled or unavailable")
        }

        try {
            val device = scanForDevice()
            if (device == null) {
                return@withContext BleResult.Error("ESP32 watch not found (scan timed out)")
            }
            Log.d(TAG, "Device found: ${device.address}, proceeding to connect…")
            connectAndWrite(device, characteristicUuid, payload)
        } catch (e: Exception) {
            Log.e(TAG, "BLE operation failed", e)
            BleResult.Error(e.message ?: "Unknown BLE error")
        }
    }

    // ────────────────────────────────────────────────────────────────────────────
    // BLE Scan
    // ────────────────────────────────────────────────────────────────────────────

    /**
     * Scans for a BLE device advertising [SERVICE_UUID].
     * Returns the first matching [BluetoothDevice], or null if not found within [SCAN_TIMEOUT_MS].
     */
    private suspend fun scanForDevice(): BluetoothDevice? {
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null) {
            Log.e(TAG, "BLE scanner unavailable — is Bluetooth on?")
            return null
        }

        return try {
            withTimeout(SCAN_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val scanCallback = object : ScanCallback() {
                        override fun onScanResult(callbackType: Int, result: ScanResult) {
                            Log.d(TAG, "Scan hit: ${result.device.address} (RSSI ${result.rssi})")
                            scanner.stopScan(this)
                            if (cont.isActive) cont.resume(result.device)
                        }

                        override fun onScanFailed(errorCode: Int) {
                            Log.e(TAG, "BLE scan failed, errorCode=$errorCode")
                            if (cont.isActive) cont.resume(null)
                        }
                    }

                    val scanFilter = ScanFilter.Builder()
                        .setServiceUuid(ParcelUuid(SERVICE_UUID))
                        .build()

                    val scanSettings = ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build()

                    Log.d(TAG, "Starting BLE scan (timeout ${SCAN_TIMEOUT_MS}ms)…")
                    scanner.startScan(listOf(scanFilter), scanSettings, scanCallback)

                    // Clean up scanner if coroutine is cancelled (e.g. on timeout)
                    cont.invokeOnCancellation {
                        Log.d(TAG, "Scan cancelled — stopping scanner")
                        try {
                            scanner.stopScan(scanCallback)
                        } catch (e: Exception) {
                            Log.w(TAG, "Error stopping scan on cancellation", e)
                        }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "BLE scan timed out after ${SCAN_TIMEOUT_MS}ms — watch not in range")
            null
        }
    }

    // ────────────────────────────────────────────────────────────────────────────
    // BLE Connect → MTU → Discover → Write → Disconnect
    // ────────────────────────────────────────────────────────────────────────────

    /**
     * Connects to [device], requests MTU 256, discovers services, writes [payload]
     * to [characteristicUuid], then disconnects.
     *
     * Each BLE callback event is bridged to a [CompletableDeferred] so the coroutine
     * suspends cleanly until the callback fires.
     */
    private suspend fun connectAndWrite(
        device: BluetoothDevice,
        characteristicUuid: UUID,
        payload: String
    ): BleResult {
        // One-shot deferreds for each BLE callback we need to wait for
        val connected = CompletableDeferred<Boolean>()
        val mtuChanged = CompletableDeferred<Int>()
        val servicesDiscovered = CompletableDeferred<Boolean>()
        val writeCompleted = CompletableDeferred<Boolean>()

        var gatt: BluetoothGatt? = null

        val gattCallback = object : BluetoothGattCallback() {

            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.d(TAG, "onConnectionStateChange: newState=$newState, status=$status")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connected.complete(true)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        // Only fail the connection if we haven't connected yet
                        if (!connected.isCompleted) {
                            connected.complete(false)
                        }
                        // If we disconnect unexpectedly mid-operation, complete any
                        // pending deferreds with failure so we don't hang
                        if (!mtuChanged.isCompleted) mtuChanged.complete(-1)
                        if (!servicesDiscovered.isCompleted) servicesDiscovered.complete(false)
                        if (!writeCompleted.isCompleted) writeCompleted.complete(false)
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                Log.d(TAG, "onMtuChanged: mtu=$mtu, status=$status")
                mtuChanged.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else -1)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                Log.d(TAG, "onServicesDiscovered: status=$status")
                servicesDiscovered.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                Log.d(TAG, "onCharacteristicWrite: status=$status")
                writeCompleted.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        try {
            return withTimeout(CONNECT_TIMEOUT_MS) {

                // ── Step 1: Connect GATT ──
                gatt = device.connectGatt(
                    context,
                    false,           // autoConnect = false for direct connection
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
                Log.d(TAG, "GATT connectGatt() called for ${device.address}")

                if (!connected.await()) {
                    return@withTimeout BleResult.Error("Failed to connect to ${device.address}")
                }
                Log.d(TAG, "✓ Connected")

                // ── Step 2: Request MTU ──
                gatt!!.requestMtu(256)
                val negotiatedMtu = mtuChanged.await()
                if (negotiatedMtu < 0) {
                    return@withTimeout BleResult.Error("MTU negotiation failed")
                }
                Log.d(TAG, "✓ MTU negotiated: $negotiatedMtu bytes")

                // ── Step 3: Discover services ──
                gatt!!.discoverServices()
                if (!servicesDiscovered.await()) {
                    return@withTimeout BleResult.Error("Service discovery failed")
                }
                Log.d(TAG, "✓ Services discovered")

                // ── Step 4: Find service & characteristic ──
                val service = gatt!!.getService(SERVICE_UUID)
                if (service == null) {
                    Log.e(TAG, "Service $SERVICE_UUID not found. Available services:")
                    gatt!!.services?.forEach { s ->
                        Log.e(TAG, "  → ${s.uuid}")
                    }
                    return@withTimeout BleResult.Error("Service $SERVICE_UUID not found on device")
                }

                val characteristic = service.getCharacteristic(characteristicUuid)
                if (characteristic == null) {
                    Log.e(TAG, "Characteristic $characteristicUuid not found. Available:")
                    service.characteristics?.forEach { c ->
                        Log.e(TAG, "  → ${c.uuid}")
                    }
                    return@withTimeout BleResult.Error("Characteristic $characteristicUuid not found")
                }

                // ── Step 5: Write payload ──
                val payloadBytes = payload.toByteArray(Charsets.UTF_8)
                Log.d(TAG, "Writing ${payloadBytes.size} bytes to ${characteristicUuid}…")

                @Suppress("DEPRECATION")
                characteristic.value = payloadBytes
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

                @Suppress("DEPRECATION")
                val writeStarted = gatt!!.writeCharacteristic(characteristic)
                if (!writeStarted) {
                    return@withTimeout BleResult.Error("writeCharacteristic() returned false — check characteristic permissions")
                }

                if (!writeCompleted.await()) {
                    return@withTimeout BleResult.Error("Characteristic write failed (GATT error)")
                }

                Log.d(TAG, "✓ Write successful!")
                BleResult.Success
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "BLE connect/write timed out after ${CONNECT_TIMEOUT_MS}ms", e)
            return BleResult.Error("BLE operation timed out")
        } finally {
            // ── Always clean up — disconnect + close to save ESP32 battery ──
            try {
                gatt?.disconnect()
                gatt?.close()
                Log.d(TAG, "GATT disconnected and closed")
            } catch (e: Exception) {
                Log.w(TAG, "Error during GATT cleanup", e)
            }
        }
    }
}
