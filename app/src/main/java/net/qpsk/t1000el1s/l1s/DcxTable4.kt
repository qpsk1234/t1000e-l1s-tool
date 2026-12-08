package net.qpsk.t1000el1s.l1s

internal val dcxDuration: Map<Int, String> by lazy {
    mapOf(
        0 to "Unknown",
        1 to "Duration < 6H",
        2 to "6H <= Duration < 12H",
        3 to "12H <= Duration < 24H",
    )
}
