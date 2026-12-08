package net.qpsk.t1000el1s.l1s

internal val weatherRelatedDisasterSubCategory: Map<Int, String> by lazy {
    mapOf(
        1 to "暴風雪特別警報",
        2 to "大雨特別警報",
        3 to "暴風特別警報",
        4 to "大雪特別警報",
        5 to "波浪特別警報",
        6 to "高潮特別警報",
        7 to "全ての気象特別警報",
        21 to "記録的短時間大雨情報",
        22 to "竜巻注意情報",
        23 to "土砂災害警戒情報",
        31 to "その他の警報等情報要素",
    )
}
