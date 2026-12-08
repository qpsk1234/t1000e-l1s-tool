package net.qpsk.t1000el1s.l1s


/**
 * QZSS L1S 災危通報 (MT43) / DCX (MT44) decoder.
 *
 * Input is the 212-bit L1S data field as posted by the T1000-E custom
 * firmware: a text message containing "L1S43:" (or "L1S44:") followed by
 * 36 Base64 characters (27 bytes, last nibble padding).
 *
 * Field offsets follow IS-QZSS-DCR / azarashi, counted from the start of
 * the full 250-bit frame (preamble 8 + MT 6 + data 212 + CRC 24);
 * [field] subtracts the 14-bit header internally.
 */
object L1sDecoder {
    private val pattern = Regex("""L1S(43|44):([A-Za-z0-9+/]{36})""")

    /** Returns the fully expanded Japanese text, or null if [text] holds no L1S payload. */
    fun decodeMessage(text: String): String? {
        noteStatus(text)?.let { return it }
        val match = pattern.find(text) ?: return null
        val mt = match.groupValues[1].toInt()
        val data = base64Decode(match.groupValues[2]) ?: return null
        if (data.size < 27) return null
        return runCatching {
            if (mt == 43) decodeDcr(Bits(data)) else decodeDcx(Bits(data))
        }.getOrElse { "みちびきL1S MT$mt（デコード失敗: ${it.message}）" }
    }

    private fun base64Decode(s: String): ByteArray? {
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = ByteArray(s.length * 3 / 4)
        var o = 0
        var i = 0
        while (i < s.length) {
            var v = 0
            for (j in 0 until 4) {
                val idx = table.indexOf(s[i + j])
                if (idx < 0) return null
                v = (v shl 6) or idx
            }
            out[o++] = (v shr 16).toByte()
            out[o++] = (v shr 8).toByte()
            out[o++] = v.toByte()
            i += 4
        }
        return out
    }

    private class Bits(private val data: ByteArray) {
        fun fieldLong(offset: Int, width: Int): Long {
            val start = offset - 14
            var v = 0L
            for (i in 0 until width) {
                val bit = start + i
                val byte = data.getOrElse(bit / 8) { 0 }.toInt()
                v = (v shl 1) or ((byte shr (7 - bit % 8)) and 1).toLong()
            }
            return v
        }

        /** Extract [width] bits at frame offset [offset] (preamble+MT = 14 bits included). */
        fun field(offset: Int, width: Int): Int {
            val start = offset - 14
            var v = 0
            for (i in 0 until width) {
                val bit = start + i
                val byte = data.getOrElse(bit / 8) { 0 }.toInt()
                v = (v shl 1) or ((byte shr (7 - bit % 8)) and 1)
            }
            return v
        }
    }

    private fun Map<Int, String>.at(code: Int): String = this[code] ?: "不明（コード$code）"

    // MT43 times are UTC; convert to JST (+9h, with day rollover).
    private fun dayHourMinute(b: Bits, offset: Int): String {
        val d = b.field(offset, 5)
        val h = b.field(offset + 5, 5)
        val m = b.field(offset + 10, 6)
        if (!(d in 1..31 && h in 0..23 && m in 0..59)) return "不明"
        val jst = h + 9
        return "${d + jst / 24}日${jst % 24}時${m}分"
    }

    private fun notifications(b: Bits, offset: Int): List<String> {
        val list = mutableListOf<String>()
        for (i in 0 until 3) {
            val co = b.field(offset + i * 9, 9)
            if (co == 0) break
            list += notificationOnDisasterPrevention.at(co)
        }
        return list
    }

    private fun latLon(b: Bits, offset: Int): String {
        val latNs = b.field(offset, 1)
        val latD = b.field(offset + 1, 7)
        val latM = b.field(offset + 8, 6)
        val latS = b.field(offset + 14, 6)
        val lonEw = b.field(offset + 20, 1)
        val lonD = b.field(offset + 21, 8)
        val lonM = b.field(offset + 29, 6)
        val lonS = b.field(offset + 35, 6)
        if (latD > 90 || lonD > 180 || latM > 59 || lonM > 59) return "座標不明"
        val lat = "${if (latNs == 0) "北緯" else "南緯"}${latD}度${latM}分${latS}秒"
        val lon = "${if (lonEw == 0) "東経" else "西経"}${lonD}度${lonM}分${lonS}秒"
        return "$lat $lon"
    }

    private fun localGovernments(b: Bits, offset: Int, count: Int, stride: Int): List<String> {
        val list = mutableListOf<String>()
        for (i in 0 until count) {
            val o = offset + i * stride
            val lg = b.field(o, 23)
            if (lg == 0) break
            list += localGovernment.at(lg)
        }
        return list
    }

    private fun decodeDcr(b: Bits): String {
        val rc = b.field(14, 3)
        val dc = b.field(17, 4)
        val month = b.field(21, 4)
        val day = b.field(25, 5)
        val hour = b.field(30, 5)
        val minute = b.field(35, 6)
        val infoType = b.field(41, 2)
        val sb = StringBuilder()
        sb.append("災危通報（${disasterCategory.at(dc)}）（${informationType.at(infoType)}）")
        sb.append("［${reportClassification.at(rc)}］\n")
        val jstHour = hour + 9
        sb.append("発表時刻：${month}月${day + jstHour / 24}日${jstHour % 24}時${minute}分\n")
        when (dc) {
            1 -> { // 緊急地震速報
                val lgll = b.field(47, 3)
                val lgul = b.field(50, 3)
                if (lgll != 0) sb.append("長周期地震動階級（下限）：${longPeriodGroundMotionLowerLimit.at(lgll)}\n")
                if (lgul != 0) sb.append("長周期地震動階級（上限）：${longPeriodGroundMotionUpperLimit.at(lgul)}\n")
                notifications(b, 53).forEach { sb.append("$it\n") }
                sb.append("発生時刻：${dayHourMinute(b, 80)}\n")
                sb.append("震源の深さ：${depthOfHypocenter.at(b.field(96, 9))}\n")
                sb.append("マグニチュード：${eewMagnitude.at(b.field(105, 7))}\n")
                sb.append("震央地名：${epicenterAndHypocenter.at(b.field(112, 10))}\n")
                sb.append("予想震度：${seismicIntensityLowerLimit.at(b.field(122, 4))}〜${seismicIntensityUpperLimit.at(b.field(126, 4))}\n")
                val regions = (0 until 80).filter { b.field(130 + it, 1) == 1 }
                    .map { eewForecastRegion.at(it + 1) }
                if (regions.isNotEmpty()) sb.append("対象地域：${regions.joinToString("、")}\n")
            }
            2 -> { // 震源
                notifications(b, 53).forEach { sb.append("$it\n") }
                sb.append("発生時刻：${dayHourMinute(b, 80)}\n")
                sb.append("震源の深さ：${depthOfHypocenter.at(b.field(96, 9))}\n")
                sb.append("マグニチュード：${hypocenterMagnitude.at(b.field(105, 7))}\n")
                sb.append("震央地名：${epicenterAndHypocenter.at(b.field(112, 10))}\n")
                sb.append("震源座標：${latLon(b, 122)}\n")
            }
            3 -> { // 震度
                sb.append("発生時刻：${dayHourMinute(b, 53)}\n")
                for (i in 0 until 16) {
                    val o = 69 + i * 9
                    val es = b.field(o, 3)
                    val pl = b.field(o + 3, 6)
                    if (es == 0 && pl == 0) break
                    sb.append("${prefecture.at(pl)}：震度${seismicIntensity.at(es)}\n")
                }
            }
            4 -> { // 南海トラフ地震
                sb.append("${informationSerialCode.at(b.field(53, 4))}\n")
                val bytes = ByteArray(18) { b.field(57 + it * 8, 8).toByte() }
                sb.append("本文：${bytes.decodeToString().trim('\u0000', ' ')}\n")
                sb.append("ページ：${b.field(201, 6)}/${b.field(207, 6)}\n")
            }
            5 -> { // 津波
                notifications(b, 53).forEach { sb.append("$it\n") }
                sb.append("${tsunamiWarningCode.at(b.field(80, 4))}\n")
                for (i in 0 until 5) {
                    val o = 84 + i * 26
                    if (b.field(o, 26) == 0) break
                    val d = b.field(o, 1)
                    val h = b.field(o + 1, 5)
                    val m = b.field(o + 6, 6)
                    val arrival = when {
                        h == 31 && m == 63 -> "到達済み・不明"
                        h in 0..23 && m in 0..59 -> "${if (d == 1) "翌日" else ""}${h}時${m}分到達予想"
                        else -> "到達時刻不明"
                    }
                    sb.append("${tsunamiForecastRegion.at(b.field(o + 16, 10))}：${tsunamiHeight.at(b.field(o + 12, 4))}、$arrival\n")
                }
            }
            6 -> { // 北西太平洋津波
                sb.append("津波発生の可能性（コード${b.field(53, 3)}）\n")
                for (i in 0 until 5) {
                    val o = 56 + i * 28
                    if (b.field(o, 28) == 0) break
                    val h = b.field(o + 1, 5)
                    val m = b.field(o + 6, 6)
                    val arrival = if (h in 0..23 && m in 0..59) "${h}時${m}分到達予想" else "到達済み・不明"
                    sb.append("沿岸地域コード${b.field(o + 21, 7)}：高さコード${b.field(o + 12, 9)}、$arrival\n")
                }
            }
            8 -> { // 火山
                sb.append("活動時刻：${dayHourMinute(b, 53)}\n")
                sb.append("${volcanicWarningCode.at(b.field(69, 7))}\n")
                sb.append("火山名：${volcanoName.at(b.field(76, 12))}\n")
                localGovernments(b, 88, 5, 23).forEach { sb.append("対象：$it\n") }
            }
            9 -> { // 降灰
                sb.append("活動時刻：${dayHourMinute(b, 53)}\n")
                sb.append("${ashFallWarningType.at(b.field(69, 2))}\n")
                sb.append("火山名：${volcanoName.at(b.field(71, 12))}\n")
                for (i in 0 until 4) {
                    val o = 83 + i * 29
                    if (b.field(o, 29) == 0) break
                    sb.append(
                        "${localGovernment.at(b.field(o + 6, 23))}：" +
                            "${ashFallWarningCode.at(b.field(o + 3, 3))}（${expectedAshFallTime.at(b.field(o, 3))}）\n",
                    )
                }
            }
            10 -> { // 気象
                sb.append("${weatherWarningState.at(b.field(53, 3))}\n")
                for (i in 0 until 6) {
                    val o = 56 + i * 24
                    if (b.field(o, 24) == 0) break
                    sb.append(
                        "${weatherRelatedDisasterSubCategory.at(b.field(o, 5))}：" +
                            "${weatherForecastRegion.at(b.field(o + 5, 19))}\n",
                    )
                }
            }
            11 -> { // 洪水
                for (i in 0 until 3) {
                    val o = 53 + i * 44
                    if (b.field(o, 44) == 0) break
                    sb.append(
                        "${floodForecastRegion[b.fieldLong(o + 4, 40)] ?: "不明"}：" +
                            "${floodWarningLevel.at(b.field(o, 4))}\n",
                    )
                }
            }
            12 -> { // 台風
                sb.append("基準時刻：${dayHourMinute(b, 53)}（${typhoonReferenceTimeType.at(b.field(69, 3))}）\n")
                sb.append("経過時間：${typhoonElapsedTimeFromReferenceTime.at(b.field(80, 7))}\n")
                sb.append("台風番号：${typhoonNumber.at(b.field(87, 7))}\n")
                sb.append("大きさ：${typhoonScaleCategory.at(b.field(94, 4))}、強さ：${typhoonIntensityCategory.at(b.field(98, 4))}\n")
                sb.append("中心座標：${latLon(b, 102)}\n")
                sb.append("中心気圧：${typhoonCentralPressure.at(b.field(143, 11))}\n")
                sb.append("最大風速：${typhoonMaximumWindSpeed.at(b.field(154, 7))}\n")
                sb.append("最大瞬間風速：${typhoonMaximumGustWindSpeed.at(b.field(161, 7))}\n")
            }
            14 -> { // 海上
                for (i in 0 until 8) {
                    val o = 53 + i * 19
                    val dw = b.field(o, 5)
                    val pl = b.field(o + 5, 14)
                    if (dw == 0 && pl == 0) break
                    sb.append("${marineWarningCode.at(dw)}：${marineForecastRegion.at(pl)}\n")
                }
            }
            else -> sb.append("（カテゴリ$dc は未対応）\n")
        }
        return sb.toString().trimEnd()
    }

    /** Last L1SSTAT status line seen in a message, for the status screen. */
    var lastStatus: String? = null
        private set
    var lastStatusAtMs: Long = 0
        private set

    fun noteStatus(text: String): String? {
        val idx = text.indexOf("L1SSTAT ")
        if (idx < 0) return null
        val line = text.substring(idx + 8).trim()
        val kv = line.split(' ').mapNotNull {
            val parts = it.split('=', limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else null
        }.toMap()
        fun yn(key: String) = if (kv[key] == "1") "はい" else "いいえ"
        val ago = kv["ago"]?.toLongOrNull() ?: 0
        val out = buildString {
            append("みちびきL1S 受信状態\n")
            append("受信中: ${yn("run")} / 常時受信: ${yn("cont")} / USB給電: ${yn("usb")}\n")
            append("バッテリー: ${kv["batt"]?.takeIf { it != "-1" }?.plus("%") ?: "不明"}\n")
            append("衛星PRN: ${kv["prn"] ?: "-"} / MT43受信数: ${kv["mt43"] ?: "-"} / MT44受信数: ${kv["mt44"] ?: "-"}\n")
            append("最終受信: ${if (ago == 0L) "未受信" else "${ago}秒前"}")
        }
        lastStatus = out
        return out
    }

    private fun decodeDcx(b: Bits): String {
        val a1 = b.field(24, 2)
        val a2 = b.field(26, 9)
        val a3 = b.field(35, 5)
        val a4 = b.field(40, 7)
        val a5 = b.field(47, 2)
        val a6 = b.field(49, 1)
        val a7 = b.field(50, 14)
        val a8 = b.field(64, 2)
        val a9 = b.field(66, 1)
        val a11 = b.field(70, 10)
        val ex1 = b.field(146, 16)
        val ex2 = b.field(162, 1)
        val nullMsg = listOf(a1, a3, a4, a5, a6, a7, a8, a9, a11, ex1).all { it == 0 }
        if (nullMsg) return "災危通報DCX：ヌルメッセージ（情報なし）"
        val kind = when {
            a2 == 111 && a3 == 1 -> "Lアラート"
            a2 == 111 && (a3 == 2 || a3 == 3) -> "Jアラート"
            a2 == 111 && a3 == 4 -> "自治体情報"
            a2 == 111 -> "DCX（国内）"
            else -> "DCX（海外向け）"
        }
        val sb = StringBuilder()
        sb.append("みちびきL1S $kind\n")
        sb.append("種別: ${dcxMessageKind.at(a1)}\n")
        sb.append("災害: ${dcxHazardCategory.at(a4)} / ${dcxHazardType.at(a4)}\n")
        sb.append("深刻度: ${dcxSeverity.at(a5)}\n")
        if (a7 in 1..10080) {
            val mins = a7 - 1
            val days = listOf("月", "火", "水", "木", "金", "土", "日")
            sb.append("発生時刻(UTC): ${if (a6 == 1) "翌週" else "今週"}${days[mins / 1440]}曜 ${"%02d:%02d".format((mins % 1440) / 60, mins % 60)}\n")
        }
        sb.append("継続時間: ${dcxDuration.at(a8)}\n")
        if (a9 == 1) dcxInstructionJa[a11]?.let { sb.append("指示: $it\n") }
        if (a2 == 111 && ex1 != 0) {
            sb.append("対象地域: ${dcxTargetArea.at(ex1)}\n")
            sb.append("避難方向: ${dcxEvacuateDirection.at(ex2)}\n")
        }
        return sb.toString().trimEnd()
    }
}
