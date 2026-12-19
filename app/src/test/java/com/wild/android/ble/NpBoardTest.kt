package com.wild.android.ble

import kotlin.test.*
import kotlinx.coroutines.*

class NpBoardTest {
    private val request = NpConfigWire.request(2,5,0,77)
    private val uid = "0123456789ABCDEF76543210"
    private fun caps(tag: Long = 77, v3: Boolean = true): ByteArray {
        val b = ByteArray(64)
        "NPR2".toByteArray().copyInto(b); b[4]=2; b[5]=5
        with(NpBleProtocol) {
            put(b,8,tag); put(b,16,876); put(b,24,7)
            put(b,32,0x01234567); put(b,36,0x89abcdef); put(b,40,0x76543210)
            if (v3) {
                put(b,44,0x33565857); b[49]=3; b[50]=1; b[51]=1; b[52]=2; b[55]=2
            } else {
                put(b,44,0x32425857); b[48]=1; b[49]=1
            }
            return seal(b)
        }
    }
    private val board = NpBoard.parse(request,caps())

    @Test fun startupScanIsNotAnAppliedProfileAndOnlyPrintedLabelsSwap() {
        assertEquals(uid,board.uid)
        assertEquals(2,board.scan!!.present)
        assertEquals(1,board.printedMask(board.scan!!.present))
        assertEquals(listOf(2,1,3),(1..3).map(board::port))
        for (mask in 0..7) assertEquals(mask,board.printedMask(board.printedMask(mask)))
        val ui = NpDeviceUiState(board=board)
        assertEquals("P2",ui.ports(1))
        assertEquals("P1 + P3",ui.ports(6))
        assertEquals(2,ui.stream(1))
        assertEquals(0L,NpBleProtocol.profileTicks(2))
        val v2 = NpBoard.parse(request,caps(v3=false))
        assertEquals(1,v2.printedMask(1))
        assertTrue(v2.canRename); assertFalse(v2.canStandby)
        assertFails { NpRadio.power(v2,99,1) }
        assertFails { NpRadio.power(v2.copy(controls=3),99,2) }
    }

    @Test fun invalidScanCrcTagAndIdentityAreRejected() {
        assertFails { NpBoard.parse(request,caps(78)) }
        assertFails { NpBoard.parse(request,caps().also { it[50]=3 }) }
        for (at in listOf(48,49,50,52,53,54,55,56,59)) {
            assertFails { NpBoard.parse(request,NpBleProtocol.seal(caps().also { it[at]=9 })) }
        }
        assertFails { NpBoard.parse(request,NpBleProtocol.seal(caps().also { it.fill(0,32,44) })) }
    }

    @Test fun radioRequestsBindNamePowerAndReceiptToLoggerAndTransaction() {
        for (invalid in listOf("", "a b", "A".repeat(24), "a\n", "🦉")) assertFails { NpRadio.name(board,5,invalid) }
        val q = NpRadio.name(board,5,"Lab_7")
        assertEquals(2,q[5].toInt())
        assertEquals(uid,npUid(q,12))
        val receipt = q.copyOf().also { NpBleProtocol.put(it,0,0x33525857); it[7]=9; it[6]=0; it.fill(0,24,60) }
        NpRadio.nameReply(q,NpBleProtocol.seal(receipt))
        assertFails { NpRadio.nameReply(q,receipt,"WILDX_Lab_7") }
        val power = NpRadio.power(board,9,2)
        val r = power.copyOf().also { NpBleProtocol.put(it,0,0x33535857); NpBleProtocol.put(it,28,42) }
        assertEquals(42L,NpRadio.powerReply(power,NpBleProtocol.seal(r)).deepAttempts)
        for (at in listOf(5,7,8,12,52)) {
            assertFails { NpRadio.powerReply(power,NpBleProtocol.seal(r.copyOf().also { it[at]=55 })) }
        }
    }

    @Test fun saveNameIsNeverReplayedAndRequiresANewLinkForExactEcho() = runBlocking {
        var ui = NpDeviceUiState()
        var saves = 0
        var retired = 0
        var tag = 0L
        var state = 1
        fun connection(pending: NpPendingRename? = null): NpBleSession {
            lateinit var session: NpBleSession
            session = NpBleSession(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), write = { bytes ->
                val cmd = bytes[1].toInt() and 255
                val q = if (cmd == 0x82) null else bytes.copyOfRange(2,66)
                val response = when {
                    cmd != 0xb8 -> ByteArray(64).also { b ->
                        val id = if (q == null) 1L else NpBleProtocol.u32(q,12)
                        listOf(0x32524c4eL,2L,0L,id,0L,state.toLong(),0L,1L,15000L,0L,8192L,0L,50000000L,145L)
                            .forEachIndexed { i,v -> NpBleProtocol.put(b,4*i,v) }
                    }
                    q!![5].toInt()==5 -> caps(NpBleProtocol.u32(q,8))
                    else -> q.copyOf().also { b ->
                        NpBleProtocol.put(b,0,0x33525857); b.fill(0,24,60); b[6]=0
                        val received = NpBleProtocol.u32(q,8)
                        if (q[5].toInt()==2) {
                            saves++; assertEquals(tag,received); b[7]=9
                        } else if (pending==null) {
                            tag=received; b[7]=8
                        } else {
                            assertEquals(tag,received); b[6]=9; "WILDX_New".toByteArray().copyInto(b,24)
                        }
                    }
                }
                session.parser.push(byteArrayOf(0x3c, if(cmd==0xb8) 0xb8.toByte() else 0xb9.toByte()) + NpBleProtocol.seal(response) + 0x3e.toByte())
                true
            }, publish={ui=it}, retire={retired++}, pendingRename=pending)
            return session
        }
        val command=NpCommand(NpAction.RenameRadio, expectedUid=uid, radioSuffix="New")
        val first = connection()
        try {
            first.refresh()
            first.execute(command.copy(expectedUid=uid.reversed()))
            assertEquals(0,saves)
            state=3
            first.execute(command)
            assertEquals(0,saves)
            state=1; first.refresh(); first.execute(command); first.execute(command)
            assertEquals(1,saves); assertEquals(1,retired); assertNull(ui.verifiedName)
        } finally { first.close() }
        val second = connection(assertNotNull(ui.pendingRename))
        try {
            second.refresh()
            assertEquals("WILDX_New",ui.verifiedName)
            assertNull(ui.pendingRename); assertEquals(1,saves)
        } finally { second.close() }
    }

    @Test fun firmwareRecordNeedsTheSameBoardAndValidDescriptor() {
        val b = ByteArray(192)
        with(NpBleProtocol) {
            put(b,0,0x3146504e); put(b,4,0x00c00001); put(b,8,2)
            caps().copyInto(b,16,32,44); put(b,28,259)
            put(b,32,0x41505031); put(b,36,0x08020000); put(b,40,8192); put(b,44,0xc073756a)
            put(b,96,0x55534231); put(b,100,0x08180000); put(b,104,8192); put(b,108,0xd97bb563)
            assertEquals(NpFirmware("C073756A","D97BB563"),NpFirmware.parse(seal(b),uid))
            assertFails { NpFirmware.parse(b,uid.reversed()) }
            put(b,104,0x80001)
            assertFails { NpFirmware.parse(seal(b),uid) }
        }
    }

    @Test fun bmeSnapshotHasItsOwnExpiryAndCannotBeRefreshedByReplaying() {
        val s = ByteArray(140)
        mapOf(0 to 0x31534e53,4 to 1,8 to 2,12 to 4,16 to 6000,28 to 12,40 to 4000,
            84 to -550,88 to 101325,92 to 53750,100 to 0x60).forEach { (at,value) -> NpBleProtocol.put(s,at,value.toLong()) }
        val sample = NpBleTelemetry.parseSnapshot(s,5000)
        val env = assertNotNull(sample.environment)
        assertEquals(-5.5,env.temperatureC); assertEquals(1013.25,env.pressureHpa); assertEquals(53.75,env.humidityPercent)
        assertEquals(6000L,env.expiresAtMs)
        assertEquals(0L,NpBleTelemetry.parseSnapshot(s,6001,env).valid)
        NpBleProtocol.put(s,16,7000)
        assertNull(NpBleTelemetry.parseSnapshot(s,6000).environment)
    }
}
