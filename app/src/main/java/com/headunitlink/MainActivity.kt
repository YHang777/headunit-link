package com.headunitlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            show()
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("BatteryLife", "UseSwitchCompatOrMaterialCode")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        findViewById<Switch>(R.id.run).apply {
            isChecked = LinkService.enabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> LinkService.setEnabled(this@MainActivity, on); show() }
        }
        findViewById<View>(R.id.limits).setOnClickListener { open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) }
        findViewById<View>(R.id.autostart).setOnClickListener { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
        findViewById<View>(R.id.autostart_card).visibility =
            if (Build.MANUFACTURER.lowercase() in BLOCK_AUTOSTART) View.VISIBLE else View.GONE
        LinkService.createChannel(this) // Also what makes newer phones ask about notifications.
        Thread { LinkService.startIfInCar(applicationContext) }.start()
    }

    private fun open(action: String) = startActivity(Intent(action, Uri.parse("package:$packageName")))

    private fun show() {
        val (detail, color) = when (LinkService.status) {
            R.string.status_connected -> R.string.detail_connected to R.color.ok
            R.string.status_waiting -> R.string.detail_waiting to R.color.wait
            R.string.status_failed -> R.string.detail_failed to R.color.bad
            else -> (if (LinkService.enabled(this)) R.string.detail_ready else R.string.detail_disabled) to R.color.off
        }
        findViewById<TextView>(R.id.status).setText(LinkService.status)
        findViewById<TextView>(R.id.detail).setText(detail)
        findViewById<View>(R.id.dot).background.mutate().setTint(getColor(color))
        val free = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        findViewById<View>(R.id.limits_card).visibility = if (free) View.GONE else View.VISIBLE
    }

    override fun onResume() { super.onResume(); refresh.run() }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }

    private companion object {
        /** Makers whose phones keep apps from starting by themselves until the user allows it. */
        val BLOCK_AUTOSTART = setOf("xiaomi", "redmi", "poco", "blackshark", "oppo", "realme", "oneplus", "vivo", "huawei", "honor")
    }
}
