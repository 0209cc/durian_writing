package com.liulian.writing

// 仅对应 fanqieChapter 校验过的 dc027189e0ba4cd.otf。按 U+E3E8 起的码位排列，
// 与 Source Han Sans SC Normal 2.002 字形核对；下划线是 cmap 空位，不是可输出的字符。
private const val fanqieGlyphs =
    "D在主特家军然表场4要只v和_6别还g现儿岁__此象月3出战工相" +
        "o男直失世F都平文什VO将真T那当_会立些u是十张学气大爱两命全" +
        "后东性通被1它乐接而感车山公了常以何可话先pi叫轻M士w着变尔快" +
        "l个说少色里安花远7难师放t报认面道S_克地度I好机U民写把万同" +
        "水新没书电吃像斯5为y白几日教看但第加候作上拉住有法r事应位利你" +
        "声身国问马女他Y比父xAHNsX边美对所金活回意到z从j知又内因" +
        "点Q三定8Rb正或夫向德听更_得告并本q过记L让打f人就者去原满" +
        "体做经K走如孩cG给使物_最笑部_员等受k行一条果动光门头见往自" +
        "解成处天能于名其发总母的死手入路进心来h时力多开已许d至由很界n" +
        "小与Z想代么分生口再妈望次西风种带J_实情才这_E我神格长觉间年" +
        "眼无不亲关结0友信下却重己老2音字m呢明之前高PB目太e9起稜她" +
        "也W用方子英每理便四数期中C外样a海们任"

// 仅在拆书时处理已核验为公开免费的番茄章节；保留阅读器使用的原文和离线缓存。
internal suspend fun Chapter.forFanqieStudy(): Chapter {
    // 第 15、16 平面的私用字符不属于该字体；不要把它们作为普通代理对传给拆书。
    if (body.any { it in '\uDB80'..'\uDBFF' }) throw StudyError("此章含未识别的番茄网页字形，暂不能拆书")
    if (!body.requiresWebFont()) return this
    val text = buildString(body.length) {
        for (char in body) {
            if (char !in '\uE000'..'\uF8FF') {
                append(char)
                continue
            }
            val glyph = fanqieGlyphs.getOrNull(char - '\uE3E8')
            if (glyph == null || glyph == '_') throw StudyError("此章含未识别的番茄网页字形，暂不能拆书")
            append(glyph)
        }
    }
    return copy(body = text)
}
