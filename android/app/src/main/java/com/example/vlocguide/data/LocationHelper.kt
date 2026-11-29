package com.example.vlocguide.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat

object LocationHelper {
    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun requestCurrent(context: Context, callback: (Double, Double) -> Unit) {
        if (!hasPermission(context)) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // Emit the last known fix immediately so the UI updates without
        // waiting for a fresh GNSS callback.
        lastKnown(lm)?.let { callback(it.latitude, it.longitude) }
        if (providers.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val executor = ContextCompat.getMainExecutor(context)
            var best: Location? = null
            var remaining = providers.size
            fun finish() {
                if (remaining == 0) best?.let { callback(it.latitude, it.longitude) }
            }
            for (provider in providers) {
                runCatching {
                    lm.getCurrentLocation(provider, null, executor) { loc ->
                        if (loc != null && (best == null || loc.accuracy < best!!.accuracy)) best = loc
                        remaining--
                        finish()
                    }
                }.onFailure {
                    remaining--
                    finish()
                }
            }
        } else {
            lastKnown(lm)?.let { callback(it.latitude, it.longitude) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? {
        var best: Location? = null
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.accuracy < best!!.accuracy) best = loc
        }
        return best
    }
}
