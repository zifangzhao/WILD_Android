package com.wild.android.cloud

import com.wild.android.ble.NpBleProtocol

/** Cloud masks are already in printed order. Version is the wire family, not the PCB. */
data class RemoteNpStatus(
    val reportedAtMs: Long, val version: Int?, val probeMask: Int?, val available: Int?,
    val rate: Int?, val state: Int?, val label: String?, val fault: Long?,
    val recordedMiB: Double?, val capacityGiB: Double?,
) {
    val ports get() = probeMask?.let { mask ->
        (1..3).filter { mask and (1 shl (it - 1)) != 0 }.joinToString(" + ") { "P$it" }
    }
}

internal fun remoteNpStatus(name: String, data: Map<String, Any>): RemoteNpStatus? {
    val fields = (data["deviceDetails"] as? Map<*, *>)?.get("neuropixels") as? Map<*, *>
    if (fields == null && !NpBleProtocol.matchesName(name)) return null
    fun n(key: String) = fields?.get(key) as? Number
    return RemoteNpStatus(n("reportedAtMs")?.toLong() ?: 0, n("version")?.toInt(),
        n("probeMask")?.toInt(), n("availableProbeMask")?.toInt(), n("sampleRateHz")?.toInt(),
        n("state")?.toInt(), fields?.get("stateLabel") as? String, n("fault")?.toLong(),
        n("recordedMiB")?.toDouble(), n("capacityGiB")?.toDouble())
}

private const val LinkedWindow = 12 * 60_000L
private const val StationWindow = 30 * 60_000L
private fun Long.recent(now: Long, window: Long) = this > 0 && now - this in -300_000L..window

/** One current row per station. Compare logger observations, never the upload order.
 * A passive station or a lost link cannot assert that another station's SD capture stopped.
 * Keep in sync with groupDevicesByName in the Firebase Hosting dashboard. */
internal fun remoteFleetGroups(devices: List<RemoteFleetDeviceUiState>, now: Long): List<List<RemoteFleetDeviceUiState>> {
    return devices.filter { it.lastPublishedAtMs.recent(now, CloudReportRetentionMs) }
        .groupBy { it.displayName.trim().lowercase() }.toSortedMap().values.map { devicesByName ->
            val stations = devicesByName.sortedWith(compareByDescending<RemoteFleetDeviceUiState> { it.observedAtMs }
                .thenByDescending { it.lastPublishedAtMs }.thenBy { it.documentId })
                .distinctBy { it.gatewayId.ifBlank { it.documentId } }
            // Older CE clients update lastSeen only on advertising or a host-state
            // transition. Their connected heartbeat is the only link timestamp.
            fun current(d: RemoteFleetDeviceUiState, window: Long) =
                (d.np == null && d.connected || d.observedAtMs.recent(now, window)) &&
                    d.lastPublishedAtMs.recent(now, window)
            fun linked(d: RemoteFleetDeviceUiState) = d.connected && current(d, LinkedWindow)
            val rows = stations.filter { current(it, StationWindow) }.ifEmpty { stations }
            val winner = rows.filter { d ->
                val np = d.np ?: return@filter false
                linked(d) && np.reportedAtMs.recent(now, LinkedWindow) &&
                    minOf(d.lastPublishedAtMs, now) - np.reportedAtMs <= 30_000L &&
                    !d.hostState.contains("unknown", true) && !d.hostState.contains("disconnect", true) &&
                    (np.state != null || d.hostState.startsWith("USB", true))
            }.maxWithOrNull(compareBy<RemoteFleetDeviceUiState> { it.np!!.reportedAtMs }.thenBy { it.lastPublishedAtMs })
            rows.map { d ->
                val np = d.np
                val live = linked(d)
                val advertised = np == null && d.hostState.equals("Advertising", true) &&
                    (d.statusAdvertisedAtMs ?: d.observedAtMs).recent(now, LinkedWindow) && current(d, LinkedWindow)
                val recording = if (np == null) (live || advertised) && (d.recording ||
                    advertised && d.statusAdvertisedAtMs == null && d.recordingSeconds > 0)
                else d === winner && d.recording && (np.fault ?: 0) == 0L &&
                    d.lastPublishedAtMs - np.reportedAtMs <= 30_000L &&
                    (np.state == null || np.state == if (np.version == 1) 1 else 3)
                d.copy(connected=live, recording=recording, previewing=d.previewing && (live || advertised) && (np == null || recording),
                    lastReportOnly=if (np != null) d !== winner || d.recording && !recording else !live && !advertised,
                    superseded=np != null && winner != null && d !== winner && live && np.state != null)
            }
        }
}
