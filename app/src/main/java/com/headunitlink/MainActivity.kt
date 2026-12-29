package com.headunitlink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var limits: Button
    private val refresh = object : Runnable {
        override fun run() {
            status.setText(LinkService.status)
            val free = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
            limits.setText(if (free) R.string.unrestricted_done else R.string.unrestricted)
            limits.isEnabled = !free
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("BatteryLife", "UseSwitchCompatOrMaterialCode")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 22f; setPadding(0, 0, 0, pad) }
        limits = Button(this).apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        }
        val run = Switch(this).apply {
            setText(R.string.run)
            textSize = 17f
            isChecked = LinkService.enabled(this@MainActivity)
            setPadding(0, 0, 0, pad)
            setOnCheckedChangeListener { _, on -> LinkService.setEnabled(this@MainActivity, on) }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(status)
            addView(run)
            addView(limits)
            addView(TextView(context).apply { setText(R.string.autostart); textSize = 15f; setPadding(0, pad, 0, pad) })
            addView(TextView(context).apply { setText(R.string.about); textSize = 15f })
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(column) })
        LinkService.createChannel(this) // Also what makes newer phones ask about notifications.
        Thread { LinkService.startIfInCar(applicationContext) }.start()
    }

    override fun onResume() { super.onResume(); refresh.run() }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
}
