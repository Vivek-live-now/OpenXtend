package org.openxtend.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.openxtend.model.AudioDecodeMode
import org.openxtend.model.AudioPacketLogEntry
import org.openxtend.model.AudioPacketSource
import org.openxtend.model.AudioStreamState
import org.openxtend.model.ConnectionStatus
import org.openxtend.model.NotificationApp
import org.openxtend.model.VoiceQaEntry
import org.openxtend.model.WatchAudioDebugState
import org.openxtend.model.WatchInfo
import org.openxtend.util.AudioUtils
import org.openxtend.util.MsbcDecoder
import java.util.LinkedList
import java.util.Queue

@SuppressLint("MissingPermission")
class IdoBleManager(private val context: Context) {

    companion object {
        private const val TAG = "IdoBleManager"
        private const val PREFS_NAME = "openxtend_prefs"
        private const val KEY_LAST_DEVICE = "last_device_address"
        private const val KEY_PAIRED_PREFIX = "is_paired_"
        private const val MAX_AUDIO_BYTES = 1_048_576 // 1 MB safety cap
        private const val MAX_PACKET_LOGS = 80
        private const val WRITE_LOCK_TIMEOUT_MS = 2500L
    }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharNormal: BluetoothGattCharacteristic? = null
    private var notifyCharNormal: BluetoothGattCharacteristic? = null
    private var writeCharBulk: BluetoothGattCharacteristic? = null
    private var notifyCharBulk: BluetoothGattCharacteristic? = null

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _watchInfo = MutableStateFlow(WatchInfo())
    val watchInfo: StateFlow<WatchInfo> = _watchInfo.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BluetoothDevice>> = _discoveredDevices.asStateFlow()

    private val _audioDebugState = MutableStateFlow(WatchAudioDebugState())
    val audioDebugState: StateFlow<WatchAudioDebugState> = _audioDebugState.asStateFlow()

    private val _gattDump = MutableStateFlow("Connect to your boAt Xtend to inspect all GATT services & UUIDs.")
    val gattDump: StateFlow<String> = _gattDump.asStateFlow()

    private val _gattSummary = MutableStateFlow("Not discovered yet")
    val gattSummary: StateFlow<String> = _gattSummary.asStateFlow()

    val bulkTransferManager = IdoBulkTransferManager()
    val bulkTransferState: StateFlow<BulkTransferState> = bulkTransferManager.transferState

    private val _installedDials = MutableStateFlow<List<WatchDialEntry>>(emptyList())
    val installedDials: StateFlow<List<WatchDialEntry>> = _installedDials.asStateFlow()

    private val _dialListMaxSize = MutableStateFlow(0L)
    val dialListMaxSize: StateFlow<Long> = _dialListMaxSize.asStateFlow()

    private val _screenInfoSummary = MutableStateFlow("")
    val screenInfoSummary: StateFlow<String> = _screenInfoSummary.asStateFlow()

    private val _dialListStatus = MutableStateFlow("Connect & tap Fetch Watch Faces first")
    val dialListStatus: StateFlow<String> = _dialListStatus.asStateFlow()

    private val _isFetchingDials = MutableStateFlow(false)
    val isFetchingDials: StateFlow<Boolean> = _isFetchingDials.asStateFlow()

    private val _hasFetchedDials = MutableStateFlow(false)
    val hasFetchedDials: StateFlow<Boolean> = _hasFetchedDials.asStateFlow()

    private val _watchAlarms = MutableStateFlow<List<WatchAlarmItem>>(emptyList())
    val watchAlarms: StateFlow<List<WatchAlarmItem>> = _watchAlarms.asStateFlow()

    private val _hasFetchedAlarms = MutableStateFlow(false)
    val hasFetchedAlarms: StateFlow<Boolean> = _hasFetchedAlarms.asStateFlow()

    @Volatile
    private var negotiatedMtu: Int = 23
    @Volatile
    private var f0TxMaxBytes: Int = 0
    private val seqLock = Any()
    private var v3SeqCounter: Int = 0x0010
    private val v3NormalReassembler = IdoV3Protocol.FrameReassembler()
    private val v3BulkReassembler = IdoV3Protocol.FrameReassembler()
    private var pendingDialListAck: CompletableDeferred<WatchDialList?>? = null
    private var pendingSetDialAck: CompletableDeferred<WatchDialSetResult?>? = null
    private var pendingWallpaperStyleAck: CompletableDeferred<WallpaperDialStyleResult?>? = null
    private var pendingVoiceReplyAck: CompletableDeferred<VoiceReplyTxtResult?>? = null
    private var pendingGetAlarmsAck: CompletableDeferred<WatchAlarmList?>? = null
    private var pendingSetAlarmsAck: CompletableDeferred<WatchAlarmSetResult?>? = null
    private var pendingHealthAck: CompletableDeferred<HealthSyncReply?>? = null
    private var pendingNoticeAck: CompletableDeferred<Int?>? = null
    private var isHealthSyncRunning = false
    private var readWatchdogJob: Job? = null

    private data class PendingWrite(
        val bytes: ByteArray,
        val ack: CompletableDeferred<Boolean>? = null
    )

    private val writeQueue: Queue<PendingWrite> = LinkedList()
    @Volatile
    private var isWriting = false
    @Volatile
    private var writeStartedAtMs: Long = 0L
    private var pendingWriteAck: CompletableDeferred<Boolean>? = null
    private val pendingCccdQueue: Queue<BluetoothGattCharacteristic> = LinkedList()
    private val pendingReadQueue: Queue<BluetoothGattCharacteristic> = LinkedList()
    private val capabilityLines = LinkedList<String>()
    private var baseGattDumpText: String = ""
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var autoReconnectJob: Job? = null
    private var isManualDisconnect = false

    // Event listener for incoming events like Find Phone, Music, Camera & Voice Assistant
    var onFindPhoneRequested: (() -> Unit)? = null
    var onFindPhoneStopped: (() -> Unit)? = null
    var onFindPhoneToggled: (() -> Unit)? = null
    var onMusicControlEvent: ((action: Int) -> Unit)? = null
    var onCameraShutterTriggered: (() -> Unit)? = null
    var onCallControlEvent: ((answer: Boolean) -> Unit)? = null
    var onVoiceAssistantTriggered: ((key: Int, payload: ByteArray) -> Unit)? = null
    var onWatchConnected: (() -> Unit)? = null
    var onWatchAudioStreamStart: (() -> Unit)? = null
    var onWatchAudioChunkReceived: ((chunk: ByteArray, source: AudioPacketSource) -> Unit)? = null
    var onWatchAudioReceived: ((ByteArray) -> Unit)? = null
    var onWatchVoiceStatus: ((String) -> Unit)? = null
    var onStatusMessage: ((String) -> Unit)? = null

    private val watchAudioBuffer = java.io.ByteArrayOutputStream()
    private val capturedPackets = mutableListOf<ByteArray>()
    private val packetLogEntries = ArrayDeque<AudioPacketLogEntry>()
    private var captureStartTimeMs: Long = 0L
    private var isRecordingFromWatch = false
    private var lastVoiceStopSentMs = 0L
    private val meterMsbcDecoder = MsbcDecoder()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name = device.name ?: ""
            if (name.contains("Xtend", ignoreCase = true) ||
                name.contains("ID206", ignoreCase = true) ||
                name.contains("boAt", ignoreCase = true) ||
                name.contains("VeryFit", ignoreCase = true)) {

                val current = _discoveredDevices.value.toMutableList()
                if (current.none { it.address == device.address }) {
                    current.add(device)
                    _discoveredDevices.value = current
                    Log.d(TAG, "Found target watch: $name (${device.address})")
                }
            }
        }
    }

    fun startScan() {
        if (bluetoothAdapter?.isEnabled != true) {
            Log.w(TAG, "Bluetooth is disabled")
            return
        }

        _discoveredDevices.value = emptyList()
        _connectionStatus.value = ConnectionStatus.SCANNING

        val scanner = bluetoothAdapter.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(IdoGattAttributes.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(listOf(filter), settings, scanCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start BLE scan", e)
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
        }
    }

    fun stopScan() {
        if (_connectionStatus.value == ConnectionStatus.SCANNING) {
            try {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
            } catch (e: Exception) {
                Log.e(TAG, "Error stopping scan", e)
            }
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
        }
    }

    fun connect(device: BluetoothDevice) {
        stopScan()
        autoReconnectJob?.cancel()
        isManualDisconnect = false
        _connectionStatus.value = ConnectionStatus.CONNECTING
        Log.i(TAG, "Connecting to ${device.name ?: "Watch"} [${device.address}]")

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_DEVICE, device.address).apply()

        val isPaired = prefs.getBoolean(KEY_PAIRED_PREFIX + device.address, false)
        _watchInfo.value = _watchInfo.value.copy(
            deviceName = device.name ?: "boAt Xtend",
            deviceAddress = device.address,
            isPaired = isPaired
        )

        bluetoothGatt?.close()
        bluetoothGatt = null
        bluetoothGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    fun disconnect() {
        isManualDisconnect = true
        stopKeepAlive()
        readWatchdogJob?.cancel()
        readWatchdogJob = null
        autoReconnectJob?.cancel()
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        clearWriteQueue()
        pendingHealthAck?.complete(null)
        pendingHealthAck = null
        pendingVoiceReplyAck?.complete(null)
        pendingVoiceReplyAck = null
        pendingGetAlarmsAck?.complete(null)
        pendingGetAlarmsAck = null
        pendingSetAlarmsAck?.complete(null)
        pendingSetAlarmsAck = null
        pendingNoticeAck?.complete(null)
        pendingNoticeAck = null
        _hasFetchedAlarms.value = false
        _connectionStatus.value = ConnectionStatus.DISCONNECTED
    }

    fun release() {
        disconnect()
        scope.cancel()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(TAG, "GATT Connected. Establishing connection parameters and discovering services...")
                    _connectionStatus.value = ConnectionStatus.CONNECTING
                    gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                    scope.launch {
                        delay(250)
                        gatt.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.w(TAG, "GATT Disconnected (status: $status)")
                    stopKeepAlive()
                    readWatchdogJob?.cancel()
                    readWatchdogJob = null
                    _connectionStatus.value = ConnectionStatus.DISCONNECTED
                    clearWriteQueue()
                    pendingHealthAck?.complete(null)
                    pendingHealthAck = null
                    pendingVoiceReplyAck?.complete(null)
                    pendingVoiceReplyAck = null
                    pendingGetAlarmsAck?.complete(null)
                    pendingGetAlarmsAck = null
                    pendingSetAlarmsAck?.complete(null)
                    pendingSetAlarmsAck = null
                    pendingNoticeAck?.complete(null)
                    pendingNoticeAck = null
                    _hasFetchedAlarms.value = false
                    v3NormalReassembler.reset()
                    v3BulkReassembler.reset()
                    negotiatedMtu = 23
                    f0TxMaxBytes = 0
                    gatt.close()
                    if (bluetoothGatt === gatt) {
                        bluetoothGatt = null
                    }

                    // Auto-reconnect if not manual disconnect
                    if (!isManualDisconnect) {
                        scheduleAutoReconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                inspectAndDumpGatt(gatt)

                val service = gatt.getService(IdoGattAttributes.SERVICE_UUID)
                if (service != null) {
                    writeCharNormal = service.getCharacteristic(IdoGattAttributes.CHAR_WRITE_NORMAL)
                    notifyCharNormal = service.getCharacteristic(IdoGattAttributes.CHAR_NOTIFY_NORMAL)
                    writeCharBulk = service.getCharacteristic(IdoGattAttributes.CHAR_WRITE_BULK)
                    notifyCharBulk = service.getCharacteristic(IdoGattAttributes.CHAR_NOTIFY_BULK)
                } else {
                    Log.e(TAG, "IDO primary service 0x0AF0 not found!")
                }

                // Queue ALL notifiable/indicatable characteristics on 0x0AF0, 0xFE03 (AMA),
                // and any vendor-specific service so we catch every Alexa/voice packet.
                pendingCccdQueue.clear()
                notifyCharNormal?.let { pendingCccdQueue.add(it) }
                notifyCharBulk?.let { pendingCccdQueue.add(it) }

                gatt.services.forEach { svc ->
                    val shortSvc = IdoGattAttributes.shortUuid(svc.uuid)
                    val isStandardSig = shortSvc == "0x1800" || shortSvc == "0x1801" || shortSvc == "0x180A"
                    if (!isStandardSig) {
                        svc.characteristics.forEach { ch ->
                            val canNotify = (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                            val canIndicate = (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                            if ((canNotify || canIndicate) &&
                                ch.uuid != IdoGattAttributes.CHAR_NOTIFY_NORMAL &&
                                ch.uuid != IdoGattAttributes.CHAR_NOTIFY_BULK &&
                                ch.getDescriptor(IdoGattAttributes.CLIENT_CHARACTERISTIC_CONFIG) != null
                            ) {
                                pendingCccdQueue.add(ch)
                            }
                        }
                    }
                }

                val firstChar = pendingCccdQueue.poll()
                if (firstChar != null) {
                    Log.i(TAG, "Subscribing to ${pendingCccdQueue.size + 1} notify/indicate characteristics...")
                    if (!enableNotifications(gatt, firstChar)) {
                        advanceCccdQueue(gatt)
                    }
                } else {
                    Log.w(TAG, "No notifiable characteristics found on watch!")
                    _connectionStatus.value = ConnectionStatus.CONNECTED
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            val shortCh = IdoGattAttributes.shortUuid(descriptor.characteristic.uuid)
            Log.i(TAG, "CCCD write $shortCh status=$status")
            advanceCccdQueue(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            recordCharacteristicRead(gatt, characteristic.uuid, value, status)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: ByteArray(0)
            recordCharacteristicRead(gatt, characteristic.uuid, value, status)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "MTU changed: mtu=$mtu status=$status")
            if (status == BluetoothGatt.GATT_SUCCESS) {
                negotiatedMtu = mtu
            }
            val baseSummary = _gattSummary.value.substringBefore(" | MTU=")
            _gattSummary.value = "$baseSummary | MTU=$mtu"
            appendCapabilityLine("Negotiated ATT MTU: $mtu (status=$status)")
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val ackOk = (status == BluetoothGatt.GATT_SUCCESS)
            val deferred = pendingWriteAck
            pendingWriteAck = null
            writeStartedAtMs = 0L
            isWriting = false
            deferred?.complete(ackOk)
            processQueue()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            routeIncomingCharacteristic(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val data = characteristic.value ?: return
            routeIncomingCharacteristic(characteristic.uuid, data)
        }
    }

    private fun routeIncomingCharacteristic(uuid: java.util.UUID, data: ByteArray) {
        when (uuid) {
            IdoGattAttributes.CHAR_NOTIFY_BULK -> handleBulkData(data)
            IdoGattAttributes.CHAR_NOTIFY_NORMAL -> handleIncomingPacket(data)
            else -> {
                // Capture traffic from ANY other characteristic (e.g. 0xFE03 AMA or extra 0x0AFx)!
                val shortId = IdoGattAttributes.shortUuid(uuid)
                val hex = AudioUtils.toHexPreview(data, 20)
                Log.i(TAG, "EXTRA CHAR RX [$shortId] (${data.size} B): $hex")
                logPacketEntryWithPrefix(AudioPacketSource.CONTROL, "[$shortId] $hex", data.size)
                _audioDebugState.value = _audioDebugState.value.copy(
                    lastStatusNote = "RX on $shortId (${data.size} B): $hex",
                    recentPackets = snapshotPacketLogs()
                )
            }
        }
    }

    private fun inspectAndDumpGatt(gatt: BluetoothGatt) {
        val sb = StringBuilder()
        var hasAma = false
        val extra0AfChars = mutableListOf<String>()
        val allServices = gatt.services

        sb.appendLine("OpenXtend GATT Dump (${allServices.size} services)")
        allServices.forEach { svc ->
            if (svc.uuid == IdoGattAttributes.ALEXA_AMA_SERVICE_UUID) {
                hasAma = true
            }
            sb.appendLine("SVC ${IdoGattAttributes.describeUuid(svc.uuid)}")
            svc.characteristics.forEach { ch ->
                val props = buildList {
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) add("R")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) add("W")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) add("WNR")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) add("N")
                    if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) add("I")
                }.joinToString("/")
                val shortCh = IdoGattAttributes.shortUuid(ch.uuid)
                if (svc.uuid == IdoGattAttributes.SERVICE_UUID &&
                    ch.uuid != IdoGattAttributes.CHAR_WRITE_NORMAL &&
                    ch.uuid != IdoGattAttributes.CHAR_NOTIFY_NORMAL &&
                    ch.uuid != IdoGattAttributes.CHAR_WRITE_BULK &&
                    ch.uuid != IdoGattAttributes.CHAR_NOTIFY_BULK
                ) {
                    extra0AfChars.add("$shortCh($props)")
                }
                val descList = ch.descriptors.joinToString(",") { IdoGattAttributes.shortUuid(it.uuid) }
                sb.appendLine("  CHR ${IdoGattAttributes.describeUuid(ch.uuid)} [$props] desc=[$descList]")
            }
        }

        val summary = buildString {
            append("${allServices.size} svcs")
            append(if (hasAma) " • AMA 0xFE03 FOUND" else " • No AMA 0xFE03")
            if (extra0AfChars.isNotEmpty()) {
                append(" • Extra 0AFx: ${extra0AfChars.joinToString(", ")}")
            }
        }
        val dumpText = sb.toString()
        Log.i(TAG, dumpText)
        baseGattDumpText = dumpText
        _gattSummary.value = summary
        rebuildFullGattDump()
    }

    private fun advanceCccdQueue(gatt: BluetoothGatt) {
        while (true) {
            val nextChar = pendingCccdQueue.poll()
            if (nextChar == null) {
                Log.i(TAG, "All CCCD notifications enabled! Reading all [R] characteristics...")
                _connectionStatus.value = ConnectionStatus.CONNECTED

                pendingReadQueue.clear()
                capabilityLines.clear()
                gatt.services.forEach { svc ->
                    svc.characteristics.forEach { ch ->
                        if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                            pendingReadQueue.add(ch)
                        }
                    }
                }
                if (pendingReadQueue.isNotEmpty()) {
                    readNextCharacteristic(gatt)
                } else {
                    gatt.requestMtu(247)
                    scope.launch {
                        delay(450)
                        onWatchConnected?.invoke()
                        syncWatch()
                        startKeepAlive()
                    }
                }
                return
            }
            if (enableNotifications(gatt, nextChar)) return
        }
    }

    private fun readNextCharacteristic(gatt: BluetoothGatt) {
        readWatchdogJob?.cancel()
        readWatchdogJob = null
        val next = pendingReadQueue.poll()
        if (next == null) {
            gatt.requestMtu(247)
            scope.launch {
                delay(450)
                onWatchConnected?.invoke()
                syncWatch()
                startKeepAlive()
            }
            return
        }
        val ok = gatt.readCharacteristic(next)
        if (!ok) {
            appendCapabilityLine("READ ${IdoGattAttributes.shortUuid(next.uuid)}: start failed")
            readNextCharacteristic(gatt)
            return
        }
        readWatchdogJob = scope.launch {
            delay(2500L)
            if (bluetoothGatt === gatt && _connectionStatus.value == ConnectionStatus.CONNECTED) {
                appendCapabilityLine("READ ${IdoGattAttributes.shortUuid(next.uuid)}: timeout")
                readNextCharacteristic(gatt)
            }
        }
    }

    private fun recordCharacteristicRead(
        gatt: BluetoothGatt,
        uuid: java.util.UUID,
        value: ByteArray,
        status: Int
    ) {
        val shortId = IdoGattAttributes.shortUuid(uuid)
        val hex = if (value.isNotEmpty()) AudioUtils.toHexPreview(value, 24) else "<empty>"
        val ascii = value.take(24)
            .map { b -> val c = b.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }
            .joinToString("")
        appendCapabilityLine("READ $shortId (status=$status, ${value.size} B): $hex | \"$ascii\"")
        readNextCharacteristic(gatt)
    }

    private fun appendCapabilityLine(line: String) {
        synchronized(capabilityLines) {
            if (!capabilityLines.contains(line)) {
                capabilityLines.add(line)
                while (capabilityLines.size > 40) {
                    capabilityLines.removeFirst()
                }
            }
        }
        rebuildFullGattDump()
    }

    private fun rebuildFullGattDump() {
        val capsSnapshot = synchronized(capabilityLines) { capabilityLines.toList() }
        val sb = StringBuilder(baseGattDumpText)
        if (capsSnapshot.isNotEmpty()) {
            sb.appendLine("--- Read Values & iDO Capabilities ---")
            capsSnapshot.forEach { sb.appendLine(it) }
        }
        _gattDump.value = sb.toString()
    }

    private fun nextV3Seq(): Int = synchronized(seqLock) {
        v3SeqCounter = (v3SeqCounter + 1) and 0xFFFF
        if (v3SeqCounter == 0) v3SeqCounter = 1
        v3SeqCounter
    }

    private fun handleIncomingV3Frame(frame: V3Frame, source: AudioPacketSource) {
        val fullPayloadHex = AudioUtils.toHexPreview(frame.payload, frame.payload.size)
        val logHex = if (frame.cmd == IdoV3Protocol.CMD_GET_FUNC_TABLE_V3 ||
            frame.cmd == IdoV3Protocol.CMD_GET_DIAL_LIST ||
            frame.cmd == IdoV3Protocol.CMD_WRITE_DIAL_META ||
            frame.cmd == IdoV3Protocol.CMD_SET_DIAL ||
            frame.cmd == IdoV3Protocol.CMD_SET_WALLPAPER_DIAL ||
            frame.cmd == IdoV3Protocol.CMD_VOICE_REPLY_TXT ||
            frame.cmd == IdoV3Protocol.CMD_HEALTH_SYNC
        ) {
            fullPayloadHex
        } else {
            AudioUtils.toHexPreview(frame.payload, 32)
        }
        Log.i(
            TAG,
            "V3 RX [${source.tag}] cmd=0x${"%04X".format(frame.cmd)} seq=0x${"%04X".format(frame.seq)} crcOk=${frame.crcValid} len=${frame.payload.size}: $logHex"
        )
        logPacketEntryWithPrefix(
            AudioPacketSource.CONTROL,
            "[V3 cmd=${"%04X".format(frame.cmd)} crc=${if (frame.crcValid) "OK" else "BAD"}] $logHex",
            frame.payload.size
        )
        _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())

        when (frame.cmd) {
            IdoV3Protocol.CMD_HEALTH_SYNC -> {
                val parsed = IdoV3Protocol.parseHealthSyncPayload(frame.payload)
                if (parsed != null) {
                    val now = System.currentTimeMillis()
                    if (parsed.isStart && parsed.dataSize > 0) {
                        appendCapabilityLine(
                            "V3 0x0004 (type=0x${"%02X".format(parsed.dataType)} items=${parsed.itemCount} head=${parsed.headSize} data=${parsed.dataSize} val=${parsed.latestValue}): $fullPayloadHex"
                        )
                    }
                    if (parsed.isStart && parsed.latestValue > 0) {
                        val cur = _watchInfo.value
                        _watchInfo.value = when (parsed.dataType) {
                            IdoV3Protocol.HEALTH_TYPE_HR -> cur.copy(
                                liveHeartRate = parsed.latestValue,
                                lastHrUpdatedEpoch = now,
                                lastHealthSyncEpoch = now
                            )
                            IdoV3Protocol.HEALTH_TYPE_SPO2 -> cur.copy(
                                liveSpo2 = parsed.latestValue,
                                lastSpo2UpdatedEpoch = now,
                                lastHealthSyncEpoch = now
                            )
                            IdoV3Protocol.HEALTH_TYPE_STRESS -> cur.copy(
                                liveStress = parsed.latestValue,
                                lastStressUpdatedEpoch = now,
                                lastHealthSyncEpoch = now
                            )
                            IdoV3Protocol.HEALTH_TYPE_SLEEP -> cur.copy(
                                sleepMinutes = parsed.latestValue,
                                lastSleepUpdatedEpoch = now,
                                lastHealthSyncEpoch = now
                            )
                            else -> cur
                        }
                    }
                }
                pendingHealthAck?.complete(parsed)
                pendingHealthAck = null
            }
            IdoV3Protocol.CMD_GET_FUNC_TABLE_V3 -> {
                appendCapabilityLine("V3 0x001A (Func Table V3, ${frame.payload.size} B, crcOk=${frame.crcValid}): $fullPayloadHex")
            }
            IdoV3Protocol.CMD_WRITE_DIAL_META -> {
                val parsed = IdoV3Protocol.parseScreenInfoPayload(frame.payload)
                if (parsed != null) {
                    _screenInfoSummary.value = parsed.summary
                    appendCapabilityLine("V3 0x0007 (Screen Info: ${parsed.summary}, v10=${parsed.isV10}, crcOk=${frame.crcValid}): $fullPayloadHex")
                } else {
                    appendCapabilityLine("V3 0x0007 (Screen Info, ${frame.payload.size} B, crcOk=${frame.crcValid}): $fullPayloadHex")
                }
            }
            IdoV3Protocol.CMD_GET_DIAL_LIST -> {
                val parsed = IdoV3Protocol.parseDialListPayload(frame.payload)
                if (parsed != null) {
                    _installedDials.value = parsed.dials
                    _dialListMaxSize.value = parsed.fileMaxSize
                    _hasFetchedDials.value = true
                    _dialListStatus.value = "Found ${parsed.dials.size} face(s) • max=${parsed.fileMaxSize} • v${parsed.version}"
                    appendCapabilityLine(
                        "V3 0x0006 (Dial List, ${frame.payload.size} B, crcOk=${frame.crcValid}): ${parsed.dials.joinToString(", ") { it.name }} (max=${parsed.fileMaxSize}) | $fullPayloadHex"
                    )
                    pendingDialListAck?.complete(parsed)
                    pendingDialListAck = null
                } else {
                    _dialListStatus.value = "Failed parsing V3 0x0006 dial list (${frame.payload.size} B)"
                    appendCapabilityLine("V3 0x0006 (Dial List RAW, ${frame.payload.size} B): $fullPayloadHex")
                    pendingDialListAck?.complete(null)
                    pendingDialListAck = null
                }
            }
            IdoV3Protocol.CMD_SET_DIAL -> {
                val parsed = IdoV3Protocol.parseSetDialPayload(frame.payload)
                if (parsed != null) {
                    _dialListStatus.value = if (parsed.isSuccess) {
                        when (parsed.operate) {
                            IdoV3Protocol.DIAL_OPERATE_DELETE -> "Deleted watch face ${parsed.fileName} (V3 0x0008 op=2)"
                            IdoV3Protocol.DIAL_OPERATE_SET -> "Switched active watch face to ${parsed.fileName}"
                            else -> "Watch accepted dial op=${parsed.operate} for ${parsed.fileName}"
                        }
                    } else {
                        "Dial op=${parsed.operate} failed: err=${parsed.errCode} (${parsed.fileName})"
                    }
                    pendingSetDialAck?.complete(parsed)
                    pendingSetDialAck = null
                }
            }
            IdoV3Protocol.CMD_SET_WALLPAPER_DIAL -> {
                val parsed = IdoV3Protocol.parseSetWallpaperDialPayload(frame.payload)
                if (parsed != null) {
                    _dialListStatus.value = if (parsed.isSuccess) {
                        "Wallpaper dial style applied (V3 0x0032 loc=${parsed.location})"
                    } else {
                        "Wallpaper dial style failed: err=${parsed.errCode}"
                    }
                    appendCapabilityLine("V3 0x0032 (Wallpaper Style ACK err=${parsed.errCode} loc=${parsed.location}): $fullPayloadHex")
                }
                pendingWallpaperStyleAck?.complete(parsed)
                pendingWallpaperStyleAck = null
            }
            IdoV3Protocol.CMD_GET_ALARMS -> {
                val parsed = IdoV3Protocol.parseGetAlarmsPayload(frame.payload)
                if (parsed != null) {
                    _watchAlarms.value = parsed.items
                    _hasFetchedAlarms.value = true
                    val activeSummary = parsed.items.filter { it.active }.joinToString(", ") {
                        "#${it.id}=${"%02d:%02d".format(it.hour, it.minute)}(${if (it.enabled) "ON" else "OFF"})"
                    }.ifEmpty { "none" }
                    appendCapabilityLine("V3 0x000F (Get Alarms, ${parsed.count} slots, crcOk=${frame.crcValid}): $activeSummary")
                } else {
                    appendCapabilityLine("V3 0x000F (Get Alarms RAW, ${frame.payload.size} B): $fullPayloadHex")
                }
                pendingGetAlarmsAck?.complete(parsed)
                pendingGetAlarmsAck = null
            }
            IdoV3Protocol.CMD_SET_ALARMS -> {
                val parsed = IdoV3Protocol.parseSetAlarmsPayload(frame.payload)
                val msg = if (parsed == null) {
                    "Watch Alarms V3 0x000E ACK: empty payload"
                } else if (parsed.isSuccess) {
                    "Watch Alarms V3 0x000E ACK: OK (status=0, crc=${if (frame.crcValid) "OK" else "BAD"})"
                } else {
                    "Watch Alarms V3 0x000E ACK: err=${parsed.statusCode} ($fullPayloadHex)"
                }
                Log.i(TAG, msg)
                appendCapabilityLine(msg)
                _audioDebugState.value = _audioDebugState.value.copy(
                    lastStatusNote = msg,
                    recentPackets = snapshotPacketLogs()
                )
                pendingSetAlarmsAck?.complete(parsed)
                pendingSetAlarmsAck = null
            }
            IdoV3Protocol.CMD_VOICE_REPLY_TXT -> {
                val parsed = IdoV3Protocol.parseVoiceReplyTxtPayload(frame.payload)
                val statusMsg = if (parsed == null) {
                    "Alexa V3 0x0016 ACK: empty payload"
                } else if (parsed.isSuccess) {
                    "Alexa V3 0x0016 ACK: OK (is_success=1, crc=${if (frame.crcValid) "OK" else "BAD"})"
                } else {
                    "Alexa V3 0x0016 ACK: status=${parsed.statusCode} ($fullPayloadHex)"
                }
                Log.i(TAG, statusMsg)
                appendCapabilityLine("V3 0x0016 (Voice Reply ACK, crcOk=${frame.crcValid}): $fullPayloadHex")
                _audioDebugState.value = _audioDebugState.value.copy(
                    lastStatusNote = statusMsg,
                    recentPackets = snapshotPacketLogs()
                )
                pendingVoiceReplyAck?.complete(parsed)
                pendingVoiceReplyAck = null
            }
        }
    }

    private fun handleBulkData(data: ByteArray) {
        if (data.isNotEmpty() && data[0] == IdoV3Protocol.START_BYTE) {
            v3BulkReassembler.accept(data)?.let { frame ->
                handleIncomingV3Frame(frame, AudioPacketSource.BULK)
            }
            return
        }
        if (isRecordingFromWatch || _audioDebugState.value.isManualCapture) {
            recordAudioChunk(data, AudioPacketSource.BULK)
        } else {
            // Log unexpected bulk packets even while idle so we can spot alternate voice triggers
            logPacketEntry(AudioPacketSource.BULK, data)
            val current = _audioDebugState.value
            val bulkHex = AudioUtils.toHexPreview(data, 32)
            _audioDebugState.value = current.copy(
                idleBulkPacketCount = current.idleBulkPacketCount + 1,
                lastStatusNote = if (current.idleBulkPacketCount == 0) {
                    "Idle bulk RX on 0x0AF2 (${data.size} B): $bulkHex"
                } else {
                    current.lastStatusNote
                },
                recentPackets = snapshotPacketLogs()
            )
            Log.d(TAG, "Idle bulk packet on 0x0AF2 (${data.size} B): $bulkHex")
        }
    }

    private fun recordAudioChunk(chunk: ByteArray, source: AudioPacketSource) {
        if (chunk.isEmpty()) return
        val now = System.currentTimeMillis()
        if (captureStartTimeMs == 0L) {
            captureStartTimeMs = now
        }

        val totalBytes: Int
        val packetCopy = chunk.copyOf()
        synchronized(watchAudioBuffer) {
            if (watchAudioBuffer.size() + packetCopy.size <= MAX_AUDIO_BYTES) {
                watchAudioBuffer.write(packetCopy)
                capturedPackets.add(packetCopy)
            }
            totalBytes = watchAudioBuffer.size()
        }

        logPacketEntry(source, packetCopy)

        val current = _audioDebugState.value
        val meterPayload = if (packetCopy.size > current.headerSkipPerPacket) {
            packetCopy.copyOfRange(current.headerSkipPerPacket, packetCopy.size)
        } else {
            ByteArray(0)
        }
        val pcmPreview = AudioUtils.decodeToPcm16Le(
            meterPayload,
            current.decodeMode,
            msbcDecoder = meterMsbcDecoder
        )
        val level = AudioUtils.computePcm16LeRmsLevel(pcmPreview)

        val isBulk = (source == AudioPacketSource.BULK)
        _audioDebugState.value = current.copy(
            streamState = AudioStreamState.RECORDING,
            bulkPacketCount = current.bulkPacketCount + if (isBulk) 1 else 0,
            bulkByteCount = current.bulkByteCount + if (isBulk) packetCopy.size else 0,
            normalPacketCount = current.normalPacketCount + if (!isBulk) 1 else 0,
            normalByteCount = current.normalByteCount + if (!isBulk) packetCopy.size else 0,
            totalCapturedBytes = totalBytes,
            captureDurationMs = (now - captureStartTimeMs).coerceAtLeast(0L),
            liveLevel = level,
            recentPackets = snapshotPacketLogs()
        )

        Log.d(TAG, "${source.tag} audio chunk: ${packetCopy.size} B (Total: $totalBytes B)")
        onWatchAudioChunkReceived?.invoke(packetCopy, source)
    }

    private fun logPacketEntry(source: AudioPacketSource, data: ByteArray) {
        logPacketEntryWithPrefix(source, AudioUtils.toHexPreview(data, 20), data.size)
    }

    private fun logPacketEntryWithPrefix(source: AudioPacketSource, preview: String, length: Int) {
        val now = System.currentTimeMillis()
        val elapsed = if (captureStartTimeMs > 0L) (now - captureStartTimeMs).coerceAtLeast(0L) else 0L
        val entry = AudioPacketLogEntry(
            timestampMs = now,
            elapsedMs = elapsed,
            source = source,
            length = length,
            hexPreview = preview
        )
        synchronized(packetLogEntries) {
            packetLogEntries.addFirst(entry)
            while (packetLogEntries.size > MAX_PACKET_LOGS) {
                packetLogEntries.removeLast()
            }
        }
    }

    private fun snapshotPacketLogs(): List<AudioPacketLogEntry> {
        synchronized(packetLogEntries) {
            return packetLogEntries.toList()
        }
    }

    private fun resetCaptureBuffers(keepLogs: Boolean = false) {
        synchronized(watchAudioBuffer) {
            watchAudioBuffer.reset()
            capturedPackets.clear()
        }
        meterMsbcDecoder.reset()
        captureStartTimeMs = System.currentTimeMillis()
        if (!keepLogs) {
            synchronized(packetLogEntries) {
                packetLogEntries.clear()
            }
        }
    }

    private var keepAliveJob: Job? = null

    private fun startKeepAlive() {
        stopKeepAlive()
        keepAliveJob = scope.launch {
            var tick = 0
            while (isActive && _connectionStatus.value == ConnectionStatus.CONNECTED) {
                delay(15000)
                if (_connectionStatus.value != ConnectionStatus.CONNECTED) break
                tick++
                enqueueCommand(IdoPacketEncoder.buildGetLiveData())
                if (tick % 4 == 0) {
                    enqueueCommand(IdoPacketEncoder.buildGetBatteryInfo())
                }
                if (tick % 20 == 0) { // ~5 min periodic V3 health history sync
                    syncHealthV3()
                }
            }
        }
    }

    private fun stopKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = null
    }

    private fun scheduleAutoReconnect() {
        autoReconnectJob?.cancel()
        autoReconnectJob = scope.launch {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastAddr = prefs.getString(KEY_LAST_DEVICE, null) ?: return@launch

            while (isActive && _connectionStatus.value == ConnectionStatus.DISCONNECTED && !isManualDisconnect) {
                delay(4000)
                if (_connectionStatus.value == ConnectionStatus.DISCONNECTED && !isManualDisconnect) {
                    val device = bluetoothAdapter?.getRemoteDevice(lastAddr)
                    if (device != null) {
                        Log.i(TAG, "Auto-reconnecting to $lastAddr...")
                        connect(device)
                        break
                    }
                }
            }
        }
    }

    private fun enableNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic?): Boolean {
        if (characteristic == null) return false
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(IdoGattAttributes.CLIENT_CHARACTERISTIC_CONFIG) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun handleIncomingPacket(data: ByteArray) {
        val hex = AudioUtils.toHexPreview(data, 24)
        Log.d(TAG, "Incoming packet on 0x0AF7 (${data.size} B): $hex")

        // 0. Intercept 0x05 0x03 notification chunk ACKs for flow-controlled multi-chunk banners
        if (data.size >= 4 && (data[0].toInt() and 0xFF) == 0x05 && (data[1].toInt() and 0xFF) == 0x03) {
            val serial = data[3].toInt() and 0xFF
            pendingNoticeAck?.complete(serial)
            pendingNoticeAck = null
            return
        }

        // 1. Intercept D1 watch-face transfer ACKs on 0x0AF7
        if (data.isNotEmpty() && data[0] == IdoBulkTransferManager.CMD_D1) {
            bulkTransferManager.onIncomingD1Ack(data)
            logPacketEntryWithPrefix(AudioPacketSource.CONTROL, "[D1] $hex", data.size)
            _audioDebugState.value = _audioDebugState.value.copy(
                lastStatusNote = "D1 ACK: $hex",
                recentPackets = snapshotPacketLogs()
            )
            return
        }

        // 2. Intercept & reassemble V3 (0x33 DA AD DA AD) frames on 0x0AF7
        if (data.isNotEmpty() && data[0] == IdoV3Protocol.START_BYTE) {
            logPacketEntryWithPrefix(AudioPacketSource.CONTROL, "[V3] $hex", data.size)
            _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())
            v3NormalReassembler.accept(data)?.let { frame ->
                handleIncomingV3Frame(frame, AudioPacketSource.NORMAL)
            }
            return
        }

        // 3. Log ALL non-keepalive packets (including 0x11, 0x12, 0x13) so Copy Hex captures Alexa & events in full
        val cmdByte = if (data.isNotEmpty()) data[0].toInt() and 0xFF else -1
        val keyByte = if (data.size >= 2) data[1].toInt() and 0xFF else -1
        val isRoutineKeepAlive = (cmdByte == 0x02 && (keyByte == 0xA0 || keyByte == 0x08 || keyByte == 0x05 || keyByte == 0x69))
        if (!isRoutineKeepAlive && !(cmdByte == 0x11 && keyByte == 0x02)) {
            val fullOrPreview = if (cmdByte == 0x11 || cmdByte == 0x12 || cmdByte == 0x13) {
                AudioUtils.toHexPreview(data, data.size)
            } else {
                hex
            }
            logPacketEntryWithPrefix(AudioPacketSource.CONTROL, "[0AF7] $fullOrPreview", data.size)
            _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())
        }

        // Capture func-table & MTU replies into the GATT/Capabilities Inspector dump
        if (cmdByte == 0x02 && (keyByte == 0x02 || keyByte == 0x07 || keyByte == 0xF0)) {
            if (keyByte == 0xF0 && data.size >= 5 && (data[2].toInt() and 0xFF) == 0) {
                val txMax = (data[3].toInt() and 0xFF) or ((data[4].toInt() and 0xFF) shl 8)
                if (txMax > 3) {
                    f0TxMaxBytes = txMax
                }
            }
            val label = when (keyByte) {
                0x02 -> "GET 02 02 (Func Table Base)"
                0x07 -> "GET 02 07 (Func Table Ex)"
                else -> "GET 02 F0 (MTU/PHY, txMax=$f0TxMaxBytes)"
            }
            appendCapabilityLine("$label: ${AudioUtils.toHexPreview(data, data.size)}")
        }

        val result = IdoPacketDecoder.decodePacket(data, _watchInfo.value)
        val current = _watchInfo.value

        when (result) {
            is IdoPacketDecoder.DecodeResult.DeviceInfoUpdate -> {
                _watchInfo.value = current.copy(
                    deviceId = result.deviceId,
                    firmwareVersion = result.firmwareVer,
                    batteryPercent = result.batteryPercent,
                    isCharging = result.isCharging,
                    isLowPower = result.isLowPower
                )
            }
            is IdoPacketDecoder.DecodeResult.BatteryUpdate -> {
                _watchInfo.value = current.copy(
                    batteryMv = result.voltageMv,
                    batteryPercent = result.batteryPercent,
                    isCharging = result.isCharging,
                    isLowPower = result.isLowPower
                )
            }
            is IdoPacketDecoder.DecodeResult.LiveDataUpdate -> {
                val now = System.currentTimeMillis()
                _watchInfo.value = current.copy(
                    liveSteps = result.steps,
                    liveHeartRate = result.heartRate,
                    liveCalories = result.calories,
                    liveDistanceMeters = result.distanceMeters,
                    lastHrUpdatedEpoch = if (result.heartRate != current.liveHeartRate && result.heartRate > 0) now else current.lastHrUpdatedEpoch
                )
            }
            is IdoPacketDecoder.DecodeResult.Spo2Update -> {
                _watchInfo.value = current.copy(liveSpo2 = result.percent, lastSpo2UpdatedEpoch = System.currentTimeMillis())
            }
            is IdoPacketDecoder.DecodeResult.StressUpdate -> {
                _watchInfo.value = current.copy(liveStress = result.level, lastStressUpdatedEpoch = System.currentTimeMillis())
            }
            is IdoPacketDecoder.DecodeResult.SleepUpdate -> {
                _watchInfo.value = current.copy(sleepMinutes = result.totalMinutes, lastSleepUpdatedEpoch = System.currentTimeMillis())
            }
            is IdoPacketDecoder.DecodeResult.MusicControlEvent -> {
                Log.i(TAG, "Watch music control event: action=${result.action}")
                onMusicControlEvent?.invoke(result.action)
            }
            is IdoPacketDecoder.DecodeResult.CallControlEvent -> {
                Log.i(TAG, "Watch call control event: answer=${result.answer}")
                onCallControlEvent?.invoke(result.answer)
            }
            is IdoPacketDecoder.DecodeResult.CameraShutterTriggered -> {
                Log.i(TAG, "Watch camera shutter triggered!")
                onCameraShutterTriggered?.invoke()
            }
            is IdoPacketDecoder.DecodeResult.BindResult -> {
                if (result.success) {
                    _watchInfo.value = current.copy(
                        isPaired = true,
                        lastSyncStatus = "Paired & Bonded!"
                    )
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_PAIRED_PREFIX + current.deviceAddress, true).apply()
                    onStatusMessage?.invoke("Watch Paired Successfully!")
                    syncWatch()
                }
            }
            is IdoPacketDecoder.DecodeResult.TimeSyncAck -> {
                _watchInfo.value = current.copy(lastSyncStatus = "Time Synchronized!")
                onStatusMessage?.invoke("Time Synchronized!")
            }
            is IdoPacketDecoder.DecodeResult.FindPhoneTriggered -> {
                Log.i(TAG, "FindPhone START RX: $hex")
                appendCapabilityLine("FindPhone START RX: $hex")
                onFindPhoneRequested?.invoke()
            }
            is IdoPacketDecoder.DecodeResult.FindPhoneStopped -> {
                Log.i(TAG, "FindPhone STOP RX: $hex")
                appendCapabilityLine("FindPhone STOP RX: $hex")
                onFindPhoneStopped?.invoke()
            }
            is IdoPacketDecoder.DecodeResult.FindPhoneToggled -> {
                Log.i(TAG, "FindPhone TOGGLE RX: $hex")
                appendCapabilityLine("FindPhone TOGGLE RX: $hex")
                onFindPhoneToggled?.invoke()
            }
            is IdoPacketDecoder.DecodeResult.DataUpdateNotify -> {
                // Echo incoming 07 40 frame as ACK (per official VeryFit logcats).
                // Per IDODeviceControlDataUpdate.md: data_type == 5 means "Exited Alexa recognition process".
                val dataType = result.payload.getOrNull(2)?.toInt()?.and(0xFF) ?: 0
                enqueueCommand(result.payload.copyOf())
                if (dataType == 0x05) {
                    Log.i(TAG, "Watch exited Alexa recognition (07 40 05)")
                    isRecordingFromWatch = false
                    _audioDebugState.value = _audioDebugState.value.copy(
                        lastStatusNote = "Watch exited Alexa (07 40 05)"
                    )
                } else {
                    Log.d(TAG, "Watch DataUpdateNotify (type=$dataType): refreshing live telemetry")
                    enqueueCommand(IdoPacketEncoder.buildGetLiveData())
                    syncHealthV3()
                }
            }
            is IdoPacketDecoder.DecodeResult.VoiceProtocolEvent -> {
                val payload = result.payload
                when (result.key) {
                    0x10 -> {
                        // VBUS_EVT_VOICE_BLE_GET_PHONE_LOGIN_STATE (7630): reply log_state=0 (logged in / ready)
                        isRecordingFromWatch = false
                        lastVoiceStopSentMs = 0L
                        val loginReply = IdoPacketEncoder.buildAlexaLoginStateReply(logState = 0x00)
                        enqueueCommand(loginReply)
                        _audioDebugState.value = _audioDebugState.value.copy(
                            lastStatusNote = "Replied 11 10 00 (logged in) — listening for 11 02 mSBC...",
                            recentPackets = snapshotPacketLogs()
                        )
                        onVoiceAssistantTriggered?.invoke(result.key, payload)
                    }
                    0x02 -> {
                        // Hardware-verified boAt Xtend (ID206) live mic stream:
                        // 11 02 <seq:u8> <len:u16 LE> <57B mSBC frames (AD 00 00 ...)>
                        if (!isRecordingFromWatch) {
                            Log.i(TAG, "WATCH MIC START (0x11 0x02 mSBC stream detected!)")
                            resetCaptureBuffers(keepLogs = true)
                            isRecordingFromWatch = true
                            _audioDebugState.value = _audioDebugState.value.copy(
                                streamState = AudioStreamState.RECORDING,
                                isManualCapture = false,
                                bulkPacketCount = 0,
                                bulkByteCount = 0,
                                normalPacketCount = 0,
                                normalByteCount = 0,
                                totalCapturedBytes = 0,
                                captureDurationMs = 0L,
                                liveLevel = 0f,
                                formatHint = "mSBC 16kHz mono stream active...",
                                lastStatusNote = "0x11 0x02 mSBC streaming from watch mic",
                                recentPackets = snapshotPacketLogs()
                            )
                            _watchInfo.value = current.copy(lastSyncStatus = "Watch Mic: Listening (mSBC)...")
                            onWatchVoiceStatus?.invoke("Listening to watch mic (mSBC)...")
                            onWatchAudioStreamStart?.invoke()
                            onVoiceAssistantTriggered?.invoke(result.key, payload)
                        }
                        if (payload.size > 5) {
                            val declaredLen = (payload[3].toInt() and 0xFF) or ((payload[4].toInt() and 0xFF) shl 8)
                            val endOffset = if (declaredLen > 0 && 5 + declaredLen <= payload.size) {
                                5 + declaredLen
                            } else {
                                payload.size
                            }
                            recordAudioChunk(payload.copyOfRange(5, endOffset), AudioPacketSource.NORMAL)
                        }
                    }
                    0x03 -> {
                        // Watch end-of-utterance: 11 03 <lastSeq:u8> 01 (watch retries every ~500ms until 11 08)
                        val now = System.currentTimeMillis()
                        if (isRecordingFromWatch) {
                            isRecordingFromWatch = false
                            lastVoiceStopSentMs = now
                            enqueueCommand(IdoPacketEncoder.buildVoiceStopReceive())

                            val audioBytes: ByteArray
                            synchronized(watchAudioBuffer) {
                                audioBytes = watchAudioBuffer.toByteArray()
                            }
                            val elapsed = if (captureStartTimeMs > 0L) (now - captureStartTimeMs).coerceAtLeast(0L) else 0L
                            val debugOnly = _audioDebugState.value.debugOnlyMode
                            val hint = AudioUtils.detectFormatHint(audioBytes)
                            Log.i(TAG, "WATCH MIC STOP (0x11 0x03): captured ${audioBytes.size} B | $hint")
                            _audioDebugState.value = _audioDebugState.value.copy(
                                streamState = if (audioBytes.isNotEmpty()) AudioStreamState.COMPLETE else AudioStreamState.IDLE,
                                isManualCapture = false,
                                totalCapturedBytes = audioBytes.size,
                                captureDurationMs = elapsed,
                                liveLevel = 0f,
                                formatHint = hint,
                                lastStatusNote = if (debugOnly) {
                                    "Captured ${audioBytes.size} B — $hint (Debug mode)"
                                } else {
                                    "Captured ${audioBytes.size} B — decoding mSBC & asking Gemini..."
                                },
                                recentPackets = snapshotPacketLogs()
                            )
                            _watchInfo.value = current.copy(
                                lastSyncStatus = if (debugOnly) "Watch Mic: ${audioBytes.size} B" else "Watch Mic: Thinking..."
                            )
                            onWatchVoiceStatus?.invoke(
                                if (debugOnly) "Captured ${audioBytes.size} B (Debug Only)" else "Thinking... (Querying Gemini)"
                            )
                            onWatchAudioReceived?.invoke(audioBytes)
                            onVoiceAssistantTriggered?.invoke(result.key, payload)
                        } else if (now - lastVoiceStopSentMs > 1500L) {
                            lastVoiceStopSentMs = now
                            enqueueCommand(IdoPacketEncoder.buildVoiceStopReceive())
                        }
                    }
                    else -> {
                        val fullHex = AudioUtils.toHexPreview(payload, payload.size)
                        Log.i(TAG, "Watch voice/Alexa 0x11 event: key=0x${"%02X".format(result.key)} hex=$fullHex")
                        _audioDebugState.value = _audioDebugState.value.copy(
                            lastStatusNote = "Voice 0x11 RX: $fullHex",
                            recentPackets = snapshotPacketLogs()
                        )
                        onVoiceAssistantTriggered?.invoke(result.key, payload)
                    }
                }
            }
            is IdoPacketDecoder.DecodeResult.AlexaConfigAck -> {
                val fullHex = AudioUtils.toHexPreview(result.payload, result.payload.size)
                Log.d(TAG, "Watch 0x12/0x13 ACK: key=0x${"%02X".format(result.key)} hex=$fullHex")
            }
            is IdoPacketDecoder.DecodeResult.VoiceAssistantTriggered -> {
                val key = result.key
                val payload = result.payload
                Log.i(TAG, "Watch Voice Assistant event: key=0x${"%02X".format(key)}, len=${payload.size}")

                when (key) {
                    0x01 -> { // User opened Voice Assistant / pressed watch button to speak
                        Log.i(TAG, "WATCH MIC START: User activated mic on watch!")
                        enqueueCommand(IdoPacketEncoder.buildAlexaVoiceAck(0x01))
                        resetCaptureBuffers(keepLogs = true)
                        logPacketEntry(AudioPacketSource.CONTROL, payload)
                        isRecordingFromWatch = true
                        val debugState = _audioDebugState.value
                        _audioDebugState.value = debugState.copy(
                            streamState = AudioStreamState.RECORDING,
                            isManualCapture = false,
                            bulkPacketCount = 0,
                            bulkByteCount = 0,
                            normalPacketCount = 0,
                            normalByteCount = 0,
                            totalCapturedBytes = 0,
                            captureDurationMs = 0L,
                            liveLevel = 0f,
                            formatHint = "Listening for watch mic packets...",
                            lastStatusNote = "0x12 0x01 received — streaming",
                            recentPackets = snapshotPacketLogs()
                        )
                        _watchInfo.value = current.copy(lastSyncStatus = "Watch Mic: Listening...")
                        onWatchVoiceStatus?.invoke("Listening to watch microphone...")
                        onWatchAudioStreamStart?.invoke()
                        onVoiceAssistantTriggered?.invoke(key, payload)
                    }
                    0x02 -> { // Voice audio chunk on normal pipe
                        enqueueCommand(IdoPacketEncoder.buildAlexaVoiceAck(0x02))
                        if (payload.size > 2 && (isRecordingFromWatch || _audioDebugState.value.isManualCapture)) {
                            recordAudioChunk(payload.copyOfRange(2, payload.size), AudioPacketSource.NORMAL)
                        } else {
                            logPacketEntry(AudioPacketSource.NORMAL, payload)
                            _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())
                        }
                    }
                    0x03 -> { // User finished speaking / released watch button
                        Log.i(TAG, "WATCH MIC STOP: User finished speaking into watch.")
                        enqueueCommand(IdoPacketEncoder.buildAlexaVoiceAck(0x03))
                        val debugOnly = _audioDebugState.value.debugOnlyMode
                        isRecordingFromWatch = false
                        logPacketEntry(AudioPacketSource.CONTROL, payload)

                        val audioBytes: ByteArray
                        synchronized(watchAudioBuffer) {
                            audioBytes = watchAudioBuffer.toByteArray()
                        }
                        val elapsed = if (captureStartTimeMs > 0L) (System.currentTimeMillis() - captureStartTimeMs).coerceAtLeast(0L) else 0L
                        _audioDebugState.value = _audioDebugState.value.copy(
                            streamState = if (audioBytes.isNotEmpty()) AudioStreamState.COMPLETE else AudioStreamState.IDLE,
                            isManualCapture = false,
                            totalCapturedBytes = audioBytes.size,
                            captureDurationMs = elapsed,
                            liveLevel = 0f,
                            formatHint = AudioUtils.detectFormatHint(audioBytes),
                            lastStatusNote = if (debugOnly) {
                                "Captured ${audioBytes.size} B (Debug mode — Gemini skipped)"
                            } else {
                                "Captured ${audioBytes.size} B — sending to Gemini..."
                            },
                            recentPackets = snapshotPacketLogs()
                        )
                        _watchInfo.value = current.copy(
                            lastSyncStatus = if (debugOnly) "Watch Mic: Captured ${audioBytes.size} B" else "Watch Mic: Thinking..."
                        )
                        onWatchVoiceStatus?.invoke(
                            if (debugOnly) "Captured ${audioBytes.size} B (Debug Only)" else "Thinking... (Querying Gemini)"
                        )

                        Log.i(TAG, "Total audio captured from watch mic: ${audioBytes.size} bytes")
                        onWatchAudioReceived?.invoke(audioBytes)
                        onVoiceAssistantTriggered?.invoke(key, payload)
                    }
                    else -> {
                        Log.d(TAG, "Ignored watch voice event key: 0x${"%02X".format(key)}")
                        logPacketEntry(AudioPacketSource.CONTROL, payload)
                        _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())
                    }
                }
            }
            else -> {}
        }
    }

    private fun clearWriteQueue() {
        synchronized(writeQueue) {
            while (writeQueue.isNotEmpty()) {
                writeQueue.poll()?.ack?.complete(false)
            }
            isWriting = false
            writeStartedAtMs = 0L
            pendingWriteAck?.complete(false)
            pendingWriteAck = null
        }
    }

    private fun releaseStaleWriteLockLocked() {
        val started = writeStartedAtMs
        if (isWriting && started > 0L && (System.currentTimeMillis() - started) > WRITE_LOCK_TIMEOUT_MS) {
            Log.w(TAG, "Write lock stale for >${WRITE_LOCK_TIMEOUT_MS}ms — releasing lock to prevent deadlock")
            isWriting = false
            writeStartedAtMs = 0L
            val stale = pendingWriteAck
            pendingWriteAck = null
            stale?.complete(false)
        }
    }

    fun enqueueCommand(packet: ByteArray) {
        synchronized(writeQueue) {
            releaseStaleWriteLockLocked()
            writeQueue.add(PendingWrite(packet, null))
            if (!isWriting) {
                processQueue()
            }
        }
    }

    private fun processQueue() {
        synchronized(writeQueue) {
            releaseStaleWriteLockLocked()
            if (writeQueue.isEmpty() || isWriting) return
            val next = writeQueue.peek() ?: return
            val gatt = bluetoothGatt ?: return
            val char = writeCharNormal ?: return
            writeQueue.poll()

            val nextPacket = next.bytes
            isWriting = true
            writeStartedAtMs = System.currentTimeMillis()
            pendingWriteAck = next.ack
            val success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(char, nextPacket, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                char.value = nextPacket
                char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(char)
            }

            // Log TX control frames (D1 non-data, V3, 0x11) uniformly from the single FIFO writer
            val b0 = nextPacket.getOrNull(0)?.toInt()?.and(0xFF) ?: -1
            val b1 = nextPacket.getOrNull(1)?.toInt()?.and(0xFF) ?: -1
            if ((b0 == 0xD1 && b1 != 0x02) || b0 == 0x33 || b0 == 0x11) {
                val tag = if (success) "[TX 0AF6]" else "[TX FAIL 0AF6]"
                logPacketEntryWithPrefix(
                    AudioPacketSource.CONTROL,
                    "$tag ${AudioUtils.toHexPreview(nextPacket, nextPacket.size)}",
                    nextPacket.size
                )
                _audioDebugState.value = _audioDebugState.value.copy(recentPackets = snapshotPacketLogs())
            }

            if (!success) {
                Log.w(TAG, "GATT writeCharacteristic returned false, clearing write lock")
                val failedAck = pendingWriteAck
                pendingWriteAck = null
                isWriting = false
                writeStartedAtMs = 0L
                failedAck?.complete(false)
                scope.launch {
                    delay(60)
                    processQueue()
                }
            }
        }
    }

    /**
     * Pair/Bind Watch: Prompts checkmark on the boAt Xtend screen.
     */
    fun pairWatch() {
        Log.i(TAG, "Sending BIND_START (04 01 F1...)")
        enqueueCommand(IdoPacketEncoder.buildBindStart())
        _watchInfo.value = _watchInfo.value.copy(lastSyncStatus = "Pairing prompt sent to watch screen...")
    }

    /**
     * Unbind watch
     */
    fun unbindWatch() {
        enqueueCommand(IdoPacketEncoder.buildUnbind())
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PAIRED_PREFIX + _watchInfo.value.deviceAddress, false).apply()
        _watchInfo.value = _watchInfo.value.copy(isPaired = false)
    }

    /**
     * Sync routine: Time, continuous HR, weather switch, Alexa ready handshake, device info, battery, steps, live activity, heart rate
     */
    fun syncWatch(continuousHr: Boolean = true, weatherEnabled: Boolean = true) {
        _watchInfo.value = _watchInfo.value.copy(
            lastSyncEpoch = System.currentTimeMillis(),
            lastSyncStatus = "Syncing..."
        )
        // Required VeryFit connect prelude so V3 commands (dial list, switch, func table, 0x0004 health) respond
        IdoV3Protocol.buildConnectPrelude(seqFuncTableV3 = nextV3Seq()).forEach { enqueueCommand(it) }
        enqueueCommand(IdoV3Protocol.buildGetScreenInfo(seq = nextV3Seq()))
        enqueueCommand(IdoPacketEncoder.buildSetTime())
        enqueueCommand(IdoPacketEncoder.buildSetContinuousHeartRate(continuousHr))
        enqueueCommand(IdoPacketEncoder.buildSetWeatherSwitch(weatherEnabled))
        enqueueCommand(IdoPacketEncoder.buildGetBatteryInfo())
        enqueueCommand(IdoPacketEncoder.buildGetLiveData())
        syncHealthV3()
        scope.launch { fetchWatchAlarms() }
    }

    /**
     * Verified iDO V3 `0x0004` health history sync over `0x0AF6`/`0x0AF7`.
     * Replaces unimplemented/silent V2 polls (`02 09`, `02 0A`, `02 0B`, `02 08`).
     * Pulls HR (`0x03`), SpO2 (`0x01`), Stress/Pressure (`0x02`), and Sleep (`0x07`) via START -> STOP.
     */
    fun syncHealthV3() {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED || isHealthSyncRunning) return@launch
            isHealthSyncRunning = true
            val types = listOf(
                IdoV3Protocol.HEALTH_TYPE_HR to "HR",
                IdoV3Protocol.HEALTH_TYPE_SPO2 to "SpO2",
                IdoV3Protocol.HEALTH_TYPE_STRESS to "Stress",
                IdoV3Protocol.HEALTH_TYPE_SLEEP to "Sleep"
            )
            var updatedCount = 0
            try {
                for ((dataType, label) in types) {
                    if (_connectionStatus.value != ConnectionStatus.CONNECTED) break
                    val startReq = IdoV3Protocol.buildHealthSyncRequest(
                        seq = nextV3Seq(),
                        operate = IdoV3Protocol.HEALTH_OPERATE_START,
                        dataType = dataType
                    )
                    val startDeferred = CompletableDeferred<HealthSyncReply?>()
                    pendingHealthAck = startDeferred
                    val sentStart = writeNormalSuspended(startReq)
                    if (sentStart) {
                        val reply = withTimeoutOrNull(3000L) { startDeferred.await() }
                        if (reply != null && reply.latestValue > 0) {
                            updatedCount++
                            Log.i(TAG, "V3 0x0004 $label synced: latest=${reply.latestValue} avg=${reply.averageValue} samples=${reply.sampleCount}")
                        }
                    }
                    if (pendingHealthAck === startDeferred) pendingHealthAck = null

                    // Always send matching STOP so the watch closes its sync session cleanly
                    val stopReq = IdoV3Protocol.buildHealthSyncRequest(
                        seq = nextV3Seq(),
                        operate = IdoV3Protocol.HEALTH_OPERATE_STOP,
                        dataType = dataType
                    )
                    val stopDeferred = CompletableDeferred<HealthSyncReply?>()
                    pendingHealthAck = stopDeferred
                    if (writeNormalSuspended(stopReq)) {
                        withTimeoutOrNull(2000L) { stopDeferred.await() }
                    }
                    if (pendingHealthAck === stopDeferred) pendingHealthAck = null
                    delay(80)
                }
                val now = System.currentTimeMillis()
                _watchInfo.value = _watchInfo.value.copy(
                    lastHealthSyncEpoch = now,
                    lastSyncStatus = if (updatedCount > 0) {
                        "Synced ($updatedCount V3 metric(s) updated)"
                    } else {
                        "Synced (no new V3 samples yet)"
                    }
                )
            } finally {
                pendingHealthAck = null
                isHealthSyncRunning = false
            }
        }
    }

    /**
     * Re-runs GATT service discovery and re-reads all readable characteristics + capability tables.
     * Clears any stale BLE write lock first so refresh cannot wedge 0x0AF6 writes.
     */
    fun refreshGattDump() {
        val gatt = bluetoothGatt ?: return
        clearWriteQueue()
        capabilityLines.clear()
        gatt.discoverServices()
    }

    /**
     * Fetches the installed watch faces from the watch using verified V3 `0x0006`.
     * Automatically sends the V3 connect prelude first if needed.
     */
    fun fetchWatchFaces() {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED) {
                _dialListStatus.value = "Connect watch first to fetch watch faces"
                return@launch
            }
            _isFetchingDials.value = true
            _dialListStatus.value = "Querying watch faces (V3 0x0006)..."
            val deferred = CompletableDeferred<WatchDialList?>()
            pendingDialListAck = deferred
            try {
                // Ensure connect prelude ran before querying V3 dial list
                IdoV3Protocol.buildConnectPrelude(seqFuncTableV3 = nextV3Seq()).forEach {
                    writeNormalSuspended(it)
                    delay(40)
                }
                writeNormalSuspended(IdoV3Protocol.buildGetScreenInfo(nextV3Seq()))
                delay(40)
                val req = IdoV3Protocol.buildGetDialList(nextV3Seq())
                val sent = writeNormalSuspended(req)
                if (!sent) {
                    _dialListStatus.value = "Failed writing V3 0x0006 request"
                    return@launch
                }
                val result = withTimeoutOrNull(4500L) { deferred.await() }
                if (result == null && pendingDialListAck === deferred) {
                    _dialListStatus.value = "No V3 0x0006 reply from watch (timeout)"
                }
            } finally {
                if (pendingDialListAck === deferred) {
                    pendingDialListAck = null
                }
                _isFetchingDials.value = false
            }
        }
    }

    /**
     * Switches the active watch face using verified V3 `0x0008` (`operate = 1`).
     */
    fun switchWatchFace(name: String) {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED || name.isBlank()) return@launch
            _dialListStatus.value = "Switching to $name (V3 0x0008)..."
            val deferred = CompletableDeferred<WatchDialSetResult?>()
            pendingSetDialAck = deferred
            try {
                val req = IdoV3Protocol.buildSetDial(nextV3Seq(), name, IdoV3Protocol.DIAL_OPERATE_SET)
                if (!writeNormalSuspended(req)) {
                    _dialListStatus.value = "Failed writing V3 0x0008 switch command"
                    return@launch
                }
                val reply = withTimeoutOrNull(4000L) { deferred.await() }
                if (reply == null) {
                    _dialListStatus.value = "No V3 0x0008 ACK for $name (timeout)"
                } else if (reply.isSuccess) {
                    onStatusMessage?.invoke("Switched watch face to $name (check screen)")
                } else {
                    onStatusMessage?.invoke("Switch failed (err=${reply.errCode})")
                }
            } finally {
                if (pendingSetDialAck === deferred) {
                    pendingSetDialAck = null
                }
            }
        }
    }

    /**
     * Deletes an installed custom watch face using official iDO V3 `0x0008` (`operate = 2`)
     * and automatically refreshes the dial list (`V3 0x0006`) on success.
     */
    fun deleteWatchFace(name: String) {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED || name.isBlank()) return@launch
            if (name.startsWith("local_", ignoreCase = true)) {
                _dialListStatus.value = "Refused: $name is a built-in watch face"
                return@launch
            }
            _dialListStatus.value = "Deleting $name (V3 0x0008 op=2)..."
            val deferred = CompletableDeferred<WatchDialSetResult?>()
            pendingSetDialAck = deferred
            try {
                val req = IdoV3Protocol.buildSetDial(nextV3Seq(), name, IdoV3Protocol.DIAL_OPERATE_DELETE)
                if (!writeNormalSuspended(req)) {
                    _dialListStatus.value = "Failed writing V3 0x0008 delete command"
                    return@launch
                }
                val reply = withTimeoutOrNull(4000L) { deferred.await() }
                if (reply == null) {
                    _dialListStatus.value = "No V3 0x0008 delete ACK for $name (timeout)"
                } else if (reply.isSuccess) {
                    onStatusMessage?.invoke("Deleted $name — refreshing list...")
                    delay(350)
                    fetchWatchFaces()
                } else {
                    onStatusMessage?.invoke("Delete failed (err=${reply.errCode}) for $name")
                }
            } finally {
                if (pendingSetDialAck === deferred) {
                    pendingSetDialAck = null
                }
            }
        }
    }

    fun setRaiseToWake(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetRaiseToWake(enabled))
    }

    fun setMusicControl(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetMusicControl(enabled))
    }

    fun setDisplayBrightness(levelPercent: Int, autoNightEnabled: Boolean = false) {
        enqueueCommand(IdoPacketEncoder.buildSetDisplayBrightness(levelPercent, autoNightEnabled = autoNightEnabled))
    }

    fun setScreenTimeout(@Suppress("UNUSED_PARAMETER") seconds: Int) {
        Log.w(TAG, "Blocked setScreenTimeout: 0x03 0x27 is FACTORY DEFAULT (VBUS 115) on iDO/A200")
        onStatusMessage?.invoke("Screen timeout disabled for safety (0x03 0x27 is Factory Default)")
    }

    fun setUnits(isMetric: Boolean, is24Hour: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetUnits(isMetric, is24Hour))
    }

    fun setWristHand(isLeftHand: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetWristHand(isLeftHand))
    }

    fun setStepGoal(targetSteps: Int) {
        enqueueCommand(IdoPacketEncoder.buildSetStepGoal(targetSteps))
    }

    fun setContinuousSpo2(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetContinuousSpo2(enabled))
        if (enabled) syncHealthV3()
    }

    fun setStressMonitoring(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetStressMonitoring(enabled))
        if (enabled) syncHealthV3()
    }

    fun setHeartRateWarning(
        @Suppress("UNUSED_PARAMETER") enabled: Boolean,
        @Suppress("UNUSED_PARAMETER") maxBpm: Int = 180,
        @Suppress("UNUSED_PARAMETER") minBpm: Int = 45
    ) {
        Log.w(TAG, "Blocked setHeartRateWarning: 0x03 0x30 is protocol_set_notice on boAt Xtend")
        onStatusMessage?.invoke("HR warning disabled (0x03 0x30 controls watch notifications)")
    }

    fun setSedentaryReminder(
        enabled: Boolean,
        intervalMinutes: Int = 60,
        startHour: Int = 9,
        startMin: Int = 0,
        endHour: Int = 21,
        endMin: Int = 0
    ) {
        enqueueCommand(
            IdoPacketEncoder.buildSetSedentaryReminder(
                enabled = enabled,
                intervalMinutes = intervalMinutes,
                startHour = startHour,
                startMin = startMin,
                endHour = endHour,
                endMin = endMin
            )
        )
    }

    fun setDrinkWaterReminder(
        enabled: Boolean,
        intervalMinutes: Int = 90,
        startHour: Int = 8,
        startMin: Int = 0,
        endHour: Int = 22,
        endMin: Int = 0
    ) {
        enqueueCommand(
            IdoPacketEncoder.buildSetDrinkWaterReminder(
                enabled = enabled,
                intervalMinutes = intervalMinutes,
                startHour = startHour,
                startMin = startMin,
                endHour = endHour,
                endMin = endMin
            )
        )
    }

    fun setDoNotDisturb(
        enabled: Boolean,
        startHour: Int = 22,
        startMin: Int = 0,
        endHour: Int = 7,
        endMin: Int = 0
    ) {
        enqueueCommand(IdoPacketEncoder.buildSetDoNotDisturb(enabled, startHour, startMin, endHour, endMin))
    }

    suspend fun fetchWatchAlarms(timeoutMs: Long = 4000L): WatchAlarmList? {
        if (_connectionStatus.value != ConnectionStatus.CONNECTED) return null
        val deferred = CompletableDeferred<WatchAlarmList?>()
        pendingGetAlarmsAck = deferred
        return try {
            val req = IdoV3Protocol.buildGetAlarms(seq = nextV3Seq(), flag = 0)
            if (!writeNormalSuspended(req, timeoutMs = 2500L)) {
                return null
            }
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            if (pendingGetAlarmsAck === deferred) pendingGetAlarmsAck = null
        }
    }

    suspend fun setWatchAlarmsV3(alarms: List<WatchAlarmItem>, timeoutMs: Long = 4500L): WatchAlarmSetResult? {
        if (_connectionStatus.value != ConnectionStatus.CONNECTED) return null
        val frame = IdoV3Protocol.buildSetAlarms(seq = nextV3Seq(), alarms = alarms, version = 0)
        val chunks = IdoV3Protocol.splitFrameForTx(frame, negotiatedMtu, f0TxMaxBytes)
        for (attempt in 0..1) {
            val deferred = CompletableDeferred<WatchAlarmSetResult?>()
            pendingSetAlarmsAck = deferred
            try {
                var allSent = true
                for ((idx, chunk) in chunks.withIndex()) {
                    if (_connectionStatus.value != ConnectionStatus.CONNECTED) {
                        allSent = false
                        break
                    }
                    if (!writeNormalSuspended(chunk, timeoutMs = 2500L)) {
                        allSent = false
                        break
                    }
                    if (idx < chunks.lastIndex) delay(20)
                }
                if (!allSent) continue
                val ack = withTimeoutOrNull(timeoutMs) { deferred.await() }
                if (ack != null) {
                    if (ack.isSuccess) {
                        _watchAlarms.value = alarms
                    }
                    return ack
                }
            } finally {
                if (pendingSetAlarmsAck === deferred) pendingSetAlarmsAck = null
            }
            if (attempt == 0) delay(250L)
        }
        return null
    }

    suspend fun updateAlarmSlotV3(
        index: Int,
        enabled: Boolean,
        hour: Int,
        minute: Int,
        repeatMask: Int = 0x7F,
        name: String = ""
    ): WatchAlarmSetResult? {
        if (!_hasFetchedAlarms.value) {
            fetchWatchAlarms()
        }
        val slotId = (index + 1).coerceIn(1, IdoV3Protocol.ALARM_SLOT_COUNT)
        val currentMap = _watchAlarms.value.associateBy { it.id }.toMutableMap()
        val existing = currentMap[slotId]
        currentMap[slotId] = WatchAlarmItem(
            id = slotId,
            active = true,
            enabled = enabled,
            type = existing?.type ?: 0,
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            repeatDaysMask = repeatMask and 0x7F,
            snoozeDuration = existing?.snoozeDuration ?: 0,
            delayMin = existing?.delayMin?.takeIf { it > 0 } ?: 10,
            repeatTimes = existing?.repeatTimes ?: 0,
            shockOnOff = existing?.shockOnOff ?: 1,
            name = name.ifBlank { existing?.name.orEmpty() }
        )
        val merged = (1..IdoV3Protocol.ALARM_SLOT_COUNT).map { id ->
            currentMap[id] ?: WatchAlarmItem(id = id, active = false)
        }
        return setWatchAlarmsV3(merged)
    }

    fun setAlarm(index: Int, enabled: Boolean, hour: Int, minute: Int, repeatMask: Int = 0x7F) {
        scope.launch {
            val res = updateAlarmSlotV3(index, enabled, hour, minute, repeatMask)
            if (res?.isSuccess == true) {
                onStatusMessage?.invoke("Watch alarm #${index + 1} saved (V3 0x000E OK)")
            } else {
                onStatusMessage?.invoke("Watch alarm update failed (${res?.statusCode ?: "no ACK"})")
            }
        }
    }

    fun setAntiLost(@Suppress("UNUSED_PARAMETER") enabled: Boolean) {
        Log.w(TAG, "Blocked setAntiLost: 0x03 0x22 is Wrist L/R orientation on iDO/A200")
        onStatusMessage?.invoke("Anti-lost disabled (0x03 0x22 is Wrist L/R on ID206/A200)")
    }

    fun setCameraMode(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetCameraMode(enabled))
    }

    fun pushMusicPlaybackState(isPlaying: Boolean, title: String) {
        enqueueCommand(IdoPacketEncoder.buildMusicPlaybackState(isPlaying, title))
    }

    fun stopFindPhone() {
        if (_connectionStatus.value == ConnectionStatus.CONNECTED) {
            enqueueCommand(IdoPacketEncoder.buildFindPhoneStop())
        }
    }

    fun stopFindWatch() {
        if (_connectionStatus.value == ConnectionStatus.CONNECTED) {
            enqueueCommand(IdoPacketEncoder.buildFindWatchStop())
        }
    }

    fun shutdownWatch() {
        enqueueCommand(IdoPacketEncoder.buildShutdown())
    }

    fun factoryResetWatch() {
        enqueueCommand(IdoPacketEncoder.buildFactoryReset())
    }

    fun probeD1Announce(
        payloadSize: Int,
        fileName: String,
        compression: Int = 0x02,
        fileType: Int = 0xFF,
        targetSlot: String = "",
        prepareSlotReplace: Boolean = true,
        onResult: (Boolean, String) -> Unit
    ) {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED) {
                onResult(false, "Connect watch first before probing D1 01")
                return@launch
            }
            stopKeepAlive()
            try {
                val effectivePrepare = prepareSlotReplace &&
                    targetSlot.isNotBlank() &&
                    !fileName.equals("wallpaper.z", ignoreCase = true)
                if (effectivePrepare) {
                    _dialListStatus.value = "Probe: sending V3 0x0008 op=3 for $targetSlot..."
                    val prepReq = IdoV3Protocol.buildSetDial(
                        seq = nextV3Seq(),
                        fileName = targetSlot,
                        operate = IdoV3Protocol.DIAL_OPERATE_REPLACE_PREPARE
                    )
                    val deferred = CompletableDeferred<WatchDialSetResult?>()
                    pendingSetDialAck = deferred
                    writeNormalSuspended(prepReq)
                    withTimeoutOrNull(2500L) { deferred.await() }
                    if (pendingSetDialAck === deferred) pendingSetDialAck = null
                    delay(120)
                }
                val (ok, msg) = bulkTransferManager.probeD1Announce(
                    payloadSize = payloadSize,
                    fileName = fileName,
                    compression = compression,
                    fileType = fileType,
                    writeNormalSuspended = { frame -> writeNormalSuspended(frame) }
                )
                _dialListStatus.value = msg
                onResult(ok, msg)
            } finally {
                if (_connectionStatus.value == ConnectionStatus.CONNECTED) {
                    startKeepAlive()
                }
            }
        }
    }

    /**
     * Configures the built-in photo dial clock placement & colors via verified V3 `0x0032`
     * (`IDOV3SetWallpaperDialStyle`). Useful right after flashing `wallpaper.z` (`3rd slot`).
     */
    fun setWallpaperDialStyle(
        location: Int = 8,
        hideType: Int = 0,
        timeColor: Int = 0xFFFFFF,
        widgetType: Int = 1,
        widgetIconColor: Int = 0xFFFFFF,
        widgetNumColor: Int = 0xFFFFFF
    ) {
        scope.launch {
            if (_connectionStatus.value != ConnectionStatus.CONNECTED) return@launch
            val deferred = CompletableDeferred<WallpaperDialStyleResult?>()
            pendingWallpaperStyleAck = deferred
            try {
                val frame = IdoV3Protocol.buildSetWallpaperDialStyle(
                    seq = nextV3Seq(),
                    operate = 1,
                    location = location,
                    hideType = hideType,
                    timeColor = timeColor,
                    widgetType = widgetType,
                    widgetIconColor = widgetIconColor,
                    widgetNumColor = widgetNumColor
                )
                if (!writeNormalSuspended(frame)) {
                    _dialListStatus.value = "Failed writing V3 0x0032 wallpaper style"
                    return@launch
                }
                val reply = withTimeoutOrNull(3500L) { deferred.await() }
                if (reply == null) {
                    _dialListStatus.value = "No V3 0x0032 wallpaper style reply (timeout)"
                } else if (reply.isSuccess) {
                    onStatusMessage?.invoke("Wallpaper clock style applied (V3 0x0032)")
                } else {
                    onStatusMessage?.invoke("Wallpaper style failed (err=${reply.errCode})")
                }
            } finally {
                if (pendingWallpaperStyleAck === deferred) {
                    pendingWallpaperStyleAck = null
                }
            }
        }
    }

    fun flashWatchFace(
        fileName: String,
        data: ByteArray,
        targetSlot: String = "",
        prepareSlotReplace: Boolean = true,
        sendSetFileInfo: Boolean = false,
        compression: Int = 0x02,
        fileType: Int = 0xFF,
        wallpaperLocation: Int? = null,
        wallpaperTimeColor: Int = 0xFFFFFF,
        wallpaperHideType: Int = 0,
        wallpaperWidgetType: Int = 1
    ) {
        scope.launch {
            stopKeepAlive()
            try {
                val isWallpaperZ = fileName.equals("wallpaper.z", ignoreCase = true)
                // Never run V3 0x0008 op=3 replace-prepare before wallpaper.z photo upload
                val effectivePrepare = prepareSlotReplace && targetSlot.isNotBlank() && !isWallpaperZ
                if (effectivePrepare) {
                    _dialListStatus.value = "Preparing slot replacement for $targetSlot (V3 0x0008 op=3)..."
                    val prepReq = IdoV3Protocol.buildSetDial(
                        seq = nextV3Seq(),
                        fileName = targetSlot,
                        operate = IdoV3Protocol.DIAL_OPERATE_REPLACE_PREPARE
                    )
                    val deferred = CompletableDeferred<WatchDialSetResult?>()
                    pendingSetDialAck = deferred
                    writeNormalSuspended(prepReq)
                    withTimeoutOrNull(2500L) { deferred.await() }
                    if (pendingSetDialAck === deferred) pendingSetDialAck = null
                    delay(120)
                }

                val safeChunk = IdoBulkTransferManager.safeChunkSizeForMtu(negotiatedMtu, f0TxMaxBytes)
                val verified = bulkTransferManager.flashFile(
                    data = data,
                    fileName = fileName,
                    targetSlot = targetSlot,
                    chunkSize = safeChunk,
                    sendSetFileInfo = sendSetFileInfo,
                    compression = compression,
                    fileType = fileType,
                    writeNormalSuspended = { frame -> writeNormalSuspended(frame) }
                )

                if (verified && _connectionStatus.value == ConnectionStatus.CONNECTED) {
                    if (isWallpaperZ && wallpaperLocation != null) {
                        delay(250)
                        val wpDeferred = CompletableDeferred<WallpaperDialStyleResult?>()
                        pendingWallpaperStyleAck = wpDeferred
                        try {
                            val styleFrame = IdoV3Protocol.buildSetWallpaperDialStyle(
                                seq = nextV3Seq(),
                                operate = 1,
                                location = wallpaperLocation,
                                hideType = wallpaperHideType,
                                timeColor = wallpaperTimeColor,
                                widgetType = wallpaperWidgetType,
                                widgetIconColor = wallpaperTimeColor,
                                widgetNumColor = wallpaperTimeColor
                            )
                            writeNormalSuspended(styleFrame)
                            val wpReply = withTimeoutOrNull(3500L) { wpDeferred.await() }
                            if (wpReply != null && wpReply.isSuccess) {
                                onStatusMessage?.invoke("Wallpaper style applied (loc=${wpReply.location}, w=${wpReply.widgetType})")
                            }
                        } finally {
                            if (pendingWallpaperStyleAck === wpDeferred) pendingWallpaperStyleAck = null
                        }
                    }
                    delay(500)
                    fetchWatchFaces()
                }
            } finally {
                if (_connectionStatus.value == ConnectionStatus.CONNECTED) {
                    startKeepAlive()
                }
            }
        }
    }

    fun cancelWatchFaceTransfer() {
        bulkTransferManager.cancel()
    }

    private suspend fun writeNormalSuspended(frame: ByteArray, timeoutMs: Long = 3500L): Boolean {
        if (bluetoothGatt == null || writeCharNormal == null) return false

        val deferred = CompletableDeferred<Boolean>()
        val entry = PendingWrite(frame, deferred)
        synchronized(writeQueue) {
            releaseStaleWriteLockLocked()
            writeQueue.add(entry)
            if (!isWriting) {
                processQueue()
            }
        }

        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        } finally {
            synchronized(writeQueue) {
                writeQueue.remove(entry)
                if (pendingWriteAck === deferred) {
                    pendingWriteAck = null
                    isWriting = false
                    writeStartedAtMs = 0L
                    processQueue()
                }
            }
        }
    }

    fun setWeatherSwitch(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetWeatherSwitch(enabled))
    }

    fun pushWeather(
        tempC: Int,
        maxC: Int,
        minC: Int,
        weatherType: Int = 1,
        humidity: Int = 50,
        cityName: String = "Delhi",
        day1Type: Int = weatherType,
        day1Max: Int = maxC,
        day1Min: Int = minC,
        day2Type: Int = weatherType,
        day2Max: Int = maxC,
        day2Min: Int = minC,
        day3Type: Int = weatherType,
        day3Max: Int = maxC,
        day3Min: Int = minC
    ) {
        // Ensure watch weather switch is active
        enqueueCommand(IdoPacketEncoder.buildSetWeatherSwitch(true))
        // Send 18-byte weather data packet (today + 3 days forecast)
        enqueueCommand(
            IdoPacketEncoder.buildWeatherDataPacket(
                currentTempC = tempC,
                maxTempC = maxC,
                minTempC = minC,
                weatherType = weatherType,
                humidity = humidity,
                day1Type = day1Type,
                day1Max = day1Max,
                day1Min = day1Min,
                day2Type = day2Type,
                day2Max = day2Max,
                day2Min = day2Min,
                day3Type = day3Type,
                day3Max = day3Max,
                day3Min = day3Min
            )
        )
        // Send 20-byte city packet required by IDO firmware to display weather
        enqueueCommand(IdoPacketEncoder.buildWeatherCityPacket(cityName))
        _watchInfo.value = _watchInfo.value.copy(
            lastWeatherSummary = "$cityName: $tempC°C (H:$maxC° L:$minC°)",
            lastWeatherTempC = tempC
        )
    }

    /**
     * Send AI / Voice assistant reply to the watch.
     *
     * Primary path (disassembly-verified from unstripped `protocol_c` `0x19ccc8`):
     * **V3 `0x0016`** (`protocol_v3_voice_reply_txt_send` / evt `5025`), chunked over `0x0AF6`
     * with leading `0x33` on every chunk (`_process_tx_buff` `0x164334`).
     *
     * Optional fallback: `0x05 0x03` notification banner when [useBannerFallback] is enabled.
     * If [forceNative] is `true` (e.g. manual Ask & Beam / Resend button), sends V3 `0x0016`
     * even if both auto-send toggles are switched off.
     */
    fun pushVoiceResponse(
        replyText: String,
        title: String = "Gemini",
        flagIsContinue: Boolean = false,
        forceNative: Boolean = false,
        useNativeV3: Boolean = _audioDebugState.value.nativeAlexaReplyEnabled,
        useBannerFallback: Boolean = _audioDebugState.value.mirrorReplyToWatch
    ) {
        if (_connectionStatus.value != ConnectionStatus.CONNECTED || replyText.isBlank()) return
        val cleanText = replyText
            .lineSequence()
            .filterNot { it.trimStart().startsWith("Heard:", ignoreCase = true) }
            .joinToString(" ")
            .trim()
            .ifEmpty { replyText.trim() }
            .let { raw ->
                if (raw.length <= 220) raw else raw.take(217).substringBeforeLast(' ', raw.take(217)) + "..."
            }

        val sendNative = useNativeV3 || (forceNative && !useBannerFallback)
        if (sendNative) {
            scope.launch {
                val frame = IdoV3Protocol.buildVoiceReplyTxt(
                    seq = nextV3Seq(),
                    title = title,
                    text = cleanText,
                    version = IdoV3Protocol.VOICE_REPLY_DEFAULT_VERSION,
                    flagIsContinue = flagIsContinue
                )
                val chunks = IdoV3Protocol.splitFrameForTx(frame, negotiatedMtu, f0TxMaxBytes)
                var gotAck = false
                for (attempt in 0..1) {
                    val deferred = CompletableDeferred<VoiceReplyTxtResult?>()
                    pendingVoiceReplyAck = deferred
                    try {
                        var allSent = true
                        for ((idx, chunk) in chunks.withIndex()) {
                            if (_connectionStatus.value != ConnectionStatus.CONNECTED) {
                                allSent = false
                                break
                            }
                            if (!writeNormalSuspended(chunk, timeoutMs = 2500L)) {
                                allSent = false
                                break
                            }
                            if (idx < chunks.lastIndex) delay(15)
                        }
                        if (!allSent) {
                            if (attempt == 1) {
                                _audioDebugState.value = _audioDebugState.value.copy(
                                    lastStatusNote = "Failed sending V3 0x0016 (${chunks.size} chunk(s))"
                                )
                            }
                            continue
                        }
                        val ack = withTimeoutOrNull(3000L) { deferred.await() }
                        if (ack != null) {
                            gotAck = true
                            _watchInfo.value = _watchInfo.value.copy(lastSyncStatus = "Alexa: Replied on Watch")
                            break
                        }
                    } finally {
                        if (pendingVoiceReplyAck === deferred) pendingVoiceReplyAck = null
                    }
                    if (attempt == 0) delay(250L)
                }
                if (!gotAck) {
                    _audioDebugState.value = _audioDebugState.value.copy(
                        lastStatusNote = "Sent V3 0x0016 (${chunks.size} pkt, ${frame.size} B) — retried once, no ACK"
                    )
                }
            }
        }
        if (useBannerFallback) {
            pushNotification(NotificationApp.GENERIC.typeId, title, cleanText)
        }
    }

    fun setContinuousHeartRate(enabled: Boolean) {
        enqueueCommand(IdoPacketEncoder.buildSetContinuousHeartRate(enabled))
    }

    fun findPhone() {
        enqueueCommand(IdoPacketEncoder.buildFindPhone(30))
    }

    /**
     * Find Watch: Sends vibration command (03 21) AND triggers alert screen
     */
    fun findWatch() {
        enqueueCommand(IdoPacketEncoder.buildFindWatch())
        enqueueCommand(IdoPacketEncoder.buildCallAlert("FIND WATCH"))
    }

    fun rebootWatch() {
        enqueueCommand(IdoPacketEncoder.buildReboot())
    }

    fun pushCallAlert(callerName: String) {
        enqueueCommand(IdoPacketEncoder.buildCallAlert(callerName))
    }

    fun dismissCall() {
        enqueueCommand(IdoPacketEncoder.buildCallEnd())
    }

    fun pushNotification(typeId: Int, sender: String, message: String) {
        if (_connectionStatus.value != ConnectionStatus.CONNECTED) {
            Log.d(TAG, "Watch disconnected; skipping notification push ($sender)")
            return
        }
        val chunks = IdoPacketEncoder.buildNotificationPackets(typeId, sender, message)
        scope.launch {
            for ((index, chunk) in chunks.withIndex()) {
                if (_connectionStatus.value != ConnectionStatus.CONNECTED) break
                val serial = index + 1
                val deferred = CompletableDeferred<Int?>()
                pendingNoticeAck = deferred
                val sent = writeNormalSuspended(chunk, timeoutMs = 2000L)
                if (sent) {
                    withTimeoutOrNull(800L) { deferred.await() }
                }
                if (pendingNoticeAck === deferred) pendingNoticeAck = null
                if (serial < chunks.size) delay(20)
            }
        }
    }

    fun startManualAudioCapture() {
        resetCaptureBuffers(keepLogs = true)
        isRecordingFromWatch = false
        _audioDebugState.value = _audioDebugState.value.copy(
            streamState = AudioStreamState.RECORDING,
            isManualCapture = true,
            bulkPacketCount = 0,
            bulkByteCount = 0,
            normalPacketCount = 0,
            normalByteCount = 0,
            totalCapturedBytes = 0,
            captureDurationMs = 0L,
            liveLevel = 0f,
            formatHint = "Manual capture active — speak into watch...",
            lastStatusNote = "Recording incoming 0x11 0x02 mSBC & BULK (0x0AF2) packets",
            recentPackets = snapshotPacketLogs()
        )
        onWatchAudioStreamStart?.invoke()
    }

    fun stopManualAudioCapture(): ByteArray {
        val raw = getCapturedRawBytes(0)
        val elapsed = if (captureStartTimeMs > 0L) (System.currentTimeMillis() - captureStartTimeMs).coerceAtLeast(0L) else 0L
        _audioDebugState.value = _audioDebugState.value.copy(
            streamState = if (raw.isNotEmpty()) AudioStreamState.COMPLETE else AudioStreamState.IDLE,
            isManualCapture = false,
            totalCapturedBytes = raw.size,
            captureDurationMs = elapsed,
            liveLevel = 0f,
            formatHint = AudioUtils.detectFormatHint(raw),
            lastStatusNote = "Manual capture stopped (${raw.size} B)"
        )
        return raw
    }

    fun clearAudioCapture() {
        isRecordingFromWatch = false
        resetCaptureBuffers(keepLogs = false)
        captureStartTimeMs = 0L
        _audioDebugState.value = _audioDebugState.value.copy(
            streamState = AudioStreamState.IDLE,
            isManualCapture = false,
            bulkPacketCount = 0,
            bulkByteCount = 0,
            normalPacketCount = 0,
            normalByteCount = 0,
            idleBulkPacketCount = 0,
            totalCapturedBytes = 0,
            captureDurationMs = 0L,
            liveLevel = 0f,
            formatHint = "No audio captured yet",
            lastStatusNote = "Cleared capture buffer & logs",
            lastGeminiReply = "",
            recentPackets = emptyList()
        )
    }

    fun getCapturedRawBytes(headerSkipBytes: Int = 0): ByteArray {
        val packetsSnapshot: List<ByteArray>
        val flatSnapshot: ByteArray
        synchronized(watchAudioBuffer) {
            packetsSnapshot = capturedPackets.toList()
            flatSnapshot = watchAudioBuffer.toByteArray()
        }
        return if (headerSkipBytes > 0 && packetsSnapshot.isNotEmpty()) {
            AudioUtils.stripPacketHeaders(packetsSnapshot, headerSkipBytes)
        } else {
            flatSnapshot
        }
    }

    fun updateAudioDebugSettings(
        liveMonitorEnabled: Boolean = _audioDebugState.value.liveMonitorEnabled,
        debugOnlyMode: Boolean = _audioDebugState.value.debugOnlyMode,
        speakReplyEnabled: Boolean = _audioDebugState.value.speakReplyEnabled,
        nativeAlexaReplyEnabled: Boolean = _audioDebugState.value.nativeAlexaReplyEnabled,
        mirrorReplyToWatch: Boolean = _audioDebugState.value.mirrorReplyToWatch,
        sampleRate: Int = _audioDebugState.value.sampleRate,
        decodeMode: AudioDecodeMode = _audioDebugState.value.decodeMode,
        headerSkipPerPacket: Int = _audioDebugState.value.headerSkipPerPacket
    ) {
        _audioDebugState.value = _audioDebugState.value.copy(
            liveMonitorEnabled = liveMonitorEnabled,
            debugOnlyMode = debugOnlyMode,
            speakReplyEnabled = speakReplyEnabled,
            nativeAlexaReplyEnabled = nativeAlexaReplyEnabled,
            mirrorReplyToWatch = mirrorReplyToWatch,
            sampleRate = sampleRate,
            decodeMode = decodeMode,
            headerSkipPerPacket = headerSkipPerPacket
        )
    }

    fun setAudioPlaybackState(isPlaying: Boolean) {
        _audioDebugState.value = _audioDebugState.value.copy(isPlayingBack = isPlaying)
    }

    fun setAudioStatusNote(note: String) {
        _audioDebugState.value = _audioDebugState.value.copy(lastStatusNote = note)
    }

    fun setLastGeminiReply(reply: String, source: String = "") {
        val current = _audioDebugState.value
        val updatedHistory = if (reply.isNotBlank()) {
            (listOf(VoiceQaEntry(System.currentTimeMillis(), reply, source)) + current.voiceHistory).take(15)
        } else {
            current.voiceHistory
        }
        _audioDebugState.value = current.copy(
            lastGeminiReply = reply,
            voiceHistory = updatedHistory
        )
    }

    fun clearVoiceHistory() {
        _audioDebugState.value = _audioDebugState.value.copy(
            voiceHistory = emptyList(),
            lastGeminiReply = ""
        )
    }

    fun buildAudioHexDump(): String {
        val state = _audioDebugState.value
        val sb = StringBuilder()
        sb.appendLine("OpenXtend Watch Audio Debug Dump")
        sb.appendLine("State=${state.streamState} Total=${state.totalCapturedBytes}B Duration=${state.captureDurationMs}ms")
        sb.appendLine("Bulk=${state.bulkPacketCount}pkts/${state.bulkByteCount}B Normal=${state.normalPacketCount}pkts/${state.normalByteCount}B IdleBulk=${state.idleBulkPacketCount}")
        sb.appendLine("Mode=${state.decodeMode.label} Rate=${state.sampleRate}Hz Skip=${state.headerSkipPerPacket}B/pkt")
        sb.appendLine("Hint=${state.formatHint}")
        sb.appendLine("--- Recent Packets (newest first) ---")
        snapshotPacketLogs().forEach { entry ->
            sb.appendLine("[+${entry.elapsedMs}ms][${entry.source.tag}][${entry.length}B] ${entry.hexPreview}")
        }
        return sb.toString()
    }
}

