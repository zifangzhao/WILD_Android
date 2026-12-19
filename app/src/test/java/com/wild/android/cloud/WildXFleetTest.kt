package com.wild.android.cloud

import com.wild.android.ble.*
import kotlin.test.*

class WildXFleetTest {
    private val now = 1_800_000_000_000L
    private val uid = "0123456789ABCDEF76543210"
    private val status = NpDeviceStatus(2,0,1,0,3,0,1,15000,10000,8192,0,500000000,145,0)
    private val board = NpBoard(uid,7,true,null,3)
    private val source = DeviceSessionUiState("AA:BB:CC:DD:EE:FF","WILDX_Lab7","AA:BB:CC:DD:EE:FF",0,
        hostState=BleHostSessionState.Recording, lastSeenAtMs=now-3600000,
        neuropixels=NpDeviceUiState(status=status,reportedAtMs=now,deviceUid=uid,board=board,availableProbeMask=7))

    @Test fun reportContainsPrintedPortsNotBoardIdentityAndUsesTheCorrectTime() {
        val device = cloudDeviceSnapshot(source,"g","Lab",now)
        assertEquals("WILD-X V3", device.hardwareVersion)
        assertEquals(now,device.lastSeenAtMs)
        assertEquals(cloudDeviceKey("AABBCCDDEEFF"),device.npDeviceKey)
        assertEquals("g_" + cloudDeviceKey(source.id),device.documentId)
        assertFalse(device.deviceDetails.toString().contains(uid))
        val np = device.deviceDetails["neuropixels"] as Map<*, *>
        assertEquals(2,np["probeMask"]); assertEquals(7,np["availableProbeMask"])
        assertEquals(2,np["version"])
        assertEquals(status.recordedSeconds,device.recordingSeconds)
        assertTrue(device.recording)
        assertTrue(cloudDeviceSnapshot(source.copy(name="WILDX_AABBCCDDEEFF"),"g","Lab",now).displayName
            .equals("WILDX_" + device.npDeviceKey!!.take(8).uppercase()))
        val unverified = source.copy(neuropixels=source.neuropixels.copy(board=null))
        assertFalse((cloudDeviceDetails(unverified)["neuropixels"] as Map<*, *>).containsKey("probeMask"))
    }

    @Test fun linkLossWithdrawsOnceAndNeverRefreshesTheObservation() {
        val device = cloudDeviceSnapshot(source,"g","Lab",now)
        val later = now + 50000
        val expired = cloudDeviceSnapshot(source,"g","Lab",later)
        assertFalse(expired.recording); assertTrue(expired.hostState.contains("unknown"))
        assertEquals(now,expired.lastSeenAtMs)
        val lost = cloudDeviceSnapshot(source.copy(hostState=BleHostSessionState.Disconnected),"g","Lab",now + 1000)
        assertFalse(lost.connected || lost.recording || lost.previewing)
        assertEquals(device.recordingSeconds,lost.recordingSeconds)
        assertTrue(missingCloudWithdrawals(listOf(device),listOf(lost),later).isEmpty())
        val withdrawal = missingCloudWithdrawals(listOf(device),emptyList(),later).single()
        assertFalse(withdrawal.connected || withdrawal.recording || withdrawal.previewing)
        assertEquals(now,withdrawal.lastSeenAtMs); assertEquals(later,withdrawal.lastPublishedAtMs)
        assertTrue(missingCloudWithdrawals(listOf(withdrawal),emptyList(),later).isEmpty())
    }

    @Test fun idleArmedPendingDrainingAndFaultAreNeverCapture() {
        for (s in listOf(0,1,2,4,5,6,7,255).map { status.copy(state=it) } +
            listOf(status.copy(error=1),status.copy(fault=1),status.copy(flags=153),status.copy(version=1,state=1,flags=131072))) {
            assertFalse(cloudDeviceSnapshot(source.copy(neuropixels=source.neuropixels.copy(status=s)),"g","Lab",now).recording)
        }
        assertTrue(status.copy(state=5,flags=16384).canFormat)
        assertFalse(status.copy(state=5,flags=16384,fault=1).canFormat)
    }

    @Test fun legacyCeConnectedHeartbeatIsNotAnOldWILDXObservation() {
        val fields = mapOf("displayName" to "CE64X_Lab", "gatewayType" to "pc", "lastSeenAtMs" to now - 7200000,
            "lastPublishedAtMs" to now, "connected" to true, "recording" to true)
        val report = remoteDeviceFromFields("ce",fields)!!
        assertTrue(remoteFleetGroups(listOf(report),now).single().single().recording)
        assertFalse(remoteFleetGroups(listOf(report),now+721000).single().single().connected)
        assertTrue(remoteFleetGroups(listOf(report),now+3600001).isEmpty())
    }

    @Test fun noExtraWritesForStatusPolling() {
        val update = source.copy(neuropixels=source.neuropixels.copy(reportedAtMs=now+1000,status=status.copy(chunks=10001)))
        assertEquals(cloudStatusFingerprint(listOf(source),now),cloudStatusFingerprint(listOf(update),now+1000))
        assertNotEquals(cloudStatusFingerprint(listOf(source),now),cloudStatusFingerprint(listOf(source),now+30001))
        assertEquals(cloudSnapshotFingerprint(cloudDeviceSnapshot(source,"g","Lab",now)),
            cloudSnapshotFingerprint(cloudDeviceSnapshot(update,"g","Lab",now+1000)))
    }

    @Test fun dashboardAndPhoneUseTheSameStationMatrix() {
        val cases = javaClass.getResourceAsStream("/wild-fleet.tsv")!!.bufferedReader().use { it.readLines() }
        for (line in cases.filterNot { it.startsWith("#") || it.isBlank() }) {
            val (case, inputs, rows, linked, rec) = line.split(Regex("\\s+"))
            val reports = inputs.split(',').mapIndexed { index, entry ->
                val fields = entry.split(':')
                val (station, seen, upload, kind) = fields
                val np = mutableMapOf<String,Any>("version" to 2, "probeMask" to 2,
                    "reportedAtMs" to now-(fields.getOrNull(4) ?: seen).toLong()*1000)
                mapOf("record" to 3, "complete" to 5, "fault" to 255, "preparing" to 2)[kind]?.let { np["state"] = it }
                if (kind=="fault") np["fault"] = 9
                val report = mapOf<String,Any>(
                    "gatewayId" to station, "gatewayType" to station, "displayName" to if (index==0) "WILDX_Lab7" else " wildx_lab7 ",
                    "hostState" to when(kind) { "adv" -> "Advertising"; "unknown" -> "BLE · status unknown"
                        "lost" -> "Disconnected"; "usb","usbIdle" -> "USB · Connected"; else -> "BLE · $kind" },
                    "connected" to (kind !in listOf("adv","lost")), "recording" to (kind in listOf("record","usb","preparing")),
                    "recordingSeconds" to 123L, "lastSeenAtMs" to now-seen.toLong()*1000, "lastPublishedAtMs" to now-upload.toLong()*1000,
                    "deviceDetails" to mapOf("neuropixels" to np))
                remoteDeviceFromFields("id$index",report)!!
            }
            val group = remoteFleetGroups(reports,now).single()
            assertEquals(rows.toInt(),group.size,case)
            assertEquals(linked=="1",group.any { it.connected },case)
            assertEquals(rec.toInt(),group.count { it.recording },case)
            assertEquals("P2",group.first().np!!.ports,case)
        }
    }
}
