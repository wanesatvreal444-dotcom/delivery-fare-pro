package lk.deliveryfarepro

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("dfp", MODE_PRIVATE) }
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun page(title: String): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFFF4F7F5.toInt())
        }
        val heading = TextView(this).apply {
            text = title; textSize = 25f; setTextColor(0xFF123B2B.toInt())
            setPadding(0, 8, 0, 18)
        }
        root.addView(heading)
        val scroll = ScrollView(this)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        return body
    }

    private fun button(label: String, action: () -> Unit) {
        body.addView(Button(this).apply { text = label; setOnClickListener { action() } })
    }
    private fun text(label: String, size: Float = 16f) {
        body.addView(TextView(this).apply {
            text = label; textSize = size; setTextColor(0xFF1C2923.toInt())
            setPadding(0, 8, 0, 8)
        })
    }
    private fun field(hint: String, value: String = ""): EditText {
        return EditText(this).apply { this.hint = hint; setText(value); textSize = 16f }
            .also { body.addView(it) }
    }

    private fun showHome() {
        page("Delivery Fare Pro")
        text("Uber Eats + PickMe Food", 17f)
        text("Live order reading is experimental until tested against both driver apps.")
        button("Fare Calculator") { showCalculator() }
        button("Location Safety Manager") { showAreas() }
        button("Order History & Reports") { showHistory() }
        button("Overlay & Accessibility Setup") { showPermissions() }
        button("Profit Settings") { showProfitSettings() }
    }

    private fun showCalculator() {
        page("Fare Calculator")
        val fare = field("Total offer amount (LKR)")
        val pickup = field("Pickup distance (km)")
        val drop = field("Delivery distance (km)")
        val platform = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Uber Eats", "PickMe", "Manual"))
            body.addView(this)
        }
        val minutes = field("Estimated minutes (optional)")
        val result = TextView(this).apply { textSize = 18f; setPadding(0, 16, 0, 16) }
        body.addView(result)
        button("Calculate & Save") {
            val f = fare.text.toString().toDoubleOrNull() ?: 0.0
            val p = pickup.text.toString().toDoubleOrNull() ?: 0.0
            val d = drop.text.toString().toDoubleOrNull() ?: 0.0
            val km = p + d
            if (f <= 0 || km <= 0) { result.text = "Enter a valid fare and distance."; return@button }
            val fuelRate = prefs.getString("fuel_per_km", "18")?.toDoubleOrNull() ?: 18.0
            val fuel = km * fuelRate
            val profit = f - fuel
            val perKm = f / km
            val verdict = if (perKm < 30.0) "NOT WORTH IT – below Rs. 30/km" else "GOOD FARE – Rs. 30/km or more"
            result.text = String.format(Locale.US,
                "Total distance: %.2f km\nFare/km: Rs. %.2f\n%s\nEstimated fuel: Rs. %.2f\nEstimated profit: Rs. %.2f",
                km, perKm, verdict, fuel, profit)
            saveOrder(platform.selectedItem.toString(), f, km, minutes.text.toString(), "", profit)
        }
        button("Back") { showHome() }
    }

    private fun showProfitSettings() {
        page("Petrol & Profit Settings")
        val rate = field("Estimated petrol cost per km (LKR)", prefs.getString("fuel_per_km", "18") ?: "18")
        button("Save") {
            val v = rate.text.toString().toDoubleOrNull()
            if (v == null || v < 0) Toast.makeText(this, "Enter a valid value", Toast.LENGTH_SHORT).show()
            else { prefs.edit().putString("fuel_per_km", v.toString()).apply(); Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show() }
        }
        button("Back") { showHome() }
    }

    private fun showAreas() {
        page("Location Safety Manager")
        text("Add areas you want to allow or block. Matching uses the destination text/aliases available on the offer screen. If the location is uncertain, the app must show YELLOW – UNKNOWN.")
        val arr = JSONArray(prefs.getString("areas", "[]"))
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            text("${a.optString("name")}  •  ${a.optString("rule")}  •  ${a.optString("hours")}\nAliases: ${a.optString("aliases")}")
            button("Edit / Delete ${a.optString("name")}") { editArea(i) }
        }
        button("+ Add Area") { editArea(-1) }
        button("Back") { showHome() }
    }

    private fun editArea(index: Int) {
        val oldArr = JSONArray(prefs.getString("areas", "[]"))
        val old = if (index >= 0) oldArr.optJSONObject(index) ?: JSONObject() else JSONObject()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(30, 10, 30, 0) }
        fun input(hint: String, value: String): EditText = EditText(this).apply { this.hint = hint; setText(value); box.addView(this) }
        val name = input("Area name", old.optString("name"))
        val aliases = input("Alternative names, comma separated", old.optString("aliases"))
        val rule = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("ALLOW", "BLOCK", "TIME_RESTRICTED"))
            setSelection(listOf("ALLOW", "BLOCK", "TIME_RESTRICTED").indexOf(old.optString("rule", "ALLOW")).coerceAtLeast(0))
            box.addView(this)
        }
        val hours = input("Allowed hours for time restriction (e.g. 06:00-19:00)", old.optString("hours", "06:00-19:00"))
        AlertDialog.Builder(this).setTitle(if (index < 0) "Add area" else "Edit area").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val updated = JSONArray()
                for (i in 0 until oldArr.length()) if (i != index) updated.put(oldArr.getJSONObject(i))
                updated.put(JSONObject().put("name", name.text.toString().trim())
                    .put("aliases", aliases.text.toString().trim())
                    .put("rule", rule.selectedItem.toString()).put("hours", hours.text.toString().trim()))
                prefs.edit().putString("areas", updated.toString()).apply()
                showAreas()
            }
            .setNeutralButton(if (index >= 0) "Delete" else "Cancel") { _, _ ->
                if (index >= 0) {
                    val updated = JSONArray()
                    for (i in 0 until oldArr.length()) if (i != index) updated.put(oldArr.getJSONObject(i))
                    prefs.edit().putString("areas", updated.toString()).apply()
                    showAreas()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun saveOrder(platform: String, fare: Double, km: Double, minutes: String, destination: String, profit: Double) {
        val arr = JSONArray(prefs.getString("orders", "[]"))
        arr.put(JSONObject().put("platform", platform).put("fare", fare).put("km", km)
            .put("minutes", minutes).put("destination", destination).put("profit", profit).put("time", System.currentTimeMillis()))
        prefs.edit().putString("orders", arr.toString()).apply()
    }

    private fun showHistory(period: String = "ALL") {
        page("Order History & Reports")
        text("Select report period")
        button("Today") { showHistory("DAY") }
        button("Last 7 days") { showHistory("WEEK") }
        button("This month") { showHistory("MONTH") }
        button("All time") { showHistory("ALL") }
        val now = System.currentTimeMillis()
        val cutoff = when (period) {
            "DAY" -> now - 24L * 60 * 60 * 1000
            "WEEK" -> now - 7L * 24 * 60 * 60 * 1000
            "MONTH" -> now - 30L * 24 * 60 * 60 * 1000
            else -> 0L
        }
        val all = JSONArray(prefs.getString("orders", "[]"))
        val arr = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.getJSONObject(i)
            if (item.optLong("time") >= cutoff) arr.put(item)
        }
        var totalFare = 0.0; var totalProfit = 0.0; var uber = 0.0; var pickme = 0.0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val f = o.optDouble("fare"); val p = o.optDouble("profit")
            totalFare += f; totalProfit += p
            if (o.optString("platform") == "Uber Eats") uber += f
            if (o.optString("platform") == "PickMe") pickme += f
            text("${o.optString("platform")} • Rs. ${"%.2f".format(f)} • ${"%.2f".format(o.optDouble("km"))} km")
        }
        text("Period: $period\nSaved orders: ${arr.length()}\nTotal recorded fare: Rs. ${"%.2f".format(totalFare)}\nEstimated profit: Rs. ${"%.2f".format(totalProfit)}\nUber Eats: Rs. ${"%.2f".format(uber)}\nPickMe: Rs. ${"%.2f".format(pickme)}")
        button("Back") { showHome() }
    }

    private fun showPermissions() {
        page("Live Detection Setup")
        text("1. Allow 'Display over other apps' for the floating panel.\n2. Enable Delivery Fare Pro in Android Accessibility settings.\n3. Keep Uber Eats / PickMe order screens visible when testing.\n\nThe reader currently extracts visible text and attempts basic fare/distance parsing. Both driver apps must be tested; layouts may change and some fields may not be exposed to Android Accessibility.")
        button("Open overlay permission") {
            if (android.os.Build.VERSION.SDK_INT >= 23) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("Open Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Back") { showHome() }
    }
}
