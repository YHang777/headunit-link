package com.headunitlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Android Auto says that it connected or disconnected. Anyone could send this, so its state is asked for. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CarState.CHANGED) return
        val pending = goAsync()
        Thread {
            try { LinkService.startIfInCar(context.applicationContext) } finally { pending.finish() }
        }.start()
    }
}
