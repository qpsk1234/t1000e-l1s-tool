package net.qpsk.t1000el1s.l1s

internal val floodWarningLevel: Map<Int, String> by lazy {
    mapOf(
        1 to "警報解除",
        2 to "氾濫警戒情報",
        3 to "氾濫危険情報",
        4 to "氾濫発生情報",
        15 to "その他の警戒レベル",
    )
}
