package com.simpledriving.app.offline

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.math.cos

data class CorridorBounds(
    val north: Double,
    val south: Double,
    val east: Double,
    val west: Double,
)

data class OfflineCacheStatus(
    val state: State = State.IDLE,
    val progressPct: Int = 0,
    val regionId: Long? = null,
    val message: String? = null,
) {
    enum class State { IDLE, DOWNLOADING, READY, ERROR }
}

/**
 * Pure geometry helper for computing padded offline tile bounds around A->B and B->A polylines.
 * Easily unit-tested without Android runtime.
 */
object CorridorBoundsCalculator {
    fun computePaddedBounds(
        outboundCoords: List<List<Double>>,
        returnCoords: List<List<Double>>,
        paddingKm: Double = 2.5,
    ): CorridorBounds? {
        val all = outboundCoords + returnCoords
        if (all.isEmpty()) return null

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY

        for (pt in all) {
            if (pt.size < 2) continue
            val lon = pt[0]
            val lat = pt[1]
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
        }
        if (!minLat.isFinite() || !maxLat.isFinite()) return null

        val midLat = (minLat + maxLat) / 2.0
        val latPad = paddingKm / 111.132
        val lonPad = paddingKm / (111.320 * cos(Math.toRadians(midLat)).coerceAtLeast(0.2))

        return CorridorBounds(
            north = (maxLat + latPad).coerceAtMost(85.0),
            south = (minLat - latPad).coerceAtLeast(-85.0),
            east = (maxLon + lonPad).coerceAtMost(180.0),
            west = (minLon - lonPad).coerceAtLeast(-180.0),
        )
    }
}

/**
 * Automatically caches vector map tiles around the active A<->B corridor so Alpine tunnels
 * and Langhe valleys never leave the driver with a blank map.
 */
class CorridorOfflineManager(private val context: Context) {

    private val _status = MutableStateFlow(OfflineCacheStatus())
    val status: StateFlow<OfflineCacheStatus> = _status.asStateFlow()

    fun cacheCorridorForTrip(
        styleUrl: String,
        outboundCoords: List<List<Double>>,
        returnCoords: List<List<Double>>,
        tripLabel: String,
        onRegionCreated: (Long) -> Unit = {},
    ) {
        val padded = CorridorBoundsCalculator.computePaddedBounds(outboundCoords, returnCoords)
        if (padded == null) {
            _status.value = OfflineCacheStatus(OfflineCacheStatus.State.IDLE)
            return
        }

        val manager = OfflineManager.getInstance(context)
        val bounds = LatLngBounds.Builder()
            .include(LatLng(padded.north, padded.east))
            .include(LatLng(padded.south, padded.west))
            .build()

        val pixelRatio = context.resources.displayMetrics.density
        // Zoom 9..14 keeps regional corridor tile cache lean (~4-14 MB) while crisp for driving
        val definition = OfflineTilePyramidRegionDefinition(
            styleUrl,
            bounds,
            9.0,
            14.0,
            pixelRatio,
        )
        val metadata = """{"trip":"${tripLabel.take(60).replace("\"", "")}"}""".toByteArray(Charsets.UTF_8)

        _status.value = OfflineCacheStatus(OfflineCacheStatus.State.DOWNLOADING, progressPct = 0)

        // Purge older cached trip regions first so phone storage stays compact
        purgeExistingRegions(manager) {
            manager.createOfflineRegion(
                definition,
                metadata,
                object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(offlineRegion: OfflineRegion) {
                        val regionId = offlineRegion.id
                        onRegionCreated(regionId)
                        offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                            override fun onStatusChanged(regionStatus: OfflineRegionStatus) {
                                val pct = if (regionStatus.requiredResourceCount > 0) {
                                    ((100.0 * regionStatus.completedResourceCount) / regionStatus.requiredResourceCount)
                                        .toInt()
                                        .coerceIn(0, 100)
                                } else {
                                    0
                                }
                                if (regionStatus.isComplete) {
                                    offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                                    _status.value = OfflineCacheStatus(
                                        state = OfflineCacheStatus.State.READY,
                                        progressPct = 100,
                                        regionId = regionId,
                                    )
                                } else {
                                    _status.value = OfflineCacheStatus(
                                        state = OfflineCacheStatus.State.DOWNLOADING,
                                        progressPct = pct,
                                        regionId = regionId,
                                    )
                                }
                            }

                            override fun onError(error: OfflineRegionError) {
                                _status.value = OfflineCacheStatus(
                                    state = OfflineCacheStatus.State.ERROR,
                                    regionId = regionId,
                                    message = error.message,
                                )
                            }

                            override fun mapboxTileCountLimitExceeded(limit: Long) {
                                _status.value = OfflineCacheStatus(
                                    state = OfflineCacheStatus.State.ERROR,
                                    regionId = regionId,
                                    message = "Tile cache limit reached ($limit)",
                                )
                            }
                        })
                        offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                    }

                    override fun onError(error: String) {
                        _status.value = OfflineCacheStatus(
                            state = OfflineCacheStatus.State.ERROR,
                            message = error,
                        )
                    }
                },
            )
        }
    }

    private fun purgeExistingRegions(manager: OfflineManager, onDone: () -> Unit) {
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val regions = offlineRegions.orEmpty()
                if (regions.isEmpty()) {
                    onDone()
                    return
                }
                var remaining = regions.size
                regions.forEach { region ->
                    region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() {
                            if (--remaining == 0) onDone()
                        }

                        override fun onError(error: String) {
                            if (--remaining == 0) onDone()
                        }
                    })
                }
            }

            override fun onError(error: String) {
                onDone()
            }
        })
    }
}
