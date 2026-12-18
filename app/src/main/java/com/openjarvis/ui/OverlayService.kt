
package com.openjarvis.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.openjarvis.R
import com.openjarvis.agent.AgentCore
import com.openjarvis.bridge.SocketServer
import com.openjarvis.graphify.GraphifyRepository
import com.openjarvis.graphify.nodes.TaskNode
import com.openjarvis.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OverlayService : Service() {

    private lateinit var agentCore: AgentCore
    private lateinit var voiceManager: VoiceManager
    private lateinit var graphifyRepo: GraphifyRepository
    private lateinit var socketServer: SocketServer

    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main
    )

    @Volatile
    private var recentTasks: List<TaskNode> = emptyList()

    private var isInitialized = false
    private var socketStarted = false

    override fun onCreate() {
        super.onCreate()

        startForeground(
            NOTIFICATION_ID,
            createNotification()
        )

        try {
            agentCore = AgentCore(applicationContext)
            voiceManager = VoiceManager(applicationContext)
            graphifyRepo = GraphifyRepository(applicationContext)

            socketServer = SocketServer(
                applicationContext,
                agentCore,
                graphifyRepo
            )

            socketServer.start()
            socketStarted = true

            initializeServices()

        } catch (exception: Exception) {
            stopSelf()
        }
    }

    private fun initializeServices() {
        if (isInitialized) return

        isInitialized = true

        serviceScope.launch {
            loadRecentTasks()
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        serviceScope.cancel()

        if (socketStarted) {
            try {
                socketServer.stop()
            } catch (exception: Exception) {
                // Ignore socket shutdown errors.
            }
        }

        if (::voiceManager.isInitialized) {
            try {
                voiceManager.release()
            } catch (exception: Exception) {
                // Ignore voice cleanup errors.
            }
        }

        super.onDestroy()
    }

    private fun createNotification(): Notification {
        val notificationManager =
            getSystemService(NotificationManager::class.java)

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description =
                getString(R.string.notification_channel_description)
        }

        notificationManager.createNotificationChannel(channel)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    fun getAgentCore(): AgentCore {
        return agentCore
    }

    fun getVoiceManager(): VoiceManager {
        return voiceManager
    }

    fun getRecentTasks(): List<TaskNode> {
        return recentTasks
    }

    fun executeCommand(command: String) {
        if (!::agentCore.isInitialized) return

        agentCore.executeTask(command)

        serviceScope.launch {
            delay(1500)
            loadRecentTasks()
        }
    }

    private suspend fun loadRecentTasks() {
        try {
            val tasks = withContext(Dispatchers.IO) {
                graphifyRepo.getRecentTasks(10)
            }

            recentTasks = tasks

        } catch (exception: Exception) {
            // Preserve the last successfully loaded tasks.
        }
    }

    companion object {
        private const val CHANNEL_ID = "iris_overlay_channel"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            val intent = Intent(
                context,
                OverlayService::class.java
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
