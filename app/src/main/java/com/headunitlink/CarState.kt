package com.headunitlink

import android.content.Context
import android.net.Uri
import android.util.Log

object CarState {
    const val CHANGED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    private const val STATE = "CarConnectionState"
    private const val PROJECTION = 2

    /** Whether Android Auto is on a car screen now. Not for the main thread. */
    fun isProjecting(context: Context): Boolean = try {
        context.contentResolver.query(Uri.parse("content://androidx.car.app.connection"), arrayOf(STATE), null, null, null)?.use {
            val column = it.getColumnIndex(STATE)
            column >= 0 && it.moveToFirst() && it.getInt(column) == PROJECTION
        } ?: false
    } catch (e: Exception) {
        Log.w("HeadunitLink", "cannot read the car state", e)
        false
    }
}
