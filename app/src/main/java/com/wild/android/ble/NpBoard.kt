package com.wild.android.ble

import java.security.MessageDigest

/** NPR2 CAPS identifies the board. All stored selections and protocol fields remain stream numbers. */
data class NpBootScan(val scanned: Boolean, val present: Int, val fault: Int, val unsupported: Int, val radio: Int)

data class NpBoard(
    val uid: String, val available: Int, val v3: Boolean, val scan: NpBootScan?, val controls: Int,
) {
    val canRename get() = controls and 1 != 0
    val canStandby get() = controls and 2 != 0
    // Rev1's two-way exchange is its own inverse. No conversion on cloud reads.
    fun port(stream: Int) = if (v3 && stream in 1..2) 3 - stream else stream
    fun stream(printed: Int) = port(printed)
    fun printedMask(mask: Int) = if (!v3) mask else (mask and 4) or ((mask and 1) shl 1) or ((mask and 2) shr 1)

    companion object {
        // Same confirmed pre-descriptor rev1 board as the PC. Keep the UID out of source and fleet data.
        private const val LegacyV3Hash = "6f1558b5f6e0518b8f14c4b13912ab5c252a67b5960c8a2aec155a51a32896a1"
        fun parse(q: ByteArray, b: ByteArray): NpBoard {
            require(q.size==64 && NpBleProtocol.checked(q) && q[4].toInt()==2 && q[5].toInt()==5 &&
                NpConfigWire.matches(q,b) && b[6].toInt()==0) { "Invalid NP2 capability receipt." }
            fun byte(i: Int) = b[i].toInt() and 255
            val mask=NpBleProtocol.u32(b,24).toInt()
            require(mask==3 || mask==7) { "Unknown connector capability. Read status again." }
            val uid=npUid(b,32)
            val knownV3=MessageDigest.getInstance("SHA-256").digest(uid.toByteArray()).joinToString("") { "%02x".format(it) }==LegacyV3Hash
            val magic=NpBleProtocol.u32(b,44)
            if (magic==0x33565857L) { // WXV3 v1
                require(validNpUid(uid) && byte(48)==0 && byte(49)==3 && byte(50)==1 && byte(51)<=1 &&
                    (57..59).all { byte(it)==0 }) { "Invalid V3 board identity or discovery version." }
                val scan=NpBootScan(byte(51)==1,byte(52),byte(53),byte(54),byte(56))
                val auto=byte(55)
                require((scan.present or scan.fault or scan.unsupported or auto) <= 7 &&
                    scan.unsupported and scan.present.inv()==0 && (scan.radio in 0..2 || scan.radio in 0x81..0x87) &&
                    (auto==0 || scan.scanned && scan.fault==0 && scan.unsupported==0 &&
                        auto==scan.present && auto in listOf(1,2,3,7))) { "Inconsistent V3 startup scan; check the logger." }
                return NpBoard(uid,mask,true,scan,3)
            }
            // Unknown extensions are not permission to issue a radio command.
            val v2Controls=if (magic==0x32425857L && byte(48)==1 && byte(49)<=3 &&
                (50..59).all { byte(it)==0 } && validNpUid(uid)) byte(49) else 0
            val controls=if (!knownV3) v2Controls else if ((44..59).all { byte(it)==0 }) 3 else 0
            return NpBoard(uid,mask,knownV3,null,controls)
        }
    }
}

internal fun npUid(b: ByteArray, at: Int) = (0..2).joinToString("") { "%08X".format(NpBleProtocol.u32(b,at+4*it)) }
internal fun validNpUid(uid: String) = uid.matches(Regex("[0-9A-F]{24}")) && uid.any { it!='0' } && uid.any { it!='F' }

data class NpFirmware(val app: String?, val usb: String?) {
    companion object {
        val request get() = byteArrayOf(0x3c,0xbc.toByte(),0x3e)
        fun parse(b: ByteArray, uid: String): NpFirmware {
            fun u(i: Int)=NpBleProtocol.u32(b,i)
            fun zero(at: Int, count: Int)=(at until at+count).all { b[it].toInt()==0 }
            require(b.size==192 && NpBleProtocol.checked(b) && u(0)==0x3146504eL && u(4)==0x00c00001L &&
                u(8)==2L && validNpUid(uid) && npUid(b,16)==uid) { "Firmware identity or logger UID mismatch." }
            val flags=u(28).toInt()
            fun has(bit: Int)=flags and bit!=0
            require(flags in 256..511 && (!has(4) || has(1)) && (!has(8) || has(2)) &&
                has(16)==(u(12)!=0L) && (has(32) || u(160)==0L) && (has(64) || u(164)==0L) &&
                (has(128) || zero(172,16)) && u(168)<=5) { "Invalid firmware identity flags." }
            fun image(at: Int, valid: Boolean, kind: Long, base: Long, max: Long): String? {
                if (!valid) { require(zero(at,64)); return null }
                require(u(at)==kind && u(at+4)==base && u(at+8) in 8L..max && u(at+60)==0L) { "Invalid firmware descriptor." }
                return "%08X".format(u(at+12))
            }
            return NpFirmware(image(32,has(1),0x41505031,0x08020000,0x15e000),image(96,has(2),0x55534231,0x08180000,0x80000))
        }
    }
}

data class NpPowerInfo(val standbyCount: Long, val deepAttempts: Long, val wakes: Long, val wakeSource: Long,
    val lastFault: Long, val standbyMs: Long, val deepMs: Long)
data class NpPendingRename(val uid: String, val tag: Long, val suffix: String, val reconnectAfterMs: Long)

/** B8 controls are two-phase and UID-bound. A reply to SAVE accepts, but never verifies, a rename. */
internal object NpRadio {
    private const val NAME=0x334e5857L
    private const val POWER=0x33505857L
    fun validSuffix(text: String)=text.matches(Regex("[A-Za-z0-9_-]{1,23}"))
    private fun request(uid: String, tag: Long, magic: Long, op: Int): ByteArray {
        require(validNpUid(uid) && tag in 1..0xffffffffL)
        val q=ByteArray(64)
        NpBleProtocol.put(q,0,magic);q[4]=1;q[5]=op.toByte();NpBleProtocol.put(q,8,tag)
        repeat(3) { i -> NpBleProtocol.put(q,12+i*4,uid.substring(i*8,i*8+8).toLong(16)) }
        return q
    }
    fun name(board: NpBoard, tag: Long, suffix: String?=null): ByteArray {
        require(board.canRename) { "BLE naming is unavailable on this logger." }
        val q=request(board.uid,tag,NAME,if(suffix==null)1 else 2)
        if(suffix!=null) {
            require(validSuffix(suffix)) { "Use 1–23 letters, digits, underscores or hyphens." }
            q[6]=suffix.length.toByte();suffix.toByteArray().copyInto(q,24)
        }
        return NpBleProtocol.seal(q)
    }
    fun power(board: NpBoard, tag: Long, mode: Int): ByteArray {
        require(board.canStandby && mode in 0..(if(board.v3)2 else 1)) { "Power mode not supported by this board." }
        return NpBleProtocol.seal(request(board.uid,tag,POWER,mode))
    }
    fun matches(q: ByteArray, r: ByteArray): Boolean {
        if(q.size!=64 || r.size!=64 || !NpBleProtocol.checked(q) || !NpBleProtocol.checked(r) ||
            q[4].toInt()!=1 || r[4]!=q[4] || r[5]!=q[5] || (8..23).any { q[it]!=r[it] }) return false
        return when(NpBleProtocol.u32(q,0)) {
            POWER -> NpBleProtocol.u32(r,0)==0x33535857L && r[6].toInt()==0 && (52..59).all {r[it].toInt()==0}
            NAME -> NpBleProtocol.u32(r,0)==0x33525857L
            else -> false
        }
    }
    fun powerReply(q: ByteArray, r: ByteArray): NpPowerInfo {
        require(matches(q,r) && NpBleProtocol.u32(q,0)==POWER) { "Wrong power receipt." }
        require(r[7].toInt()==0) { "Power request rejected (code ${r[7].toInt() and 255}). Check the recorder, clock and wake sources." }
        fun u(i:Int)=NpBleProtocol.u32(r,i)
        return NpPowerInfo(u(24),u(28),u(32),u(36),u(40),u(44),u(48))
    }
    fun nameReply(q: ByteArray, r: ByteArray, expectedName: String?=null) {
        require(matches(q,r) && NpBleProtocol.u32(q,0)==NAME) { "Wrong name receipt." }
        val expected=if(expectedName!=null)0 else if(q[5].toInt()==1)8 else 9
        require(r[7].toInt()==expected) { "Name not confirmed (code ${r[7].toInt() and 255}). Scan again before retrying." }
        val value=expectedName.orEmpty().toByteArray()
        require(r[6].toInt()==value.size && value.size<=29 && r.copyOfRange(24,24+value.size).contentEquals(value) &&
            (24+value.size until 60).all { r[it].toInt()==0 }) { "The radio name did not match the requested name." }
    }
}
