package lk.deliveryfarepro

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

class OrderReaderService : AccessibilityService() {
    private var panel: TextView? = null
    private var windowManager: WindowManager? = null
    private val handler = Handler(Looper.getMainLooper())

    // Hide shortly after the offer screen disappears or the driver switches away.
    private val hidePanelRunnable = Runnable { hidePanel() }
    // Safety fallback in case the driver app does not send a screen-change event.
    private val maximumOfferRunnable = Runnable { hidePanel() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val pkg = event.packageName?.toString().orEmpty()
        val lowerPkg = pkg.lowercase()
        val isDriverApp = lowerPkg.contains("uber") || lowerPkg.contains("pickme")

        if (!isDriverApp) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                scheduleHide(1200L)
            }
            return
        }

        val lines = mutableListOf<String>()
        event.text?.forEach { if (!it.isNullOrBlank()) lines.add(it.toString()) }
        rootInActiveWindow?.let { root ->
            fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
                if (node == null) return
                node.text?.toString()?.takeIf { it.isNotBlank() }?.let { lines.add(it) }
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }
            walk(root)
            root.recycle()
        }

        val content = lines.distinct().joinToString(" • ")
        val money = Regex("(?:LKR|Rs\\.?|රු)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
            .find(content)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
        val distances = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*km", RegexOption.IGNORE_CASE)
            .findAll(content).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()

        if (money != null && money > 0 && distances.isNotEmpty()) {
            // PickMe may show pickup, delivery AND total distance. Do not add all three.
            val km = if (lowerPkg.contains("pickme") && distances.size >= 3) {
                distances.take(2).sum()
            } else if (lowerPkg.contains("pickme") && distances.size == 2) {
                distances.sum()
            } else {
                distances.maxOrNull() ?: 0.0
            }

            if (km > 0) {
                val rate = money / km
                val verdict = if (rate < 30.0) "NOT WORTH IT" else "GOOD FARE"
                showPanel("$pkg\nRs. %.2f  •  %.2f km\nRs. %.2f/km  •  %s".format(money, km, rate, verdict))
                return
            }
        }

        // A driver-app screen change with no readable offer means the ring/offer is over.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            scheduleHide(1200L)
        }
    }

    private fun scheduleHide(delayMs: Long) {
        handler.removeCallbacks(hidePanelRunnable)
        handler.postDelayed(hidePanelRunnable, delayMs)
    }

    private fun showPanel(message: String) {
        if (!SettingsGate.canOverlay(this)) return
        handler.removeCallbacks(hidePanelRunnable)
        handler.removeCallbacks(maximumOfferRunnable)
        if (windowManager == null) windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (panel == null) {
            panel = TextView(this).apply {
                setPadding(22, 16, 22, 16)
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xE6195C43.toInt())
                textSize = 14f
            }
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                       else WindowManager.LayoutParams.TYPE_PHONE
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 90 }
            try { windowManager?.addView(panel, params) } catch (_: Exception) { panel = null; return }
        }
        panel?.text = message
        handler.postDelayed(maximumOfferRunnable, 60000L)
    }

    private fun hidePanel() {
        handler.removeCallbacks(hidePanelRunnable)
        handler.removeCallbacks(maximumOfferRunnable)
        try {
            panel?.let { windowManager?.removeView(it) }
        } catch (_: Exception) { }
        panel = null
    }

    override fun onInterrupt() { hidePanel() }

    override fun onDestroy() {
        hidePanel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
