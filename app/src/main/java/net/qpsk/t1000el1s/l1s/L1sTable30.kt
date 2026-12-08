package net.qpsk.t1000el1s.l1s

internal val marineWarningCode: Map<Int, String> by lazy {
    mapOf(
        0 to "海上警報解除",
        10 to "海上着氷警報",
        11 to "海上濃霧警報",
        12 to "海上うねり警報",
        20 to "海上風警報",
        21 to "海上強風警報",
        22 to "海上暴風警報",
        23 to "海上台風警報",
        31 to "その他の警報等情報要素_海上警報",
    )
}
