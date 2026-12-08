package net.qpsk.t1000el1s.l1s

internal val seismicIntensityUpperLimit: Map<Int, String> by lazy {
    mapOf(
        1 to "震度0",
        2 to "震度1",
        3 to "震度2",
        4 to "震度3",
        5 to "震度4",
        6 to "震度5弱",
        7 to "震度5強",
        8 to "震度6弱",
        9 to "震度6強",
        10 to "震度7",
        11 to "〜程度以上",
        14 to "なし",
        15 to "不明",
    )
}
