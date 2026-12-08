package net.qpsk.t1000el1s.l1s

internal val ashFallWarningCode: Map<Int, String> by lazy {
    mapOf(
        1 to "少量の降灰",
        2 to "やや多量の降灰",
        3 to "多量の降灰",
        4 to "小さな噴石の落下",
        7 to "その他の防災気象情報要素2",
    )
}
