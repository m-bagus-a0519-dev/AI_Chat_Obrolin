package com.obrolin.server

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** Perangkat yang sudah dipasangkan (token disimpan dalam bentuk hash). */
data class PairedDevice(val id: String, val name: String, val tokenHash: String, val createdAt: Long, val lastSeen: Long)

/** Alamat server yang bisa dibuka dari perangkat lain. */
data class ServerAddress(val label: String, val host: String, val isTailscale: Boolean)

/** Hanya alamat jaringan lokal & Tailscale yang boleh mengakses server. */
object IpFilter {
    fun isAllowed(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
        val b = addr.address
        return when (addr) {
            // 100.64.0.0/10 (CGNAT, dipakai Tailscale)
            is Inet4Address -> (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
            // fc00::/7 (ULA, termasuk Tailscale fd7a:115c:a1e0::/48)
            is Inet6Address -> (b[0].toInt() and 0xFE) == 0xFC
            else -> false
        }
    }

    fun isTailscale(addr: InetAddress): Boolean {
        val b = addr.address
        return addr is Inet4Address && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
    }
}

/**
 * Keamanan akses web: PIN pairing (berganti tiap server dinyalakan), token per perangkat,
 * PIN chat privat, sesi privat sementara, dan pembatas percobaan PIN yang salah.
 */
class WebAccess(context: Context) {
    private val prefs = context.getSharedPreferences("web_access", Context.MODE_PRIVATE)
    private val rnd = SecureRandom()

    private val _devices = MutableStateFlow(loadDevices())
    val devices: StateFlow<List<PairedDevice>> = _devices.asStateFlow()

    private val _pairingPin = MutableStateFlow(newPin())
    val pairingPin: StateFlow<String> = _pairingPin.asStateFlow()

    private val _privatePinSet = MutableStateFlow(prefs.getString("privatePinHash", null) != null)
    val privatePinSet: StateFlow<Boolean> = _privatePinSet.asStateFlow()

    var port: Int
        get() = prefs.getInt("port", 8080)
        set(v) { prefs.edit().putInt("port", v).apply() }

    /** Menit tanpa akses sebelum server mati otomatis; 0 = tidak pernah. */
    var autoStopMin: Int
        get() = prefs.getInt("autoStopMin", 30)
        set(v) { prefs.edit().putInt("autoStopMin", v).apply() }

    // ---------- Pembatas percobaan ----------

    private var failures = 0
    private var lockedUntil = 0L

    /** Detik tersisa bila sedang dikunci karena terlalu banyak PIN salah; 0 = boleh mencoba. */
    fun lockedSeconds(): Long = maxOf(0L, (lockedUntil - System.currentTimeMillis()) / 1000)

    private fun fail() {
        failures++
        if (failures >= 5) {
            lockedUntil = System.currentTimeMillis() + 5 * 60_000L
            failures = 0
        }
    }

    // ---------- Pairing ----------

    fun regeneratePin() { _pairingPin.value = newPin() }

    private fun newPin(): String = (100_000 + rnd.nextInt(900_000)).toString()

    /** Kembalikan token baru bila PIN benar; token mentah hanya dikirim sekali ke perangkat. */
    @Synchronized
    fun pair(pin: String, name: String): String? {
        if (lockedSeconds() > 0) return null
        if (pin.trim() != _pairingPin.value) { fail(); return null }
        failures = 0
        val token = randomHex(32)
        val now = System.currentTimeMillis()
        val dev = PairedDevice("d_" + randomHex(4), name.trim().take(40).ifBlank { "Perangkat" }, sha256(token), now, now)
        saveDevices(_devices.value + dev)
        regeneratePin() // PIN sekali pakai
        return token
    }

    private var lastSeenSave = 0L

    fun verify(token: String?): PairedDevice? {
        if (token.isNullOrBlank()) return null
        val h = sha256(token)
        val dev = _devices.value.firstOrNull { it.tokenHash == h } ?: return null
        val now = System.currentTimeMillis()
        if (now - lastSeenSave > 60_000) {
            lastSeenSave = now
            saveDevices(_devices.value.map { if (it.id == dev.id) it.copy(lastSeen = now) else it })
        }
        return dev
    }

    fun revoke(id: String) = saveDevices(_devices.value.filterNot { it.id == id })

    // ---------- PIN chat privat ----------

    private val sessions = ConcurrentHashMap<String, Long>()
    private val sessionTtl = 15 * 60_000L

    fun setPrivatePin(pin: String?) {
        if (pin.isNullOrBlank()) {
            prefs.edit().remove("privatePinHash").remove("privatePinSalt").apply()
            sessions.clear()
        } else {
            val salt = randomHex(16)
            prefs.edit().putString("privatePinSalt", salt).putString("privatePinHash", sha256(salt + pin.trim())).apply()
        }
        _privatePinSet.value = !pin.isNullOrBlank()
    }

    @Synchronized
    fun unlockPrivate(pin: String): String? {
        if (lockedSeconds() > 0) return null
        val hash = prefs.getString("privatePinHash", null) ?: return null
        val salt = prefs.getString("privatePinSalt", "") ?: ""
        if (sha256(salt + pin.trim()) != hash) { fail(); return null }
        failures = 0
        val session = randomHex(24)
        sessions[session] = System.currentTimeMillis() + sessionTtl
        return session
    }

    /** Sesi privat berlaku 15 menit sejak akses terakhir. */
    fun checkPrivate(session: String?): Boolean {
        if (session.isNullOrBlank() || !_privatePinSet.value) return false
        val exp = sessions[session] ?: return false
        val now = System.currentTimeMillis()
        if (exp < now) { sessions.remove(session); return false }
        sessions[session] = now + sessionTtl
        return true
    }

    fun clearSessions() = sessions.clear()

    // ---------- Alamat ----------

    fun addresses(): List<ServerAddress> {
        val out = ArrayList<ServerAddress>()
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { nif ->
                if (!nif.isUp || nif.isLoopback) return@forEach
                nif.inetAddresses.toList().filterIsInstance<Inet4Address>().forEach { a ->
                    val host = a.hostAddress ?: return@forEach
                    val name = nif.name.lowercase()
                    val label = when {
                        IpFilter.isTailscale(a) -> "Tailscale"
                        name.startsWith("wlan") -> "Wi-Fi"
                        name.startsWith("ap") || name.startsWith("swlan") || name.contains("softap") -> "Hotspot HP ini"
                        name.startsWith("rndis") || name.startsWith("usb") -> "USB tethering"
                        a.isSiteLocalAddress -> "Jaringan lokal ($name)"
                        else -> return@forEach // alamat seluler/publik tidak ditampilkan
                    }
                    out.add(ServerAddress(label, host, IpFilter.isTailscale(a)))
                }
            }
        }
        return out.sortedBy { if (it.isTailscale) 1 else 0 }
    }

    // ---------- Penyimpanan ----------

    private fun loadDevices(): List<PairedDevice> {
        val raw = prefs.getString("devices", null) ?: return emptyList()
        return runCatching {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull ?: 0L
                PairedDevice(s("id") ?: return@mapNotNull null, s("name") ?: "Perangkat", s("tokenHash") ?: return@mapNotNull null, l("createdAt"), l("lastSeen"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun saveDevices(list: List<PairedDevice>) {
        _devices.value = list
        val json = buildJsonArray {
            list.forEach { d ->
                add(buildJsonObject {
                    put("id", d.id); put("name", d.name); put("tokenHash", d.tokenHash)
                    put("createdAt", d.createdAt); put("lastSeen", d.lastSeen)
                })
            }
        }
        prefs.edit().putString("devices", json.toString()).apply()
    }

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes).also { rnd.nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
