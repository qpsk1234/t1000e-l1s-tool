package net.qpsk.t1000el1s.l1s

internal val dcxSeverity: Map<Int, String> by lazy {
    mapOf(
        0 to "Unknown",
        1 to "Moderate - Possible threat to life or property",
        2 to "Severe - Significant threat to life or property",
        3 to "Extreme - Extraordinary threat to life or property",
    )
}
