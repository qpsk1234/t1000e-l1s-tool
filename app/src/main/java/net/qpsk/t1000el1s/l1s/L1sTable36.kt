package net.qpsk.t1000el1s.l1s

internal val typhoonIntensityCategory: Map<Int, String> by lazy {
    mapOf(
        0 to "なし",
        1 to "強い",
        2 to "非常に強い",
        3 to "猛烈な",
        15 to "その他の強さ階級分類",
    )
}
