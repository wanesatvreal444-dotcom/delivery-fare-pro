package lk.deliveryfarepro

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

class OrderReaderService : AccessibilityService() {
    private var panel: TextView? = null
    private var windowManager: WindowManager? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hidePanelRunnable = Runnable { hidePanel() }
    private val maximumOfferRunnable = Runnable { hidePanel() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val lowerPkg = pkg.lowercase()
        val isUber = lowerPkg.contains("uber")
        val isPickMe = lowerPkg.contains("pickme")

        if (!isUber && !isPickMe) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) scheduleHide(1000L)
            return
        }

        val lines = mutableListOf<String>()
        event.text?.forEach { value ->
            value?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
        }

        val root = rootInActiveWindow
        if (root != null) {
            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null) return
                listOfNotNull(
                    node.text?.toString(),
                    node.contentDescription?.toString(),
                    node.hintText?.toString(),
                    node.paneTitle?.toString()
                ).map { it.trim() }.filter { it.isNotEmpty() }.forEach { lines.add(it) }
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }
            walk(root)
            root.recycle()
        }

        val content = lines.distinct().joinToString(" • ")
        if (content.isBlank()) {
            if (isUber && event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                showPanel("UBER SCREEN DETECTED\\nNo readable offer text yet")
            } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                scheduleHide(1200L)
            }
            return
        }

        // Accept common Sri Lankan fare labels and plain currency formats.
        val moneyRegex = Regex("(?:LKR|Rs\\.?|රු\\.?|රුපියල්)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
        val money = moneyRegex.find(content)?.groupValues?.getOrNull(1)
            ?.replace(",", "")?.toDoubleOrNull()

        val distances = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(?:km|kms|kilometers?)", RegexOption.IGNORE_CASE)
            .findAll(content).mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .filter { it > 0 }.toList()

        if (money != null && money > 0 && distances.isNotEmpty()) {
            val km = when {
                isPickMe && distances.size >= 3 -> distances[0] + distances[1]
                isPickMe && distances.size == 2 -> distances[0] + distances[1]
                isUber -> distances.maxOrNull() ?: 0.0
                else -> distances.maxOrNull() ?: 0.0
            }
            if (km > 0) {
                val rate = money / km
                val verdict = if (rate < 30.0) "NOT WORTH IT" else "GOOD FARE"
                showPanel("$pkg\nRs. %.2f  •  %.2f km\nRs. %.2f/km  •  %s".format(money, km, rate, verdict))
                return
            }
        }

        // Diagnostic state helps distinguish an inaccessible screen from a parser miss.
        if (isUber || isPickMe) {
            val appName = if (isUber) "UBER" else "PICKME"
            val fareState = if (money == null) "Fare: NOT READ" else "Fare: READ"
            val distanceState = if (distances.isEmpty()) "Distance: NOT READ" else "Distance: READ"
            showPanel("$appName SCREEN DETECTED\\n$fareState  •  $distanceState\\nWaiting for readable offer details")
        }

        // Do not hide on every content-change event: many apps emit partial updates
        // while the offer is still visible. Hide on a window/activity transition.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isUber) {
            scheduleHide(1500L)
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
            try {
                windowManager?.addView(panel, params)
                var startX = 0
                var startY = 0
                var touchX = 0f
                var touchY = 0f
                panel?.setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = params.x
                            startY = params.y
                            touchX = event.rawX
                            touchY = event.rawY
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            params.gravity = Gravity.TOP or Gravity.START
                            params.x = startX + (event.rawX - touchX).toInt()
                            params.y = startY + (event.rawY - touchY).toInt()
                            try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
                            true
                        }
                        else -> true
                    }
                }
            } catch (_: Exception) { panel = null; return }
        }
        panel?.text = message
        // Fallback timeout; actual offer-end detection still depends on app screen events.
        handler.postDelayed(maximumOfferRunnable, 60000L)
    }

    private fun hidePanel() {
        handler.removeCallbacks(hidePanelRunnable)
        handler.removeCallbacks(maximumOfferRunnable)
        try { panel?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        panel = null
    }

    override fun onInterrupt() { hidePanel() }

    override fun onDestroy() {
        hidePanel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
