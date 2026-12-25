package com.liulian.writing

// 编号写入书库和备份，不能随设置里的展示顺序改变。
internal enum class InkTheme(val id: Int, val label: String, val night: Boolean = false) {
    FollowSystem(0, "跟随系统"),
    Paper(1, "纸白"),
    Ink(2, "墨夜", night = true),
    Bamboo(3, "竹青"),
    Apricot(4, "杏笺"),
    Sky(5, "霁蓝"),
    Stars(6, "星夜", night = true);

    fun resolve(systemNight: Boolean) = when {
        this != FollowSystem -> this
        systemNight -> Ink
        else -> Paper
    }

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: FollowSystem
    }
}
