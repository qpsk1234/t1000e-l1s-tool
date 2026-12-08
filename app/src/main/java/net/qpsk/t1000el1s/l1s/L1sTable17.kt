package net.qpsk.t1000el1s.l1s

internal val tsunamiHeight: Map<Int, String> by lazy {
    mapOf(
        1 to "0.2m未満",
        2 to "1m",
        3 to "3m",
        4 to "5m",
        5 to "10m",
        6 to "10m超",
        13 to "該当情報なし",
        14 to "不明",
        15 to "その他の津波の高さ",
    )
}
