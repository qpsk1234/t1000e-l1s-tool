package net.qpsk.t1000el1s.l1s

internal val volcanicWarningCode: Map<Int, String> by lazy {
    mapOf(
        11 to "レベル1(活火山であることに留意)",
        12 to "レベル2(火口周辺規制)",
        13 to "レベル3(入山規制)",
        14 to "レベル4(高齢者等避難)",
        15 to "レベル5(避難)",
        21 to "活火山であることに留意",
        22 to "火口周辺危険",
        23 to "入山危険",
        24 to "山麓厳重警戒",
        25 to "居住地域厳重警戒",
        35 to "活火山であることに留意(海底火山)",
        36 to "周辺海域警戒",
        52 to "噴火",
        62 to "噴火したもよう",
        127 to "その他の防災気象情報要素",
    )
}
