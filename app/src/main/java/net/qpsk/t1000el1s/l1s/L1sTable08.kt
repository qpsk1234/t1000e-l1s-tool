package net.qpsk.t1000el1s.l1s

internal val seismicIntensity: Map<Int, String> by lazy {
    mapOf(
        1 to "4未満",
        2 to "4",
        3 to "5弱",
        4 to "5強",
        5 to "6弱",
        6 to "6強",
        7 to "7",
    )
}
