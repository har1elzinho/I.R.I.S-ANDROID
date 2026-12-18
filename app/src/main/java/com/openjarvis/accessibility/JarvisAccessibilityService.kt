
package com.openjarvis.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()

        // O Android já carrega as configurações definidas
        // em accessibility_service_config.xml.
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Eventos poderão ser processados futuramente.
    }

    override fun onInterrupt() {
        // Chamado quando o serviço é interrompido pelo sistema.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }

        super.onDestroy()
    }

    fun openAppByPackage(packageName: String) {
        try {
            val intent = packageManager
                .getLaunchIntentForPackage(packageName)

            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun openAppByLabel(label: String): Boolean {
        return try {
            val pm = packageManager

            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }

            val apps = pm.queryIntentActivities(intent, 0)
            val normalizedLabel = label.trim().lowercase()

            if (normalizedLabel.isBlank()) {
                return false
            }

            for (app in apps) {
                val appLabel = app.loadLabel(pm)
                    .toString()
                    .lowercase()

                if (
                    appLabel.contains(normalizedLabel) ||
                    normalizedLabel.contains(appLabel)
                ) {
                    openAppByPackage(app.activityInfo.packageName)
                    return true
                }
            }

            false
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun tapByText(text: String): Boolean {
        if (text.isBlank()) return false

        val rootNode = rootInActiveWindow ?: return false
        val node = findNodeByText(rootNode, text)

        if (node != null) {
            val result = try {
                node.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK
                )
            } catch (e: Exception) {
                false
            }

            node.recycle()
            return result
        }

        return false
    }

    fun typeText(text: String): Boolean {
        val rootNode = rootInActiveWindow ?: return false

        return try {
            val focused = rootNode.findFocus(
                AccessibilityNodeInfo.FOCUS_INPUT
            )

            if (focused != null) {
                val arguments = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        text
                    )
                }

                val result = focused.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    arguments
                )

                focused.recycle()
                result
            } else {
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            rootNode.recycle()
        }
    }

    fun pressBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun pressHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun pressRecents(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    private fun findNodeByText(
        root: AccessibilityNodeInfo,
        text: String
    ): AccessibilityNodeInfo? {

        val normalizedText = text.trim().lowercase()
        if (normalizedText.isBlank()) return null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()

            val nodeText = node.text
                ?.toString()
                ?.lowercase()

            val contentDesc = node.contentDescription
                ?.toString()
                ?.lowercase()

            val matches =
                nodeText?.contains(normalizedText) == true ||
                contentDesc?.contains(normalizedText) == true

            if (matches && node.isClickable && node.isVisibleToUser) {
                // Libera os nós que ainda estavam aguardando na fila.
                while (queue.isNotEmpty()) {
                    queue.removeFirst().recycle()
                }

                // O chamador será responsável por reciclar este nó.
                return node
            }

            for (i in 0 until node.childCount) {
                try {
                    node.getChild(i)?.let { child ->
                        queue.add(child)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            node.recycle()
        }

        return null
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }
}
