package net.qpsk.t1000el1s.l1s

internal val dcxMessageKind: Map<Int, String> by lazy {
    mapOf(
        0 to "Test",
        1 to "Alert",
        2 to "Update",
        3 to "All Clear",
    )
}
