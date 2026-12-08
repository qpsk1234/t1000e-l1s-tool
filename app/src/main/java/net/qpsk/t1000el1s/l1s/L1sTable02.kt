package net.qpsk.t1000el1s.l1s

internal val informationType: Map<Int, String> by lazy {
    mapOf(
        0 to "発表",
        1 to "訂正",
        2 to "取消",
    )
}
