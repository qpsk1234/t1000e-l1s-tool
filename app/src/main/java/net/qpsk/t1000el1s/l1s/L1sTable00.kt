package net.qpsk.t1000el1s.l1s

internal val reportClassification: Map<Int, String> by lazy {
    mapOf(
        1 to "最優先",
        2 to "優先",
        3 to "通常",
        7 to "訓練/試験",
    )
}
