
package com.openjarvis.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.GestureDescription

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun openAppByPackage(packageName: String): Boolean {
        if (packageName.isBlank()) return false

        return try {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
                ?: return false

            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun openAppByLabel(label: String): Boolean {
        if (label.isBlank()) return false

        return try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }

            val apps = packageManager.queryIntentActivities(intent, 0)
            val normalized = label.trim().lowercase()

            val match = apps.firstOrNull {
                val appLabel = it.loadLabel(packageManager)
                    .toString().lowercase()

                appLabel == normalized ||
                    appLabel.contains(normalized)
            }

            match?.let {
                openAppByPackage(it.activityInfo.packageName)
            } ?: false

        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun tapByText(text: String): Boolean {
        if (text.isBlank()) return false

        val root = rootInActiveWindow ?: return false

        return try {
            val node = findNodeByText(root, text)
            node?.let {
                try {
                    it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } finally {
                    it.recycle()
                }
            } ?: false
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            root.recycle()
        }
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false

        return try {
            val focused = root.findFocus(
                AccessibilityNodeInfo.FOCUS_INPUT
            ) ?: return false

            try {
                val arguments = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        text
                    )
                }

                focused.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    arguments
                )
            } finally {
                focused.recycle()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            root.recycle()
        }
    }

    fun tapCoordinates(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0) return false

        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    100
                )
            )
            .build()

        return dispatchGesture(gesture, null, null)
    }

    fun longPressByText(text: String): Boolean {
        if (text.isBlank()) return false

        val root = rootInActiveWindow ?: return false

        return try {
            val node = findNodeByText(root, text) ?: return false

            try {
                node.performAction(
                    AccessibilityNodeInfo.ACTION_LONG_CLICK
                )
            } finally {
                node.recycle()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            root.recycle()
        }
    }

    fun swipe(
        direction: String,
        distance: String = "medium"
    ): Boolean {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()

        val amount = when (distance.lowercase()) {
            "short" -> 0.20f
            "long" -> 0.70f
            else -> 0.40f
        }

        val centerX = width / 2f
        val centerY = height / 2f

        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float

        when (direction.lowercase()) {
            "up" -> {
                startX = centerX
                startY = centerY + height * amount / 2
                endX = centerX
                endY = centerY - height * amount / 2
            }
            "down" -> {
                startX = centerX
                startY = centerY - height * amount / 2
                endX = centerX
                endY = centerY + height * amount / 2
            }
            "left" -> {
                startX = centerX + width * amount / 2
                startY = centerY
                endX = centerX - width * amount / 2
                endY = centerY
            }
            "right" -> {
                startX = centerX - width * amount / 2
                startY = centerY
                endX = centerX + width * amount / 2
                endY = centerY
            }
            else -> return false
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    350
                )
            )
            .build()

        return dispatchGesture(gesture, null, null)
    }

    fun pressBack(): Boolean =
        performGlobalAction(GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean =
        performGlobalAction(GLOBAL_ACTION_HOME)

    fun pressRecents(): Boolean =
        performGlobalAction(GLOBAL_ACTION_RECENTS)

    fun readScreen(): String {
        val root = rootInActiveWindow ?: return ""

        return try {
            val result = StringBuilder()
            collectText(root, result)
            result.toString().trim()
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        } finally {
            root.recycle()
        }
    }

    private fun collectText(
        node: AccessibilityNodeInfo,
        output: StringBuilder
    ) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let {
            output.append(it).append('\n')
        }

        node.contentDescription?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let {
                output.append(it).append('\n')
            }

        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (e: Exception) {
                null
            }

            if (child != null) {
                try {
                    collectText(child, output)
                } finally {
                    child.recycle()
                }
            }
        }
    }

    private fun findNodeByText(
        root: AccessibilityNodeInfo,
        text: String
    ): AccessibilityNodeInfo? {
        val normalized = text.trim().lowercase()
        if (normalized.isBlank()) return null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()

            val nodeText = node.text?.toString()?.lowercase()
            val description = node.contentDescription
                ?.toString()?.lowercase()

            val matches =
                nodeText?.contains(normalized) == true ||
                description?.contains(normalized) == true

            if (matches && node.isVisibleToUser && node.isClickable) {
                while (queue.isNotEmpty()) {
                    queue.removeFirst().recycle()
                }
                return node
            }

            for (i in 0 until node.childCount) {
                try {
                    node.getChild(i)?.let { queue.add(it) }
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
