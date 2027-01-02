package com.applemusicktv.ui.navigation

import com.applemusicktv.util.tr

enum class TopNavTab(private val enLabel: String, private val zhLabel: String) {
    ListenNow("Listen Now", "主页"),
    Browse("Browse", "新发现"),
    Videos("Videos", "MV"),
    Radio("Radio", "广播"),
    Library("Library", "资料库"),
    Search("Search", "搜索"),
    NowPlaying("Now Playing", "正在播放"),
    Dev("⚙", "⚙");

    val label: String get() = tr(enLabel, zhLabel)
}
