package lk.deliveryfarepro

import android.content.Context
import android.provider.Settings

object SettingsGate {
    fun canOverlay(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)
}
