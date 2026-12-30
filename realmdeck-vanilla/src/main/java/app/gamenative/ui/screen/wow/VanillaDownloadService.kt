package app.gamenative.ui.screen.wow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.gamenative.MainActivity
import app.gamenative.R
import app.gamenative.BuildConfig
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VanillaDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: kotlinx.coroutines.Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val path = intent?.getStringExtra(EXTRA_PATH)
        if (path.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (downloadJob?.isActive == true) return START_NOT_STICKY

        startForegroundCompat(notification("Preparing Vanilla download...", ongoing = true))
        downloadJob = serviceScope.launch {
            val failureProgress = VanillaDownloadProgress()
            try {
                val unverified = withContext(Dispatchers.IO) {
                    installVanillaClient(this@VanillaDownloadService, File(path), { message ->
                        updateState(message = message)
                        updateNotification(message, ongoing = true)
                    }, failureProgress)
                }
                val message = if (unverified.isEmpty()) {
                    "Vanilla client installed successfully."
                } else {
                    "Vanilla client installed with ${unverified.size} file(s) that didn't match the OctoWoW manifest: ${unverified.joinToString(", ")}"
                }
                updateState(running = false, message = message, completed = true)
                updateNotification(message, ongoing = false)
            } catch (error: CancellationException) {
                val message = error.message?.takeIf(String::isNotBlank) ?: "Download stopped."
                updateState(running = false, message = message, completed = false)
                updateNotification(message, ongoing = false)
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val message = error.message?.takeIf(String::isNotBlank) ?: "Vanilla download failed."
                if (BuildConfig.VANILLA_CLIENT) {
                    runCatching { reportVanillaDownloadFailure(error, failureProgress.snapshot, VanillaDownloadSentryReporter) }
                }
                updateState(running = false, message = message, completed = false)
                updateNotification("Download failed: $message", ongoing = false)
            } finally {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloadJob?.cancel(CancellationException("Vanilla download timed out."))
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Vanilla download timed out.", ongoing = false)
        stopSelf(startId)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(message: String, ongoing: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Vanilla client download")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openAppPendingIntent())
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()

    private fun openAppPendingIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun updateNotification(message: String, ongoing: Boolean) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message, ongoing))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Vanilla downloads", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun updateState(
        running: Boolean = state.value.running,
        message: String = state.value.message,
        completed: Boolean = state.value.completed,
    ) {
        synchronized(stateLock) {
            mutableState.value = mutableState.value.copy(running = running, message = message, completed = completed)
        }
    }

    companion object {
        private const val EXTRA_PATH = "vanilla_download_path"
        private const val CHANNEL_ID = "vanilla_downloads"
        private const val NOTIFICATION_ID = 24501
        private val stateLock = Any()
        private val mutableState = MutableStateFlow(DownloadState())
        val state: StateFlow<DownloadState> = mutableState.asStateFlow()

        data class DownloadState(
            val path: String = "",
            val running: Boolean = false,
            val message: String = "",
            val completed: Boolean = false,
        )

        fun start(context: Context, path: String) {
            synchronized(stateLock) {
                if (mutableState.value.running) return
                mutableState.value = DownloadState(path = path, running = true, message = "Starting Vanilla download...")
            }
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, VanillaDownloadService::class.java).putExtra(EXTRA_PATH, path),
                )
            } catch (error: Exception) {
                synchronized(stateLock) {
                    mutableState.value = mutableState.value.copy(
                        running = false,
                        message = error.message?.takeIf(String::isNotBlank) ?: "Couldn't start Vanilla download.",
                        completed = false,
                    )
                }
            }
        }
    }
}
