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
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothManager.adapter
    }

    companion object {
        private const val TAG = "BleManager"
        
        // Timeout for connection when testing manual sync
        private const val CONNECT_TIMEOUT_MS = 360000L // 6 minutes to allow autoConnect to catch the watch
        
        val SERVICE_UUID: UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")
        val DATA_CHAR_UUID: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")
        val SETTINGS_CHAR_UUID: UUID = UUID.fromString("a1b2c3d4-e5f6-7890-1234-56789abcdef0")
    }

    sealed class BleResult {
        object Success : BleResult()
        data class Error(val message: String) : BleResult()
    }

    /**
     * Connects to [macAddress], waiting for it to appear in the air if necessary (autoConnect=true).
     * Requests MTU 256, discovers services, writes [payload] to [characteristicUuid], and disconnects.
     */
    suspend fun connectAndWrite(
        macAddress: String,
        characteristicUuid: UUID,
        payload: String,
        maxRetries: Int = 3
    ): BleResult {
        return connectAndWriteMultiple(macAddress, listOf(characteristicUuid to payload), maxRetries)
    }

    suspend fun connectAndWriteMultiple(
        macAddress: String,
        writes: List<Pair<UUID, String>>,
        maxRetries: Int = 3
    ): BleResult {
        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) {
            return BleResult.Error("Bluetooth is disabled")
        }

        val device: BluetoothDevice = try {
            bluetoothAdapter!!.getRemoteDevice(macAddress)
        } catch (e: IllegalArgumentException) {
            return BleResult.Error("Invalid MAC Address: $macAddress")
        }

        var lastError = "Unknown error"

        for (attempt in 1..maxRetries) {
            Log.d(TAG, "connectAndWriteMultiple attempt $attempt for $macAddress")

            // Wait if device is currently bonding (PIN dialog might be open)
            while (device.bondState == BluetoothDevice.BOND_BONDING) {
                Log.d(TAG, "Device is bonding. Waiting 2 seconds...")
                kotlinx.coroutines.delay(2000)
            }

            val result = performBleWrites(device, writes)
            if (result is BleResult.Success) {
                return result
            }

            lastError = (result as BleResult.Error).message
            Log.w(TAG, "Attempt $attempt failed: $lastError")

            if (attempt < maxRetries) {
                // If it failed and triggered bonding, wait for user
                if (device.bondState == BluetoothDevice.BOND_BONDING) {
                    Log.d(TAG, "Bonding started, waiting for user to enter PIN...")
                    while (device.bondState == BluetoothDevice.BOND_BONDING) {
                        kotlinx.coroutines.delay(2000)
                    }
                } else {
                    kotlinx.coroutines.delay(3000)
                }
            }
        }
        return BleResult.Error("Failed after $maxRetries attempts. Last error: $lastError")
    }

    private suspend fun performBleWrites(
        device: BluetoothDevice,
        writes: List<Pair<UUID, String>>
    ): BleResult {
        val connected = CompletableDeferred<Boolean>()
        val mtuChanged = CompletableDeferred<Int>()
        val servicesDiscovered = CompletableDeferred<Boolean>()
        var currentWriteDeferred: CompletableDeferred<Boolean>? = null
        var writeStatus = -1

        var gatt: BluetoothGatt? = null

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.d(TAG, "onConnectionStateChange: newState=$newState, status=$status")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connected.complete(true)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (!connected.isCompleted) connected.complete(false)
                        if (!mtuChanged.isCompleted) mtuChanged.complete(-1)
                        if (!servicesDiscovered.isCompleted) servicesDiscovered.complete(false)
                        currentWriteDeferred?.let { if (!it.isCompleted) it.complete(false) }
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
                Log.d(TAG, "onCharacteristicWrite: UUID=${characteristic.uuid} status=$status")
                writeStatus = status
                currentWriteDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        try {
            return kotlinx.coroutines.withTimeout(CONNECT_TIMEOUT_MS) {
                Log.d(TAG, "Connecting to ${device.address} (autoConnect=true, timeout=6m)...")
                
                // 1. Explicitly specify TRANSPORT_LE to avoid Android deciding to use BR/EDR
                gatt = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    device.connectGatt(
                        context,
                        true, // autoConnect = true is often required if the device isn't cached
                        gattCallback,
                        BluetoothDevice.TRANSPORT_LE
                    )
                } else {
                    device.connectGatt(
                        context,
                        true,
                        gattCallback
                    )
                }

                if (!connected.await()) {
                    return@withTimeout BleResult.Error("Failed to connect to ${device.address}")
                }
                Log.d(TAG, "✓ Connected!")

                // Request MTU
                gatt!!.requestMtu(256)
                val negotiatedMtu = mtuChanged.await()
                if (negotiatedMtu < 0) {
                    return@withTimeout BleResult.Error("MTU negotiation failed")
                }
                Log.d(TAG, "✓ MTU negotiated: $negotiatedMtu bytes")

                // Discover services
                gatt!!.discoverServices()
                if (!servicesDiscovered.await()) {
                    return@withTimeout BleResult.Error("Service discovery failed")
                }
                Log.d(TAG, "✓ Services discovered")

                // Find service
                val service = gatt!!.getService(SERVICE_UUID)
                if (service == null) {
                    return@withTimeout BleResult.Error("Service $SERVICE_UUID not found")
                }

                for ((uuid, writePayload) in writes) {
                    val characteristic = service.getCharacteristic(uuid)
                    if (characteristic == null) {
                        return@withTimeout BleResult.Error("Characteristic $uuid not found")
                    }

                    val payloadBytes = writePayload.toByteArray(Charsets.UTF_8)
                    Log.d(TAG, "Writing ${payloadBytes.size} bytes to $uuid...")

                    @Suppress("DEPRECATION")
                    characteristic.value = payloadBytes
                    characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    
                    currentWriteDeferred = CompletableDeferred()

                    @Suppress("DEPRECATION")
                    val writeStarted = gatt!!.writeCharacteristic(characteristic)
                    if (!writeStarted) {
                        return@withTimeout BleResult.Error("writeCharacteristic() returned false for $uuid")
                    }

                    if (!currentWriteDeferred!!.await()) {
                        return@withTimeout BleResult.Error("Characteristic write failed for $uuid (status $writeStatus)")
                    }
                    Log.d(TAG, "✓ Write successful for $uuid")
                }

                Log.d(TAG, "✓ All writes successful!")
                BleResult.Success
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(TAG, "BLE connect/write timed out after ${CONNECT_TIMEOUT_MS}ms", e)
            return BleResult.Error("Watch connection timed out (${CONNECT_TIMEOUT_MS / 1000}s)")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // Rethrow to allow proper coroutine cancellation
        } catch (e: SecurityException) {
            Log.e(TAG, "BLE SecurityException (missing permissions?)", e)
            return BleResult.Error("Missing BLE permissions")
        } catch (e: Throwable) {
            Log.e(TAG, "Unexpected error during BLE connection", e)
            return BleResult.Error("Unexpected error: ${e.message}")
        } finally {
            // 3. CRITICAL CLEANUP: Disconnect and Close MUST be called
            try {
                gatt?.disconnect()
                gatt?.close()
                Log.d(TAG, "GATT client disconnected and closed.")
            } catch (e: Exception) {
                Log.w(TAG, "Error during GATT cleanup", e)
            }
        }
    }

    private var scanCallback: ScanCallback? = null

    /**
     * Scans continuously and calls [onDeviceFound] when a device is seen.
     */
    fun startScan(onDeviceFound: (BluetoothDevice, Int) -> Unit) {
        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) return
        val scanner = bluetoothAdapter!!.bluetoothLeScanner ?: return

        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                result?.device?.let { device ->
                    if (result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true) {
                        onDeviceFound(device, result.rssi)
                    }
                }
            }
            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan failed: $errorCode")
            }
        }

        Log.d(TAG, "Starting scan for devices...")
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
    }

    /**
     * Stops the ongoing scan.
     */
    fun stopScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) return
        val scanner = bluetoothAdapter!!.bluetoothLeScanner ?: return
        scanCallback?.let {
            scanner.stopScan(it)
            scanCallback = null
            Log.d(TAG, "Stopped scan.")
        }
    }
}
