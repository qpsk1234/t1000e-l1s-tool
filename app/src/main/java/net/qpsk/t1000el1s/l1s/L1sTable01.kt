package net.qpsk.t1000el1s.l1s

internal val disasterCategory: Map<Int, String> by lazy {
    mapOf(
        1 to "緊急地震速報",
        2 to "震源",
        3 to "震度",
        4 to "南海トラフ地震",
        5 to "津波",
        6 to "北西太平洋津波",
        8 to "火山",
        9 to "降灰",
        10 to "気象",
        11 to "洪水",
        12 to "台風",
        14 to "海上",
    )
}
