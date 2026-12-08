package io.github.childscreentime.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.childscreentime.R
import io.github.childscreentime.core.DeviceSecurityManager
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.model.Credit
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Foreground service for opt-in parent-device discovery and remote time commands. */
class ParentDiscoveryService : Service() {
    private var socket: DatagramSocket? = null
    private lateinit var executorService: ExecutorService
    private var listenerTask: Future<*>? = null
    private var securityManager: DeviceSecurityManager? = null
    @Volatile private var isRunning = false

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "ParentDiscoveryService onCreate() called")
        currentInstance = this
        executorService = Executors.newSingleThreadExecutor()
        try {
            securityManager = DeviceSecurityManager(this)
            Log.d(TAG, "DeviceSecurityManager initialized successfully")
        } catch (e: RuntimeException) {
            Log.e(TAG, "Security initialization failed", e)
            setDiscoveryEnabled(this, false)
            stopSelf()
            return
        }
        createNotificationChannel()
        Log.i(TAG, "ParentDiscoveryService onCreate() completed successfully")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "ParentDiscoveryService onStartCommand() called with flags: $flags, startId: $startId")
        val enabled = isDiscoveryEnabled(this)
        Log.i(TAG, "Discovery enabled: $enabled")
        if (!enabled) {
            Log.w(TAG, "Discovery is disabled, stopping service")
            stopSelf()
            return START_NOT_STICKY
        }
        Log.i(TAG, "Starting foreground service with notification")
        startForeground(NOTIFICATION_ID, createNotification())
        startDiscoveryListener()
        Log.i(TAG, "ParentDiscoveryService started successfully")
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (currentInstance === this) currentInstance = null
        stopDiscoveryListener()
        Log.d(TAG, "Shutting down executor service")
        executorService.shutdown()
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                Log.w(TAG, "Executor service did not terminate gracefully, forcing shutdown")
                executorService.shutdownNow()
            }
        } catch (_: InterruptedException) {
            Log.w(TAG, "Interrupted while waiting for executor shutdown")
            executorService.shutdownNow()
            Thread.currentThread().interrupt()
        }
        Log.i(TAG, "ParentDiscoveryService destroyed")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.w(TAG, "ParentDiscoveryService task removed - implementing aggressive restart strategy")
        if (isDiscoveryEnabled(this)) {
            Log.i(TAG, "Restarting ParentDiscoveryService with aggressive anti-termination strategy")
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (alarmManager != null) {
                scheduleRestart(alarmManager, 3_000, 1)
                scheduleRestart(alarmManager, 10_000, 2)
                scheduleRestart(alarmManager, 30_000, 3)
                Log.i(TAG, "Scheduled triple restart strategy: 3s, 10s, 30s")
            }
            try {
                val restartIntent = Intent(this, ParentDiscoveryService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(restartIntent)
                else startService(restartIntent)
                Log.i(TAG, "Attempted immediate service restart")
            } catch (e: Exception) {
                Log.w(TAG, "Immediate restart failed, relying on AlarmManager", e)
            }
        }
    }

    private fun scheduleRestart(alarmManager: AlarmManager, delayMs: Long, attempt: Int) {
        try {
            val restartIntent = Intent(this, ParentDiscoveryService::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            val pendingIntent = PendingIntent.getService(this, attempt, restartIntent, flags)
            val restartTime = System.currentTimeMillis() + delayMs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, restartTime, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, restartTime, pendingIntent)
            }
            Log.i(TAG, "Scheduled restart attempt $attempt in ${delayMs}ms")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule restart attempt $attempt", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.parent_discovery_service),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Service for parent device discovery and communication"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.parent_discovery_service))
        .setContentText("Ready for parent device discovery")
        .setSmallIcon(R.mipmap.ic_launcher)
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setOngoing(true)
        .setAutoCancel(false)
        .setShowWhen(false)
        .setLocalOnly(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setSound(null)
        .setOnlyAlertOnce(true)
        .build()

    private fun startDiscoveryListener() {
        if (isRunning) {
            Log.w(TAG, "Discovery listener already running, stopping existing listener first")
            stopDiscoveryListener()
            try {
                Thread.sleep(1_000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        Log.i(TAG, "Starting UDP discovery listener on port $DISCOVERY_PORT")
        listenerTask = executorService.submit { runDiscoveryListener() }
        Log.i(TAG, "Discovery listener task submitted to executor")
    }

    private fun runDiscoveryListener() {
        var retryCount = 0
        while (retryCount < MAX_RETRIES && !Thread.currentThread().isInterrupted) {
            try {
                Log.d(TAG, "Creating UDP socket on port $DISCOVERY_PORT (attempt ${retryCount + 1})")
                socket?.takeUnless { it.isClosed }?.close()
                socket = DatagramSocket(DISCOVERY_PORT).apply {
                    broadcast = true
                    soTimeout = SOCKET_TIMEOUT_MS
                    reuseAddress = true
                }
                isRunning = true
                Log.i(TAG, "UDP socket created successfully, listening for packets...")
                Log.d(TAG, "Socket broadcast enabled: ${socket?.broadcast}")
                Log.d(TAG, "Socket timeout: ${socket?.soTimeout}ms")
                break
            } catch (e: java.net.BindException) {
                retryCount++
                Log.w(TAG, "Port $DISCOVERY_PORT in use, attempt $retryCount/$MAX_RETRIES", e)
                if (retryCount < MAX_RETRIES) {
                    try {
                        Thread.sleep(2_000L * retryCount)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    }
                } else {
                    Log.e(TAG, "Failed to bind to port after $MAX_RETRIES attempts")
                    isRunning = false
                    return
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error creating socket", e)
                isRunning = false
                return
            }
        }

        if (!isRunning) {
            Log.e(TAG, "Failed to start discovery listener after retries")
            return
        }

        try {
            while (isRunning && socket?.isClosed == false && !Thread.currentThread().isInterrupted) {
                try {
                    val packet = DatagramPacket(ByteArray(BUFFER_SIZE), BUFFER_SIZE)
                    Log.v(TAG, "Waiting for UDP packet...")
                    socket?.receive(packet)
                    val message = String(packet.data, 0, packet.length)
                    val senderAddress = packet.address
                    val senderPort = packet.port
                    Log.i(TAG, "Received UDP packet from $senderAddress:$senderPort - Message: '$message'")
                    handleIncomingMessage(message, senderAddress, senderPort)
                } catch (_: SocketTimeoutException) {
                    Log.v(TAG, "Socket timeout - no packets received, continuing...")
                } catch (e: Exception) {
                    if (isRunning && !Thread.currentThread().isInterrupted) {
                        Log.w(TAG, "Error receiving packet", e)
                        try {
                            Thread.sleep(1_000)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (!Thread.currentThread().isInterrupted) Log.e(TAG, "Failed to start discovery listener", e)
            isRunning = false
        } finally {
            socket?.takeUnless { it.isClosed }?.close()
            Log.i(TAG, "UDP listener task terminated")
        }
    }

    private fun stopDiscoveryListener() {
        Log.d(TAG, "Stopping discovery listener...")
        isRunning = false
        socket?.takeUnless { it.isClosed }?.close()
        listenerTask?.takeUnless { it.isDone }?.let { task ->
            Log.d(TAG, "Cancelling UDP listener task")
            task.cancel(true)
            try {
                Thread.sleep(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        Log.d(TAG, "Discovery listener stopped")
    }

    private fun handleIncomingMessage(message: String, senderAddress: InetAddress, senderPort: Int) {
        try {
            Log.d(TAG, "Processing message: '$message' from $senderAddress:$senderPort")
            when {
                message == DISCOVERY_REQUEST -> {
                    Log.i(TAG, "Received discovery request, sending response")
                    sendResponse(DISCOVERY_RESPONSE, senderAddress, senderPort)
                }
                message.startsWith(COMMAND_PREFIX) -> {
                    val encryptedCommand = message.substring(COMMAND_PREFIX.length)
                    Log.d(TAG, "Received encrypted command, attempting decryption...")
                    try {
                        val decryptedCommand = securityManager?.decryptMessage(encryptedCommand)
                            ?: throw IllegalStateException("Security manager is unavailable")
                        Log.d(TAG, "Command decrypted successfully: $decryptedCommand")
                        val response = processCommand(decryptedCommand)
                        val encryptedResponse = securityManager!!.encryptMessage(response)
                        Log.d(TAG, "Sending encrypted response")
                        sendResponse(RESPONSE_PREFIX + encryptedResponse, senderAddress, senderPort)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Failed to decrypt command from $senderAddress - ignoring message", e)
                    }
                }
                else -> Log.w(TAG, "Unknown message format: $message")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error handling message", e)
        }
    }

    private fun processCommand(command: String): String {
        return try {
            val parts = command.split(":")
            when (parts.firstOrNull()) {
                "GET_TIME_LEFT" -> getTimeLeftResponse()
                "LOCK_DEVICE" -> lockDevice()
                "EXTEND_TIME" -> {
                    if (parts.size != 2) return "ERROR|Invalid EXTEND_TIME format. Use EXTEND_TIME:minutes"
                    val minutes = parts[1].toIntOrNull()
                        ?: return "ERROR|Invalid minutes value"
                    if (minutes <= 0 || minutes > 1_440) return "ERROR|Invalid minutes. Must be 1-1440"
                    TimeManager.directTimeExtension(this, minutes)
                    "TIME_EXTENDED|$minutes minutes added"
                }
                else -> "ERROR|Unknown command"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error processing command: $command", e)
            "ERROR|Command processing failed"
        }
    }

    private fun getTimeLeftResponse(): String {
        return try {
            val app = ScreenTimeApplication.getFromContext(this)
            val credit: Credit = app.getTodayCredit() ?: return "TIME_LEFT|ERROR|No credit data available"
            val usedMinutes = app.getDuration()
            val remainingMinutes = (credit.minutes - usedMinutes).coerceAtLeast(0)
            val state = if (app.isBlocked()) "BLOCKED" else "ACTIVE"
            "TIME_LEFT|$remainingMinutes|$state|${credit.minutes}"
        } catch (e: Exception) {
            Log.w(TAG, "Error getting time left", e)
            "TIME_LEFT|ERROR|Failed to get time data"
        }
    }

    private fun lockDevice(): String {
        return try {
            if (ScreenTimeApplication.getFromContext(this).lockDevice()) {
                "DEVICE_LOCKED|Device is now blocked"
            } else {
                "DEVICE_LOCKED|ERROR|Failed to lock device"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error locking device", e)
            "DEVICE_LOCKED|ERROR|Failed to lock device"
        }
    }

    private fun sendResponse(response: String, address: InetAddress, port: Int) {
        try {
            Log.d(TAG, "Sending response to $address:$port - $response")
            val responseBytes = response.toByteArray()
            val packet = DatagramPacket(responseBytes, responseBytes.size, address, port)
            DatagramSocket().use { it.send(packet) }
            Log.d(TAG, "Response sent successfully")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send response", e)
        }
    }

    companion object {
        private const val TAG = "ParentDiscoveryService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "parent_discovery_channel"
        private const val DISCOVERY_PORT = 8888
        private const val BUFFER_SIZE = 1024
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val MAX_RETRIES = 3
        private const val DISCOVERY_REQUEST = "CST_PARENT_DISCOVERY"
        private const val DISCOVERY_RESPONSE = "CST_CHILD_RESPONSE"
        private const val COMMAND_PREFIX = "CST_CMD:"
        private const val RESPONSE_PREFIX = "CST_RESP:"
        private const val PREFS_NAME = "parent_discovery_prefs"
        private const val KEY_ENABLED = "discovery_enabled"

        @Volatile private var currentInstance: ParentDiscoveryService? = null

        @JvmStatic
        fun isDiscoveryEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        @JvmStatic
        fun setDiscoveryEnabled(context: Context, enabled: Boolean) {
            val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
            Log.i(TAG, "Discovery enabled changed to: $enabled")
            val serviceIntent = Intent(context, ParentDiscoveryService::class.java)
            Log.i(TAG, "Stopping any existing ParentDiscoveryService instance...")
            context.stopService(serviceIntent)
            if (enabled) {
                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                Log.i(TAG, "Starting ParentDiscoveryService...")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent)
                else context.startService(serviceIntent)
            }
        }

        @JvmStatic
        fun isServiceRunning(context: Context): Boolean = isDiscoveryEnabled(context)

        @JvmStatic
        fun isServiceActuallyRunning(): Boolean {
            val instance = currentInstance ?: return false
            return instance.isRunning &&
                instance.socket?.isClosed == false &&
                instance.listenerTask?.isDone == false
        }

        @JvmStatic
        fun ensureServiceRunning(context: Context) {
            if (isDiscoveryEnabled(context) && !isServiceActuallyRunning()) {
                Log.w(TAG, "ParentDiscoveryService should be running but isn't - restarting")
                setDiscoveryEnabled(context, true)
            }
        }
    }
}
