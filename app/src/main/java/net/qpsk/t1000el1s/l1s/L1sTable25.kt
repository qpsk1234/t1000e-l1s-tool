package net.qpsk.t1000el1s.l1s

internal val weatherWarningState: Map<Int, String> by lazy {
    mapOf(
        1 to "発表",
        2 to "解除",
    )
}
