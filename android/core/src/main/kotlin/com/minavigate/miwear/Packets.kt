package com.minavigate.miwear

// Xiaomi wear Command builders/parsers. Field numbers from BandNotes (MIT, MiWearProtobuf.swift),
// cross-checked against Gadgetbridge's described xiaomi.proto / wear_thirdparty_app.proto.

object CommandType {
    const val ACCOUNT = 1L
    const val SYSTEM = 2L
    const val THIRD_PARTY_APP = 20L
    const val DATA_UPLOAD = 22L
}

class Packet(val type: Long, val subtype: Long, val fields: List<ProtoField>) {
    override fun toString() = "Packet($type/$subtype, ${fields.size} fields)"
}

class RpkRef(val packageName: String, val fingerprint: ByteArray)

class RpkApp(val packageName: String, val fingerprint: ByteArray, val versionCode: Long, val name: String) {
    val ref get() = RpkRef(packageName, fingerprint)
}

class UploadAck(val status: Long, val resumePosition: Long, val chunkSize: Long)

object Packets {
    // Upload type for quick apps in DataUpload (watchface = 16, firmware = 32).
    const val UPLOAD_TYPE_RPK = 64L

    private fun cmd(type: Long, sub: Long, body: ProtoWriter.() -> Unit = {}) =
        ProtoWriter().uint(1, type).uint(2, sub).apply(body).bytes()

    fun authStep1(phoneNonce: ByteArray) = cmd(CommandType.ACCOUNT, 26) {
        message(3) { message(30) { bytes(1, phoneNonce) } }
    }

    /**
     * deviceType selects the transport the band keeps open: 0 = Android (SPP, as Gadgetbridge sends),
     * 1 = iOS (BLE; per BandNotes, Vela closes BLE after auth if it sees 0). Proto2 required, so 0
     * is still written. apiLevel must be a float.
     */
    fun authDeviceInfo(deviceType: Int, apiLevel: Float, phoneModel: String, region: String) = ProtoWriter()
        .uint(1, deviceType.toLong())
        .float(2, apiLevel)
        .string(3, phoneModel)
        .uint(4, 224)
        .string(5, region)
        .bytes()

    fun authStep3(encryptedNonces: ByteArray, encryptedDeviceInfo: ByteArray) = cmd(CommandType.ACCOUNT, 27) {
        message(3) { message(32) { bytes(1, encryptedNonces); bytes(2, encryptedDeviceInfo) } }
    }

    fun getDeviceInfo() = cmd(CommandType.SYSTEM, 2)

    fun getAppList() = cmd(CommandType.THIRD_PARTY_APP, 0)

    fun prepareInstall(packageName: String, versionCode: Long, size: Long) = cmd(CommandType.THIRD_PARTY_APP, 1) {
        message(22) { message(2) { string(1, packageName); uint(2, versionCode); uint(3, size) } }
    }

    private fun ProtoWriter.ref(field: Int, r: RpkRef) = message(field) {
        string(1, r.packageName)
        if (r.fingerprint.isNotEmpty()) bytes(2, r.fingerprint)
    }

    fun uninstall(r: RpkRef) = cmd(CommandType.THIRD_PARTY_APP, 3) { message(22) { ref(5, r) } }

    fun launch(r: RpkRef) = cmd(CommandType.THIRD_PARTY_APP, 4) {
        message(22) { message(6) { ref(1, r); string(2, r.packageName) } }
    }

    /** 20/7: status 1 = phone app connected, 2 = disconnected. */
    fun phoneAppStatus(r: RpkRef, status: Long) = cmd(CommandType.THIRD_PARTY_APP, 7) {
        message(22) { message(8) { ref(1, r); uint(2, status) } }
    }

    fun sendMessage(r: RpkRef, payload: ByteArray) = cmd(CommandType.THIRD_PARTY_APP, 8) {
        message(22) { message(9) { ref(1, r); bytes(2, payload) } }
    }

    fun dataUploadRequest(md5: ByteArray, size: Long, type: Long = UPLOAD_TYPE_RPK) = cmd(CommandType.DATA_UPLOAD, 0) {
        message(24) { message(1) { uint(1, type); bytes(2, md5); uint(3, size) } }
    }

    // ---- parsing ----

    /** Accepts only plausible commands, so a wrong decryption guess is rejected rather than misread. */
    fun parse(data: ByteArray): Packet? {
        val f = data.fields() ?: return null
        val type = f.varintOf(1) ?: return null
        if (type !in 1..100) return null
        return Packet(type, f.varintOf(2) ?: 0, f)
    }

    fun authStep2(p: Packet): Pair<ByteArray, ByteArray>? {
        val v = p.fields.bytesOf(3)?.fields()?.bytesOf(31)?.fields() ?: return null
        val nonce = v.bytesOf(1) ?: return null
        val hmac = v.bytesOf(2) ?: return null
        return nonce to hmac
    }

    /** Status in auth(3).result(33).status(1) when present; null when the band sends no status. */
    fun authStep3Status(p: Packet): Long? =
        p.fields.bytesOf(3)?.fields()?.bytesOf(33)?.fields()?.varintOf(1) ?: p.fields.varintOf(100)

    /** The device-info reply is a bag of nested strings; pull out model / firmware heuristically. */
    fun deviceInfoStrings(p: Packet): List<String> {
        val out = ArrayList<String>()
        fun walk(b: ByteArray, depth: Int) {
            if (depth > 4) return
            val f = b.fields() ?: return
            for (x in f) {
                val v = x.bytes ?: continue
                if (v.size >= 3 && v.all { it in 32..126 }) out += String(v, Charsets.US_ASCII)
                else walk(v, depth + 1)
            }
        }
        (p.fields.bytesOf(4) ?: p.fields.bytesOf(3))?.let { walk(it, 0) }
        return out
    }

    fun appList(p: Packet): List<RpkApp> {
        val list = p.fields.bytesOf(22)?.fields()?.bytesOf(1)?.fields() ?: return emptyList()
        return list.filter { it.number == 1 }.mapNotNull { item ->
            val f = item.bytes?.fields() ?: return@mapNotNull null
            val pkg = f.bytesOf(1)?.toString(Charsets.UTF_8) ?: return@mapNotNull null
            RpkApp(pkg, f.bytesOf(2) ?: ByteArray(0), f.varintOf(3) ?: 0, f.bytesOf(5)?.toString(Charsets.UTF_8) ?: pkg)
        }
    }

    /** 20/1 reply: rpk(22).installStart(3).cmd(1); 0 = approved. */
    fun prepareInstallCmd(p: Packet): Long? =
        p.fields.bytesOf(22)?.fields()?.bytesOf(3)?.fields()?.let { it.varintOf(1) ?: 0 }

    /** 20/2: rpk(22).result(4) { status(1), package(2) or app(3).package(1) }. */
    fun installResult(p: Packet): Pair<Long, String>? {
        val r = p.fields.bytesOf(22)?.fields()?.bytesOf(4)?.fields() ?: return null
        val pkg = r.bytesOf(2)?.toString(Charsets.UTF_8)
            ?: r.bytesOf(3)?.fields()?.bytesOf(1)?.toString(Charsets.UTF_8) ?: ""
        return (r.varintOf(1) ?: 0) to pkg
    }

    fun uploadAck(p: Packet): UploadAck? {
        val a = p.fields.bytesOf(24)?.fields()?.bytesOf(2)?.fields() ?: return null
        return UploadAck(a.varintOf(2) ?: 0, a.varintOf(4) ?: 0, a.varintOf(5) ?: 0)
    }

    /** 20/6: the band opened a quick app and asks whether the phone side is ready. */
    fun appStatusRequest(p: Packet): RpkRef? {
        val r = p.fields.bytesOf(22)?.fields()?.bytesOf(5)?.fields() ?: return null
        return RpkRef(r.bytesOf(1)?.toString(Charsets.UTF_8) ?: return null, r.bytesOf(2) ?: ByteArray(0))
    }

    /** 20/9: message from a quick app's interconnect. */
    fun incomingMessage(p: Packet): Pair<RpkRef, ByteArray>? {
        val m = p.fields.bytesOf(22)?.fields()?.bytesOf(9)?.fields() ?: return null
        val a = m.bytesOf(1)?.fields() ?: return null
        val ref = RpkRef(a.bytesOf(1)?.toString(Charsets.UTF_8) ?: return null, a.bytesOf(2) ?: ByteArray(0))
        return ref to (m.bytesOf(2) ?: ByteArray(0))
    }
}
