
package com.openjarvis.intelligence

import android.content.Context
import com.openjarvis.accessibility.JarvisAccessibilityService
import com.openjarvis.accessibility.ScreenReader
import kotlinx.coroutines.delay

class AIAppInteractor(
    private val context: Context
) {

    private val screenReader = ScreenReader(context)
    private val workingMemory = TaskWorkingMemory()

    fun openAIApp(meta: AIAppMeta): Boolean {
        val service = JarvisAccessibilityService.instance
            ?: return false

        return try {
            val launchIntent = context.packageManager
                .getLaunchIntentForPackage(meta.packageName)
                ?: return false

            service.openAppByPackage(meta.packageName)
            true

        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun clearContext() {
        try {
            JarvisAccessibilityService.instance?.pressBack()
            delay(300)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun typePrompt(prompt: String): Boolean {
        return try {
            JarvisAccessibilityService.instance
                ?.typeText(prompt) ?: false
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun waitForResponse(
        timeoutMs: Long = 60_000
    ): String {

        val startTime = System.currentTimeMillis()
        var lastText = ""
        var sameCount = 0

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            delay(1000)

            val currentText = try {
                screenReader.extractAllText()
            } catch (e: Exception) {
                ""
            }

            if (currentText.isNotBlank() && currentText == lastText) {
                sameCount++

                if (sameCount >= 2) {
                    return currentText
                }
            } else {
                sameCount = 0
                lastText = currentText
            }
        }

        return lastText
    }

    fun extractResponse(meta: AIAppMeta): String {
        return try {
            when (meta.responseExtraction) {
                ResponseExtraction.SCREEN_TEXT ->
                    screenReader.extractAllText()

                ResponseExtraction.OCR_REQUIRED ->
                    screenReader.extractAllText()

                ResponseExtraction.COPY_BUTTON ->
                    tryCopyFromUI()

                ResponseExtraction.SHARE_MENU ->
                    tryShareFromUI()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
    }

    fun getWorkingMemory(): TaskWorkingMemory {
        return workingMemory
    }

    private fun tryCopyFromUI(): String {
        return screenReader.extractAllText()
    }

    private fun tryShareFromUI(): String {
        return screenReader.extractAllText()
    }
}
