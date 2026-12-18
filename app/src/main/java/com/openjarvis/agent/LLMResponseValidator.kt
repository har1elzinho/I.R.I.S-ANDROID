
package com.openjarvis.agent

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object LLMResponseValidator {

    private val knownActions = setOf(
        Action.OPEN_APP,
        Action.TAP,
        Action.TAP_COORDS,
        Action.LONG_PRESS,
        Action.TYPE,
        Action.CLEAR_TYPE,
        Action.SWIPE,
        Action.SCROLL,
        Action.PRESS_BACK,
        Action.PRESS_HOME,
        Action.PRESS_RECENTS,
        Action.WAIT_FOR,
        Action.SCREENSHOT,
        Action.READ_SCREEN,
        Action.EXTRACT_TEXT,
        Action.AI_PROMPT,
        Action.ERROR
    )

    fun validate(rawResponse: String): ValidationResult {
        val clean = rawResponse.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        if (clean.isBlank()) {
            return invalid("Empty AI response")
        }

        val parsed = try {
            if (clean.startsWith("{")) {
                JSONArray().put(JSONObject(clean))
            } else {
                JSONArray(clean)
            }
        } catch (e: JSONException) {
            return invalid("Invalid JSON: ${e.message}")
        }

        if (parsed.length() == 0) {
            return invalid("Action list is empty")
        }

        if (parsed.length() > 20) {
            return invalid("Action plan exceeds the 20-step safety limit")
        }

        val actions = mutableListOf<Action>()
        val errors = mutableListOf<String>()

        for (i in 0 until parsed.length()) {
            val obj = try {
                parsed.getJSONObject(i)
            } catch (e: Exception) {
                errors.add("Item $i is not a valid object")
                continue
            }

            val actionType = obj.optString("action", "")

            if (actionType !in knownActions) {
                errors.add("Unsupported action: $actionType")
                continue
            }

            val action = try {
                parseAction(obj)
            } catch (e: Exception) {
                errors.add("Could not parse action $i: ${e.message}")
                continue
            }

            val argumentError = validateArguments(action)

            if (argumentError != null) {
                errors.add("Action $i: $argumentError")
                continue
            }

            actions.add(action)
        }

        val valid = errors.isEmpty() && actions.isNotEmpty()

        return ValidationResult(
            isValid = valid,
            actions = actions,
            errors = errors,
            wasRepaired = false
        )
    }

    private fun validateArguments(action: Action): String? {
        return when (action.action) {

            Action.OPEN_APP ->
                if (action.packageName.isNullOrBlank() &&
                    action.label.isNullOrBlank()
                ) "Application package or label is required"
                else null

            Action.TAP, Action.LONG_PRESS ->
                if (action.text.isNullOrBlank())
                    "Text argument is required"
                else null

            Action.TAP_COORDS ->
                if (action.x == null || action.y == null ||
                    action.x < 0 || action.y < 0
                ) "Valid coordinates are required"
                else null

            Action.TYPE, Action.CLEAR_TYPE ->
                if (action.value == null)
                    "Text value is required"
                else null

            Action.SWIPE, Action.SCROLL ->
                if (action.direction !in
                    setOf("up", "down", "left", "right")
                ) "Valid direction is required"
                else null

            Action.WAIT_FOR ->
                if (action.text.isNullOrBlank())
                    "Expected text is required"
                else if (action.timeoutMs <= 0L)
                    "Timeout must be positive"
                else null

            Action.AI_PROMPT ->
                if (action.packageName.isNullOrBlank() ||
                    action.prompt.isNullOrBlank()
                ) "AI package and prompt are required"
                else null

            Action.ERROR ->
                if (action.message.isNullOrBlank())
                    "Error message is required"
                else null

            else -> null
        }
    }

    private fun parseAction(obj: JSONObject): Action {
        return Action(
            action = obj.getString("action"),
            packageName = obj.optString("package")
                .takeIf { it.isNotBlank() && it != "null" },
            label = obj.optString("label")
                .takeIf { it.isNotBlank() && it != "null" },
            text = obj.optString("text")
                .takeIf { it.isNotBlank() && it != "null" },
            value = obj.optString("value")
                .takeIf { it != "null" },
            hint = obj.optString("hint")
                .takeIf { it.isNotBlank() && it != "null" },
            direction = obj.optString("direction")
                .takeIf { it.isNotBlank() && it != "null" },
            x = if (obj.has("x") && !obj.isNull("x"))
                obj.getInt("x") else null,
            y = if (obj.has("y") && !obj.isNull("y"))
                obj.getInt("y") else null,
            distance = obj.optString("distance")
                .takeIf { it.isNotBlank() && it != "null" },
            timeoutMs = obj.optLong("timeout_ms", 3000L),
            message = obj.optString("message")
                .takeIf { it.isNotBlank() && it != "null" },
            prompt = obj.optString("prompt")
                .takeIf { it.isNotBlank() && it != "null" },
            outputKey = obj.optString("outputKey")
                .takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun invalid(message: String): ValidationResult {
        return ValidationResult(
            isValid = false,
            actions = emptyList(),
            errors = listOf(message),
            wasRepaired = false
        )
    }

    data class ValidationResult(
        val isValid: Boolean,
        val actions: List<Action>,
        val errors: List<String>,
        val wasRepaired: Boolean
    )
}
