
package com.openjarvis.accessibility

import android.graphics.Rect
import com.openjarvis.agent.Action
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class ActionExecutor(
    private val service: JarvisAccessibilityService
) {

    suspend fun execute(
        actions: List<Action>
    ): ExecutionResult = withContext(Dispatchers.Main) {

        val results = mutableListOf<ActionResult>()

        for (action in actions) {
            val result = try {
                executeStep(action)
            } catch (e: Exception) {
                ActionResult(
                    action,
                    false,
                    e.message ?: "Unexpected execution error"
                )
            }

            results.add(result)

            if (!result.success) {
                return@withContext ExecutionResult(
                    partialResults = results.toList(),
                    success = false,
                    errorMessage = result.errorMessage
                )
            }

            delay(500)
        }

        ExecutionResult(
            partialResults = results.toList(),
            success = true,
            errorMessage = null
        )
    }

    private suspend fun executeStep(
        action: Action
    ): ActionResult {

        val success = when (action.action) {

            Action.OPEN_APP -> {
                val packageName = action.packageName
                val label = action.label

                when {
                    packageName != null ->
                        service.openAppByPackage(packageName)

                    label != null ->
                        service.openAppByLabel(label)

                    else -> false
                }
            }

            Action.TAP ->
                action.text?.let { service.tapByText(it) } ?: false

            Action.TAP_COORDS ->
                if (action.x != null && action.y != null) {
                    service.tapCoordinates(action.x, action.y)
                } else false

            Action.LONG_PRESS ->
                action.text?.let {
                    service.longPressByText(it)
                } ?: false

            Action.TYPE ->
                action.value?.let { service.typeText(it) } ?: false

            Action.CLEAR_TYPE -> {
                val cleared = service.typeText("")
                val typed = if (cleared) {
                    service.typeText(action.value ?: "")
                } else false
                cleared && typed
            }

            Action.SWIPE ->
                action.direction?.let {
                    service.swipe(it, action.distance ?: "medium")
                } ?: false

            Action.SCROLL ->
                action.direction?.let {
                    service.swipe(it, "medium")
                } ?: false

            Action.PRESS_BACK ->
                service.pressBack()

            Action.PRESS_HOME ->
                service.pressHome()

            Action.PRESS_RECENTS ->
                service.pressRecents()

            Action.READ_SCREEN,
            Action.EXTRACT_TEXT -> {
                val text = service.readScreen()
                text.isNotBlank()
            }

            Action.WAIT_FOR -> {
                val expected = action.text
                if (expected.isNullOrBlank()) {
                    false
                } else {
                    waitForText(expected, action.timeoutMs)
                }
            }

            Action.SCREENSHOT -> false

            Action.AI_PROMPT ->
                false

            Action.ERROR ->
                false

            else -> false
        }

        val error = if (!success) {
            when (action.action) {
                Action.OPEN_APP -> "Could not open application"
                Action.TAP -> "Could not tap requested text"
                Action.TAP_COORDS -> "Could not tap coordinates"
                Action.LONG_PRESS -> "Could not long press element"
                Action.TYPE -> "Could not type text"
                Action.CLEAR_TYPE -> "Could not clear and type text"
                Action.SWIPE, Action.SCROLL -> "Could not perform gesture"
                Action.WAIT_FOR -> "Expected text was not found"
                Action.SCREENSHOT -> "Screenshot action is not implemented yet"
                Action.AI_PROMPT -> "AI_PROMPT must be handled by AgentCore"
                Action.ERROR -> action.message ?: "Action reported an error"
                else -> "Action failed: ${action.action}"
            }
        } else null

        return ActionResult(action, success, error)
    }

    private suspend fun waitForText(
        expected: String,
        timeoutMs: Long
    ): Boolean {
        val start = System.currentTimeMillis()

        while (System.currentTimeMillis() - start < timeoutMs.coerceAtLeast(0L)) {
            val currentText = service.readScreen()

            if (currentText.contains(expected, ignoreCase = true)) {
                return true
            }

            delay(300)
        }

        return false
    }

    data class ActionResult(
        val action: Action,
        val success: Boolean,
        val errorMessage: String?
    )

    data class ExecutionResult(
        val partialResults: List<ActionResult>,
        val success: Boolean,
        val errorMessage: String?
    )
}
