package com.fengkao.timetable.data.shower.ble

/**
 * 蓝牙水表的「空口广播地址 ↔ 服务端台账 MAC」换算与连接候选策略（来自 linyu v3.2.4）。
 *
 * 蓝牙规范要求随机静态地址最高两位置 1：部分设备把真实公开 MAC 的首字节 `00` 改成 `C0`
 * 作为广播地址（如 `C0:15:83:…` ↔ `00:15:83:…`）。手机蓝牙栈只认空口广播地址，而服务端
 * 台账/部分学校记录的是另一个；认错地址时连接要等满超时才失败。
 *
 * 候选顺序：已保存/已命中会话地址 → 本次扫描广播地址 → 历史成功地址 → 台账（realMac 优先）→ 派生地址。
 * 只有与 `base` 属于同一设备（相同或仅最高两位 00↔C0 差异）的候选才会采纳，防串台。
 */
object MacFormat {

    /** 规范化：12 位十六进制、无分隔、大写。不是 MAC 返回 null */
    fun normalize(mac: String): String? {
        val hex = mac.filter { it.isLetterOrDigit() }
        if (hex.length != 12) return null
        if (!hex.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) return null
        return hex.uppercase()
    }

    /** 查台账时依次尝试的候选，第一个永远是原样。 */
    fun lookupVariants(mac: String): List<String> {
        val canon = normalize(mac) ?: return listOf(mac)
        val out = mutableListOf(mac)
        publicAddressOf(canon)?.let { derived ->
            if (derived.lowercase() != mac) out.add(derived.lowercase())
        }
        return out
    }

    /** 广播地址 → 台账 MAC（清掉首字节最高两位）。本来就是公开地址时返回 null */
    fun publicAddressOf(mac: String): String? {
        val canon = normalize(mac) ?: return null
        val first = canon.substring(0, 2).toIntOrNull(16) ?: return null
        if (first and 0xC0 == 0) return null
        return (first and 0x3F).toString(16).uppercase().padStart(2, '0') + canon.substring(2)
    }

    /** 台账 MAC → 蓝牙连接地址（首字节最高两位置 1，无分隔大写）。推不出来时原样规范化返回。 */
    fun connectAddressFor(ledgerMac: String): String {
        val canon = normalize(ledgerMac) ?: return ledgerMac
        val first = canon.substring(0, 2).toIntOrNull(16) ?: return ledgerMac
        if (first and 0xC0 != 0) return canon
        return (first or 0xC0).toString(16).uppercase().padStart(2, '0') + canon.substring(2)
    }

    /** 两个 MAC 是否指向同一台设备的「公开地址 ↔ 派生随机静态地址」家族。 */
    fun isSameDeviceMac(a: String, b: String): Boolean {
        val na = normalize(a) ?: return false
        val nb = normalize(b) ?: return false
        if (na == nb) return true
        if (na.substring(2) != nb.substring(2)) return false
        val fa = na.substring(0, 2).toInt(16)
        val fb = nb.substring(0, 2).toInt(16)
        return (fa and 0x3F) == (fb and 0x3F) &&
            ((fa and 0xC0 == 0 && fb and 0xC0 == 0xC0) ||
                (fb and 0xC0 == 0 && fa and 0xC0 == 0xC0))
    }

    enum class BleConnectSource(val tag: String) {
        SCAN("scan"), SAVED("saved"), LEDGER("ledger"), DERIVED("derived")
    }

    data class BleConnectCandidate(val mac: String, val source: BleConnectSource)

    /** 生成去重且有序的蓝牙连接候选地址列表；所有外部来源都校验与 base 同族。 */
    fun connectCandidates(
        ledgerMac: String,
        realMac: String? = null,
        scannedMac: String? = null,
        savedMac: String? = null,
        preferredMac: String? = null,
    ): List<BleConnectCandidate> {
        val baseRaw = realMac?.takeIf { it.isNotBlank() } ?: ledgerMac
        val base = normalize(baseRaw) ?: return emptyList()
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<BleConnectCandidate>()
        fun addIfValid(raw: String?, source: BleConnectSource) {
            val norm = raw?.let(::normalize) ?: return
            if (!isSameDeviceMac(norm, base)) return
            if (seen.add(norm)) out.add(BleConnectCandidate(norm, source))
        }
        addIfValid(preferredMac, BleConnectSource.SAVED)
        addIfValid(scannedMac, BleConnectSource.SCAN)
        addIfValid(savedMac, BleConnectSource.SAVED)
        addIfValid(base, BleConnectSource.LEDGER)
        addIfValid(connectAddressFor(base), BleConnectSource.DERIVED)
        return out
    }
}
