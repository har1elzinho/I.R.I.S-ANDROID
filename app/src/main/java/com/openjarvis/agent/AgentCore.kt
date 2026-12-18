
package com.openjarvis.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import com.openjarvis.accessibility.ActionExecutor
import com.openjarvis.accessibility.JarvisAccessibilityService
import com.openjarvis.accessibility.ScreenReader
import com.openjarvis.graphify.AnalysisEngine
import com.openjarvis.graphify.GraphifyRepository
import com.openjarvis.intelligence.AIAppInteractor
import com.openjarvis.intelligence.AIApps
import com.openjarvis.intelligence.AppAnalyzer
import com.openjarvis.intelligence.TaskRouter
import com.openjarvis.intelligence.TaskWorkingMemory
import com.openjarvis.llm.UniversalAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AgentCore(private val context: Context) {

    private val graphifyRepo = GraphifyRepository(context)
    private val analysisEngine = AnalysisEngine(context)
    private val universalAdapter = UniversalAdapter(context)
    private val screenReader = ScreenReader(context)
    private val taskRouter = TaskRouter(context)
    private val appAnalyzer = AppAnalyzer(context)
    private val aiAppInteractor = AIAppInteractor(context)

    private var workingMemory = TaskWorkingMemory()

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO
    )

    private val taskMutex = Mutex()

    private val _state = MutableStateFlow<AgentState>(AgentState.Idle)
    val state: StateFlow<AgentState> = _state

    private val systemPrompt = """
You are I.R.I.S., an Android device control AI assistant.

The user gives you a command in natural language.
Respond ONLY with a valid JSON array of actions.
No markdown, no explanation, no preamble.

AVAILABLE ACTIONS:

open_app:
{"action":"open_app","package":"com.package","label":"AppName"}

tap:
{"action":"tap","text":"Button text"}

tap_coords:
{"action":"tap_coords","x":540,"y":960}

long_press:
{"action":"long_press","text":"Element text"}

type:
{"action":"type","value":"text to type"}

clear_type:
{"action":"clear_type","value":"new text"}

swipe:
{"action":"swipe","direction":"up|down|left|right","distance":"short|medium|long"}

scroll:
{"action":"scroll","direction":"up|down"}

press_back:
{"action":"press_back"}

press_home:
{"action":"press_home"}

press_recents:
{"action":"press_recents"}

wait_for:
{"action":"wait_for","text":"expected text","timeout_ms":3000}

screenshot:
{"action":"screenshot"}

read_screen:
{"action":"read_screen","outputKey":"page_text"}

ai_prompt:
{"action":"ai_prompt","package":"com.openai.chatgpt","prompt":"your prompt","outputKey":"result"}

extract_text:
{"action":"extract_text","outputKey":"page_text"}

CURRENT SCREEN CONTENT:
{SCREEN_OCR}

APP SELECTION REASONING:
{APP_REASONING}

INSTALLED AI APPS:
{AI_APPS}

RECENT MEMORY CONTEXT:
{GRAPHIFY_CONTEXT}

RULES:
- Start complex tasks by opening the required app.
- Use wait_for to verify important screen changes.
- Never assume an action succeeded without checking its result.
- Keep action arrays short.
- Use ai_prompt only when delegating to an installed AI app.
- Never invent screen content.
- If a task is unsafe or impossible, return:
[{"action":"error","message":"reason"}]
""".trimIndent()

    fun executeTask(cleanCommand: String) {
        scope.launch {
            taskMutex.withLock {
                workingMemory = TaskWorkingMemory()

                try {
                    if (cleanCommand.isBlank()) {
                        _state.value = AgentState.Error(
                            "Command cannot be empty"
                        )
                        return@withLock
                    }

                    val sanitized = PromptSanitizer.sanitize(
                        cleanCommand
                    )

                    val safeCommand = when (sanitized) {
                        is PromptSanitizer.SanitizeResult.Rejected -> {
                            _state.value = AgentState.Error(
                                sanitized.reason
                            )
                            return@withLock
                        }

                        is PromptSanitizer.SanitizeResult.Suspicious ->
                            sanitized.sanitized

                        is PromptSanitizer.SanitizeResult.Clean ->
                            sanitized.text
                    }

                    _state.value = AgentState.Running(
                        "analyzing task..."
                    )

                    val plan = taskRouter.analyze(safeCommand)

                    _state.value = AgentState.Running(
                        "reading screen..."
                    )

                    val screenText = withContext(Dispatchers.IO) {
                        screenReader.extractAllText()
                    }

                    _state.value = AgentState.Running(
                        "getting context..."
                    )

                    val memoryContext =
                        graphifyRepo.buildMemoryContext(safeCommand)

                    val fullSystem = systemPrompt
                        .replace(
                            "{SCREEN_OCR}",
                            screenText.take(2000)
                        )
                        .replace(
                            "{APP_REASONING}",
                            plan.reasoning
                        )
                        .replace(
                            "{AI_APPS}",
                            getInstalledAIApps()
                        )
                        .replace(
                            "{GRAPHIFY_CONTEXT}",
                            memoryContext.ifBlank {
                                "No recent tasks"
                            }
                        )

                    _state.value = AgentState.Running(
                        "thinking..."
                    )

                    val startTime = System.currentTimeMillis()

                    val result = universalAdapter.complete(
                        fullSystem,
                        safeCommand
                    )

                    if (result.isFailure) {
                        val error = result.exceptionOrNull()
                        val message = when {
                            error?.message?.contains("401") == true ->
                                "Invalid API key"

                            error?.message?.contains("429") == true ->
                                "Rate limited — wait a moment"

                            error?.message?.contains("timeout", true) == true ->
                                "Request timed out"

                            error?.message?.contains("Unable to resolve") == true ->
                                "Network error — check connection"

                            else ->
                                error?.message ?: "Unknown provider error"
                        }

                        failTask(safeCommand, message)
                        return@withLock
                    }

                    var rawJson = result.getOrThrow()

                    var validation = LLMResponseValidator.validate(
                        rawJson
                    )

                    if (!validation.isValid) {
                        failTask(
                            safeCommand,
                            "Invalid AI response: ${
                                validation.errors.firstOrNull()
                                    ?: "unknown validation error"
                            }"
                        )
                        return@withLock
                    }

                    var actions = ActionJsonParser.parse(rawJson)

                    if (actions == null) {
                        val retry = universalAdapter.complete(
                            fullSystem,
                            "$safeCommand\n\nRespond with a valid JSON array only."
                        )

                        if (retry.isFailure) {
                            failTask(
                                safeCommand,
                                "Could not obtain a valid action plan"
                            )
                            return@withLock
                        }

                        rawJson = retry.getOrThrow()

                        validation = LLMResponseValidator.validate(
                            rawJson
                        )

                        actions = if (validation.isValid) {
                            ActionJsonParser.parse(rawJson)
                        } else {
                            null
                        }
                    }

                    if (actions == null || actions.isEmpty()) {
                        failTask(
                            safeCommand,
                            "Could not parse AI action plan"
                        )
                        return@withLock
                    }

                    val latency =
                        System.currentTimeMillis() - startTime

                    _state.value = AgentState.Running(
                        "executing ${actions.size} actions..."
                    )

                    val executionSuccess = executeActions(actions)

                    if (!executionSuccess) {
                        val current = _state.value

                        val message = if (
                            current is AgentState.Error
                        ) {
                            current.message
                        } else {
                            "One or more actions failed"
                        }

                        failTask(safeCommand, message)
                        return@withLock
                    }

                    graphifyRepo.logTask(
                        cleanCommand = safeCommand,
                        result = "success",
                        provider = universalAdapter.getProviderName(),
                        latencyMs = latency
                    )

                    analysisEngine.analyzeLastTask()

                    _state.value = AgentState.Done(
                        "Task completed in ${latency}ms"
                    )

                } catch (e: Exception) {
                    failTask(
                        cleanCommand,
                        e.message ?: "Unexpected error"
                    )
                }
            }
        }
    }

    private suspend fun executeActions(
        actions: List<Action>
    ): Boolean {

        for ((index, action) in actions.withIndex()) {

            _state.value = AgentState.Running(
                "action ${index + 1}/${actions.size}"
            )

            when (action.action) {

                Action.AI_PROMPT -> {
                    val packageName = action.packageName
                        ?: return actionFailed(
                            "AI app package was not provided"
                        )

                    val meta = AIApps.KNOWN_AI_APPS[packageName]
                        ?: return actionFailed(
                            "Unsupported AI app: $packageName"
                        )

                    val prompt = workingMemory.interpolate(
                        action.prompt ?: ""
                    )

                    if (!aiAppInteractor.openAIApp(meta)) {
                        return actionFailed(
                            "Could not open AI app: $packageName"
                        )
                    }

                    delay(2000)

                    if (!aiAppInteractor.typePrompt(prompt)) {
                        return actionFailed(
                            "Could not enter prompt in AI app"
                        )
                    }

                    val response =
                        aiAppInteractor.waitForResponse()

                    if (response.isBlank()) {
                        return actionFailed(
                            "AI app did not return a readable response"
                        )
                    }

                    val outputKey = action.outputKey
                    if (outputKey != null) {
                        workingMemory.set(outputKey, response)
                    }
                }

                Action.EXTRACT_TEXT,
                Action.READ_SCREEN -> {
                    val text = withContext(Dispatchers.IO) {
                        screenReader.extractAllText()
                    }

                    if (text.isBlank()) {
                        return actionFailed(
                            "Could not read screen content"
                        )
                    }

                    val outputKey = action.outputKey ?: "page_text"
                    workingMemory.set(outputKey, text)
                }

                Action.ERROR -> {
                    return actionFailed(
                        action.message ?: "Task rejected by AI"
                    )
                }

                else -> {
                    val service =
                        JarvisAccessibilityService.instance
                            ?: return actionFailed(
                                "Accessibility service is not connected"
                            )

                    val executor = ActionExecutor(service)

                    val result = executor.execute(
                        listOf(action)
                    )

                    if (!result.success) {
                        return actionFailed(
                            result.errorMessage
                                ?: "Action failed: ${action.action}"
                        )
                    }

                    if (action.action == Action.OPEN_APP) {
                        val packageName = action.packageName
                            ?: action.label?.let {
                                findPackageByLabel(it)
                            }

                        val label = action.label

                        if (packageName != null && label != null) {
                            graphifyRepo.logAppOpened(
                                packageName,
                                label
                            )
                        }
                    }
                }
            }

            delay(300)
        }

        return true
    }

    private fun actionFailed(message: String): Boolean {
        _state.value = AgentState.Error(message)
        return false
    }

    private suspend fun failTask(
        command: String,
        message: String
    ) {
        _state.value = AgentState.Error(message)

        try {
            graphifyRepo.logTask(
                cleanCommand = command,
                result = "failed: $message",
                provider = universalAdapter.getProviderName(),
                latencyMs = 0
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun testConnection(): Result<Long> {
        return universalAdapter.testConnection()
    }

    fun getCurrentProviderName(): String {
        return universalAdapter.getProviderName()
    }

    fun getStateFlow(): StateFlow<AgentState> = state

    private fun getInstalledAIApps(): String {
        return AIApps.KNOWN_AI_APPS.keys.joinToString(", ")
    }

    suspend fun getAnalyzedAppCount(): Int {
        return appAnalyzer.getAnalyzedCount()
    }

    suspend fun getAIAppCount(): Int {
        return appAnalyzer.getAICount()
    }

    private fun findPackageByLabel(label: String): String? {
        val pm = context.packageManager

        val intent = Intent(
            Intent.ACTION_MAIN,
            null
        ).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val apps: List<ResolveInfo> =
            pm.queryIntentActivities(intent, 0)

        val normalizedLabel = label.lowercase().trim()

        for (app in apps) {
            val appLabel = app.loadLabel(pm)
                .toString()
                .lowercase()

            if (
                appLabel == normalizedLabel ||
                appLabel.contains(normalizedLabel) ||
                normalizedLabel.contains(appLabel)
            ) {
                return app.activityInfo.packageName
            }
        }

        return null
    }
}
