package lk.deliveryfarepro

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

class OrderReaderService : AccessibilityService() {
    private var panel: TextView? = null
    private var windowManager: WindowManager? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        val lowerPkg = pkg.lowercase()
        if (!lowerPkg.contains("uber") && !lowerPkg.contains("pickme")) return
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
        if (content.isBlank()) return
        val money = Regex("(?:LKR|Rs\\.?|රු)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
            .find(content)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
        val distances = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*km", RegexOption.IGNORE_CASE)
            .findAll(content).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()
        if (money != null && distances.isNotEmpty()) {
            val km = distances.sum()
            val rate = if (km > 0) money / km else 0.0
            val verdict = if (rate <= 30.0) "NOT WORTH IT" else "GOOD FARE"
            showPanel("$pkg\\nRs. %.2f  •  %.2f km\\nRs. %.2f/km  •  %s".format(money, km, rate, verdict))
        }
    }

    private fun showPanel(message: String) {
        if (!SettingsGate.canOverlay(this)) return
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
    }

    override fun onInterrupt() {}
    override fun onDestroy() {
        try { panel?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        panel = null
        super.onDestroy()
    }
}
