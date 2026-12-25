package org.myphotosphere.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import androidx.core.util.Consumer

// Posizione del telefono, solo se l'utente l'ha attivata nelle Opzioni e ha dato il permesso.
// Usa solo i servizi di Android (niente Google Play Services): va bene anche per F-Droid.
object Gps {
    @Volatile
    private var cache: Location? = null

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    // La posizione più recente che conosciamo (quella richiesta da noi o l'ultima nota al sistema).
    @SuppressLint("MissingPermission")
    fun best(context: Context): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var b = cache
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l = try {
                lm.getLastKnownLocation(p)
            } catch (e: Exception) {
                null
            }
            if (l != null && (b == null || l.time > b.time)) b = l
        }
        return b
    }

    // Chiede al telefono una posizione aggiornata, in sottofondo (massimo 30 secondi).
    @SuppressLint("MissingPermission")
    fun refresh(context: Context) {
        if (!hasPermission(context)) return
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val provider = when {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> return
            }
            val cs = CancellationSignal()
            Handler(Looper.getMainLooper()).postDelayed({ cs.cancel() }, 30_000)
            LocationManagerCompat.getCurrentLocation(
                lm, provider, cs, ContextCompat.getMainExecutor(context),
                Consumer<Location?> { l -> if (l != null) cache = l }
            )
        } catch (e: Exception) {
            // Senza posizione la sfera si salva comunque, solo senza coordinate.
        }
    }
}