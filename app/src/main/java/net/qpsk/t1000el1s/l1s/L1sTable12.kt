package net.qpsk.t1000el1s.l1s

internal val longPeriodGroundMotionUpperLimit: Map<Int, String> by lazy {
    mapOf(
        0 to "該当情報なし",
        1 to "長周期地震動階級1未満",
        2 to "長周期地震動階級1",
        3 to "長周期地震動階級2",
        4 to "長周期地震動階級3",
        5 to "長周期地震動階級4",
        6 to "〜程度以上",
        7 to "不明",
    )
}
