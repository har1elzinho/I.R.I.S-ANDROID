
package com.openjarvis.bridge

import android.content.Context
import com.openjarvis.agent.AgentCore
import com.openjarvis.agent.AgentState
import com.openjarvis.graphify.GraphifyRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.json.JSONObject

class SocketServer(
    private val context: Context,
    private val agentCore: AgentCore,
    private val graphifyRepo: GraphifyRepository
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var serverSocket: ServerSocket? = null
    @Volatile private var isRunning = false
    @Volatile private var runningPort = 0

    private var lastRequestTime = 0L
    private var requestCount = 0

    private val socketFile: java.io.File
        get() = java.io.File(context.filesDir, SOCKET_NAME)

    companion object {
        private const val SOCKET_NAME = "jarvis.port"
        private const val MAX_COMMAND_LENGTH = 2000
        private const val MAX_REQUESTS_PER_SECOND = 10
    }

    fun start() {
        if (isRunning) return

        isRunning = true

        scope.launch {
            acceptConnections()
        }
    }

    fun stop() {
        isRunning = false

        try {
            serverSocket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        serverSocket = null
        runningPort = 0

        if (socketFile.exists()) {
            socketFile.delete()
        }

        scope.coroutineContext[Job]?.cancelChildren()
    }

    fun getPort(): Int = runningPort

    private suspend fun acceptConnections() = withContext(Dispatchers.IO) {
        try {
            serverSocket = ServerSocket(
                0,
                50,
                InetAddress.getLoopbackAddress()
            )

            runningPort = serverSocket?.localPort ?: 0

            socketFile.writeText(runningPort.toString())

            while (isRunning) {
                try {
                    val client = serverSocket?.accept() ?: break
                    scope.launch {
                        handleClient(client)
                    }
                } catch (e: Exception) {
                    if (isRunning) {
                        delay(100)
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun handleClient(clientSocket: Socket) =
        withContext(Dispatchers.IO) {

            try {
                val reader = BufferedReader(
                    InputStreamReader(clientSocket.getInputStream())
                )

                val writer = PrintWriter(
                    clientSocket.getOutputStream(),
                    true
                )

                val line = reader.readLine()

                if (line.isNullOrBlank()) {
                    writer.println(
                        createErrorResponse("", "empty request")
                    )
                    return@withContext
                }

                if (line.length > MAX_COMMAND_LENGTH) {
                    writer.println(
                        createErrorResponse("", "request too large")
                    )
                    return@withContext
                }

                if (!checkRequestLimit()) {
                    writer.println(
                        createErrorResponse("", "rate limit exceeded")
                    )
                    return@withContext
                }

                val request = parseRequest(line)

                if (request == null) {
                    writer.println(
                        createErrorResponse("", "invalid JSON or command")
                    )
                    return@withContext
                }

                val (requestId, cmd) = request

                when (cmd.lowercase()) {
                    "status" -> handleStatus(writer, requestId)
                    "history" -> handleHistory(writer, requestId)
                    "providers" -> handleProviders(writer, requestId)
                    "memory" -> handleMemory(writer, requestId)
                    else -> handleCommand(writer, requestId, cmd)
                }

                writer.flush()

            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                try {
                    clientSocket.close()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

    @Synchronized
    private fun checkRequestLimit(): Boolean {
        val currentTime = System.currentTimeMillis()

        if (currentTime - lastRequestTime >= 1000) {
            lastRequestTime = currentTime
            requestCount = 0
        }

        requestCount++

        return requestCount <= MAX_REQUESTS_PER_SECOND
    }

    private fun handleStatus(
        writer: PrintWriter,
        requestId: String
    ) {
        val accessibilityEnabled =
            com.openjarvis.accessibility.JarvisAccessibilityService.instance != null

        val provider = try {
            agentCore.getCurrentProviderName()
        } catch (e: Exception) {
            "unknown"
        }

        val result = JSONObject()
            .put("service", "running")
            .put("accessibility", accessibilityEnabled)
            .put("provider", provider)
            .put("port", runningPort)

        writer.println(
            JSONObject()
                .put("requestId", requestId)
                .put("status", "done")
                .put("result", result)
                .toString()
        )
    }

    private suspend fun handleHistory(
        writer: PrintWriter,
        requestId: String
    ) {
        val tasks = graphifyRepo.getRecentTasks(10)

        val tasksJson = org.json.JSONArray()

        tasks.forEach { task ->
            tasksJson.put(
                JSONObject()
                    .put("id", task.id)
                    .put("command", task.command)
                    .put("result", task.result)
                    .put("timestamp", task.timestamp)
            )
        }

        writer.println(
            JSONObject()
                .put("requestId", requestId)
                .put("status", "done")
                .put("result", tasksJson)
                .toString()
        )
    }

    private suspend fun handleProviders(
        writer: PrintWriter,
        requestId: String
    ) {
        val providers = graphifyRepo.getProviderStats()

        val providersJson = org.json.JSONArray()

        providers.forEach { provider ->
            providersJson.put(
                JSONObject()
                    .put("name", provider.name)
                    .put("useCount", provider.useCount)
                    .put("successRate", provider.successRate)
            )
        }

        writer.println(
            JSONObject()
                .put("requestId", requestId)
                .put("status", "done")
                .put("result", providersJson)
                .toString()
        )
    }

    private suspend fun handleMemory(
        writer: PrintWriter,
        requestId: String
    ) {
        val memoryContext = graphifyRepo.buildMemoryContext("")

        writer.println(
            JSONObject()
                .put("requestId", requestId)
                .put("status", "done")
                .put("result", memoryContext)
                .toString()
        )
    }

    private suspend fun handleCommand(
        writer: PrintWriter,
        requestId: String,
        cmd: String
    ) {
        val job = scope.launch {
            agentCore.getStateFlow().collectLatest { state ->

                when (state) {
                    is AgentState.Running -> {
                        writer.println(
                            JSONObject()
                                .put("requestId", requestId)
                                .put("status", "progress")
                                .put("result", state.step)
                                .toString()
                        )
                        writer.flush()
                    }

                    is AgentState.Done -> {
                        writer.println(
                            JSONObject()
                                .put("requestId", requestId)
                                .put("status", "done")
                                .put("result", state.result)
                                .toString()
                        )
                        writer.flush()
                        cancel()
                    }

                    is AgentState.Error -> {
                        writer.println(
                            JSONObject()
                                .put("requestId", requestId)
                                .put("status", "error")
                                .put("result", state.message)
                                .toString()
                        )
                        writer.flush()
                        cancel()
                    }

                    is AgentState.Idle -> {
                        // Aguardando o início da execução.
                    }
                }
            }
        }

        agentCore.executeTask(cmd)

        job.join()
    }

    private fun parseRequest(line: String): Pair<String, String>? {
        return try {
            val json = JSONObject(line)

            val cmd = json.optString("cmd", "").trim()
            val requestId = json.optString("requestId", "")

            if (cmd.isBlank() || cmd.length > MAX_COMMAND_LENGTH) {
                null
            } else {
                Pair(requestId, cmd)
            }
        } catch (e: Exception) {
            null
        }
    }

    internal fun createErrorResponse(
        requestId: String,
        error: String
    ): String {
        return JSONObject()
            .put("requestId", requestId)
            .put("status", "error")
            .put("result", error)
            .toString()
    }

    internal fun escapeJson(s: String): String {
        return s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}
