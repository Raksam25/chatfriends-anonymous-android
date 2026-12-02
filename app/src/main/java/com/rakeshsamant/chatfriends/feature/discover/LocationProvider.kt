package com.rakeshsamant.chatfriends.feature.discover

import android.annotation.SuppressLint
import android.content.Context
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

data class LatLon(val lat: Double, val lon: Double)

@Singleton
class LocationProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val client by lazy { LocationServices.getFusedLocationProviderClient(context) }

    /** Last known location, falling back to a one-shot balanced fix. Null if unavailable or not permitted. */
    @SuppressLint("MissingPermission")
    suspend fun lastKnown(): LatLon? = suspendCancellableCoroutine { cont ->
        try {
            client.lastLocation
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        if (cont.isActive) cont.resume(LatLon(loc.latitude, loc.longitude))
                    } else {
                        val cts = CancellationTokenSource()
                        cont.invokeOnCancellation { cts.cancel() }
                        client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                            .addOnSuccessListener { cur ->
                                if (cont.isActive) cont.resume(cur?.let { LatLon(it.latitude, it.longitude) })
                            }
                            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                    }
                }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
        } catch (e: SecurityException) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
