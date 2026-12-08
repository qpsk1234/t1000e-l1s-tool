package net.qpsk.t1000el1s.l1s

internal val tsunamiWarningCode: Map<Int, String> by lazy {
    mapOf(
        1 to "津波なし",
        2 to "警報解除",
        3 to "津波警報",
        4 to "大津波警報",
        5 to "大津波警報：発表",
        15 to "その他の警報",
    )
}
