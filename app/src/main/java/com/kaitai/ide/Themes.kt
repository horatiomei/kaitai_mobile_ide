/// 预设主题:界面元素配色 + 语法高亮配色。
/// 仅预设、无自定义、无字体、无预览——数据驱动,包体增量可忽略。
package com.kaitai.ide

import androidx.compose.ui.graphics.Color

class KsyPalette(
    val comment: Color,
    val key: Color,
    val dash: Color,
    val type: Color,
    val number: Color,
    val string: Color,
    val keyword: Color,
)

class ThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    // 界面元素
    val bg: Color,
    val bar: Color,
    val panel: Color,
    val divider: Color,
    val accent: Color,
    val dim: Color,
    val dock: Color,
    // Hex 视图
    val hexBg: Color,
    val hexFg: Color,
    val hl: Color,
    val hlStrong: Color,
    val hlFg: Color,
    // 语法
    val palette: KsyPalette,
)

private val ksy = KsyPalette(
    comment = Color(0xFF8b949e), key = Color(0xFF79c0ff), dash = Color(0xFFff7b72),
    type = Color(0xFFffa657), number = Color(0xFFa5d6ff), string = Color(0xFF7ee787),
    keyword = Color(0xFFd2a8ff),
)

private val gruv = KsyPalette(
    comment = Color(0xFF928374), key = Color(0xFF83a598), dash = Color(0xFFfb4934),
    type = Color(0xFFfabd2f), number = Color(0xFFb8bb26), string = Color(0xFFb8bb26),
    keyword = Color(0xFFd3869b),
)

private val forestP = KsyPalette(
    comment = Color(0xFF6e8b7d), key = Color(0xFF8ddb8c), dash = Color(0xFFff7b72),
    type = Color(0xFF56d364), number = Color(0xFFa5d6ff), string = Color(0xFFe3b341),
    keyword = Color(0xFFd2a8ff),
)

private val oneDark = KsyPalette(
    comment = Color(0xFFa08a75), key = Color(0xFFffb454), dash = Color(0xFFf07171),
    type = Color(0xFF82aaff), number = Color(0xFFf78c6c), string = Color(0xFFc3e88d),
    keyword = Color(0xFFc792ea),
)

private val ghLight = KsyPalette(
    comment = Color(0xFF6e7781), key = Color(0xFF0550ae), dash = Color(0xFFcf222e),
    type = Color(0xFF953800), number = Color(0xFF0550ae), string = Color(0xFF0a3069),
    keyword = Color(0xFF8250df),
)

val themes = listOf(
    ThemeSpec(
        id = "github-dark", name = "深空(默认)", dark = true,
        bg = Color(0xFF141a22), bar = Color(0xFF1e2530), panel = Color(0xFF10161d),
        divider = Color(0xFF0c1014), accent = Color(0xFF4f8cff), dim = Color(0xFF8a94a6),
        dock = Color(0xFF1b2330), hexBg = Color(0xFF0d1117), hexFg = Color(0xFFd8e0ea),
        hl = Color(0xFF2b4a77), hlStrong = Color(0xFF3e6cb0), hlFg = Color.White,
        palette = ksy,
    ),
    ThemeSpec(
        id = "graphite", name = "石墨", dark = true,
        bg = Color(0xFF141619), bar = Color(0xFF1d2024), panel = Color(0xFF101214),
        divider = Color(0xFF0b0d0f), accent = Color(0xFF9aa4ae), dim = Color(0xFF8b949e),
        dock = Color(0xFF1d2024), hexBg = Color(0xFF0f1113), hexFg = Color(0xFFc9d1d9),
        hl = Color(0xFF33383d), hlStrong = Color(0xFF444c55), hlFg = Color.White,
        palette = gruv,
    ),
    ThemeSpec(
        id = "forest", name = "森野", dark = true,
        bg = Color(0xFF0f1512), bar = Color(0xFF15201a), panel = Color(0xFF0c110e),
        divider = Color(0xFF09100c), accent = Color(0xFF3fbf7f), dim = Color(0xFF7d9b8c),
        dock = Color(0xFF15201a), hexBg = Color(0xFF0b100d), hexFg = Color(0xFFcfe8db),
        hl = Color(0xFF1c4433), hlStrong = Color(0xFF2a6b50), hlFg = Color.White,
        palette = forestP,
    ),
    ThemeSpec(
        id = "warm-night", name = "暖夜", dark = true,
        bg = Color(0xFF191210), bar = Color(0xFF241a14), panel = Color(0xFF120d0a),
        divider = Color(0xFF0f0a07), accent = Color(0xFFFFb454), dim = Color(0xFFa08a75),
        dock = Color(0xFF241a14), hexBg = Color(0xFF120d0a), hexFg = Color(0xFFe8d8c8),
        hl = Color(0xFF4d3a24), hlStrong = Color(0xFF6b4f2e), hlFg = Color.White,
        palette = oneDark,
    ),
    ThemeSpec(
        id = "daylight", name = "日间", dark = false,
        bg = Color(0xFFf6f8fa), bar = Color(0xFFeaeef2), panel = Color(0xFFffffff),
        divider = Color(0xFFd0d7de), accent = Color(0xFF0969da), dim = Color(0xFF57606a),
        dock = Color(0xFFeaeef2), hexBg = Color(0xFFffffff), hexFg = Color(0xFF24292f),
        hl = Color(0xFFcfe3ff), hlStrong = Color(0xFFa8ceff), hlFg = Color(0xFF1b1f24),
        palette = ghLight,
    ),
)

fun themeById(id: String): ThemeSpec = themes.firstOrNull { it.id == id } ?: themes[0]
