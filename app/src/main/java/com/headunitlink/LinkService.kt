package com.headunitlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.headunitlink.lyrics.SimplifiedChinese
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs only while Android Auto is on a car screen: no polling, no wake lock. */
class LinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var server: LinkServer? = null
    private var watching = false
    @Volatile private var level: Int? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = percent(intent) ?: return
            if (now != level) { level = now; Thread { server?.sendBattery() }.start() }
        }
    }

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkSession()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
        startForeground(1, notification(R.string.status_waiting))
        // Sent by Android Auto, so it has to be open to other apps. It carries nothing: the state is asked for.
        val filter = IntentFilter(CarState.CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(carReceiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(carReceiver, filter)
        val lookup = LyricsLookup({ SimplifiedChinese.get(this).convert(it) }) { url -> internet().openConnection(url) }
        server = LinkServer(PORT, { CarState.isProjecting(this) }, ::battery, lookup::find, lookup::fetch, lookup::search) { on -> main.post { connected(on) } }
        try {
            server?.start()
            show(R.string.status_waiting)
        } catch (e: IOException) {
            Log.w(TAG, "cannot listen", e)
            server = null
            show(R.string.status_failed)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start must be answered with this, also when already running.
        startForeground(1, notification(status))
        checkSession()
        return START_STICKY
    }

    private fun checkSession() {
        Thread {
            if (!CarState.isProjecting(this)) main.post { stopSelf() }
        }.start()
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        connected(false)
        unregisterReceiver(carReceiver)
        if (status != R.string.status_failed) status = R.string.status_off
        super.onDestroy()
    }

    /** Battery broadcasts are only followed while the car listens. */
    private fun connected(on: Boolean) {
        if (on != watching) {
            if (on) registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            else unregisterReceiver(batteryReceiver)
            watching = on
        }
        if (server != null) show(if (on) R.string.status_connected else R.string.status_waiting)
        Log.i(TAG, if (on) "headunit connected" else "headunit gone")
    }

    private fun battery(): Int? =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::percent)?.also { level = it }

    private fun percent(intent: Intent): Int? {
        val now = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val full = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (now < 0 || full <= 0) null else now * 100 / full
    }

    /** The car's Wi-Fi has no internet, so a network that does is picked by name. */
    private fun internet(): Network {
        val manager = getSystemService(ConnectivityManager::class.java)
        fun works(network: Network) = manager.getNetworkCapabilities(network)?.run {
            hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } == true
        manager.activeNetwork?.takeIf(::works)?.let { return it }
        @Suppress("DEPRECATION") manager.allNetworks.firstOrNull(::works)?.let { return it }
        // Mobile data can be asleep behind a Wi-Fi network; asking wakes it.
        val ready = CountDownLatch(1)
        var found: Network? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { found = network; ready.countDown() }
        }
        manager.requestNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        try {
            ready.await(8, TimeUnit.SECONDS)
        } finally {
            // Kept a little longer, so the lookup that follows can use it.
            main.postDelayed({ manager.unregisterNetworkCallback(callback) }, 30_000)
        }
        return found ?: throw IOException("no internet")
    }

    private fun show(text: Int) {
        status = text
        getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun notification(text: Int): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.note)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(getString(text))
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        const val PORT = 5291
        private const val TAG = "HeadunitLink"
        private const val CHANNEL = "link"
        @Volatile var status = R.string.status_off
            private set

        fun createChannel(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel), NotificationManager.IMPORTANCE_MIN))

        fun enabled(context: Context) = context.getSharedPreferences("link", 0).getBoolean("run", true)

        fun setEnabled(context: Context, run: Boolean) {
            context.getSharedPreferences("link", 0).edit().putBoolean("run", run).apply()
            if (run) Thread { startIfInCar(context.applicationContext) }.start()
            else context.stopService(Intent(context, LinkService::class.java))
        }

        /** Not for the main thread. */
        fun startIfInCar(context: Context) {
            if (enabled(context) && CarState.isProjecting(context)) {
                context.startForegroundService(Intent(context, LinkService::class.java))
            }
        }
    }
}
