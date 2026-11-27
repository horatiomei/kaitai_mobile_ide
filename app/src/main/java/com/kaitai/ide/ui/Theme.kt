package com.kaitai.ide.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

/** .ksy 语法高亮配色(随主题)。 */
data class KsyPalette(
    val comment: Color,
    val key: Color,
    val dash: Color,
    val type: Color,
    val number: Color,
    val string: Color,
    val keyword: Color,
)

/** 预设主题:界面元素配色 + 语法高亮配色(数据驱动,包体增量可忽略)。 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    val bg: Color,
    val bar: Color,
    val panel: Color,
    val divider: Color,
    val accent: Color,
    val dim: Color,
    val dock: Color,
    val hexBg: Color,
    val hexFg: Color,
    val hl: Color,
    val hlStrong: Color,
    val hlFg: Color,
    val palette: KsyPalette,
)

val githubDark = ThemeSpec(
    id = "github-dark", name = "深空(默认)", dark = true,
    bg = Color(0xFF141A22), bar = Color(0xFF1E2530), panel = Color(0xFF10161D),
    divider = Color(0xFF0C1014), accent = Color(0xFF4F8CFF), dim = Color(0xFF8A94A6),
    dock = Color(0xFF1B2330), hexBg = Color(0xFF0D1117), hexFg = Color(0xFFD8E0EA),
    hl = Color(0xFF2B4A77), hlStrong = Color(0xFF3E6CB0), hlFg = Color.White,
    palette = KsyPalette(
        comment = Color(0xFF8B949E), key = Color(0xFF79C0FF), dash = Color(0xFFFF7B72),
        type = Color(0xFFFFA657), number = Color(0xFFA5D6FF), string = Color(0xFF7EE787),
        keyword = Color(0xFFD2A8FF),
    ),
)

val graphite = ThemeSpec(
    id = "graphite", name = "石墨", dark = true,
    bg = Color(0xFF141619), bar = Color(0xFF1D2024), panel = Color(0xFF101214),
    divider = Color(0xFF0B0D0F), accent = Color(0xFF9AA4AE), dim = Color(0xFF8B949E),
    dock = Color(0xFF1D2024), hexBg = Color(0xFF0F1113), hexFg = Color(0xFFC9D1D9),
    hl = Color(0xFF33383D), hlStrong = Color(0xFF444C55), hlFg = Color.White,
    palette = KsyPalette(
        comment = Color(0xFF928374), key = Color(0xFF83A598), dash = Color(0xFFFB4934),
        type = Color(0xFFFABD2F), number = Color(0xFFB8BB26), string = Color(0xFFB8BB26),
        keyword = Color(0xFFD3869B),
    ),
)

val forest = ThemeSpec(
    id = "forest", name = "森野", dark = true,
    bg = Color(0xFF0F1512), bar = Color(0xFF15201A), panel = Color(0xFF0C110E),
    divider = Color(0xFF09100C), accent = Color(0xFF3FBF7F), dim = Color(0xFF7D9B8C),
    dock = Color(0xFF15201A), hexBg = Color(0xFF0B100D), hexFg = Color(0xFFCFE8DB),
    hl = Color(0xFF1C4433), hlStrong = Color(0xFF2A6B50), hlFg = Color.White,
    palette = KsyPalette(
        comment = Color(0xFF6E8B7D), key = Color(0xFF8DDB8C), dash = Color(0xFFFF7B72),
        type = Color(0xFF56D364), number = Color(0xFFA5D6FF), string = Color(0xFFE3B341),
        keyword = Color(0xFFD2A8FF),
    ),
)

val warmNight = ThemeSpec(
    id = "warm-night", name = "暖夜", dark = true,
    bg = Color(0xFF191210), bar = Color(0xFF241A14), panel = Color(0xFF120D0A),
    divider = Color(0xFF0F0A07), accent = Color(0xFFFFB454), dim = Color(0xFFA08A75),
    dock = Color(0xFF241A14), hexBg = Color(0xFF120D0A), hexFg = Color(0xFFE8D8C8),
    hl = Color(0xFF4D3A24), hlStrong = Color(0xFF6B4F2E), hlFg = Color.White,
    palette = KsyPalette(
        comment = Color(0xFFA08A75), key = Color(0xFFFFB454), dash = Color(0xFFF07171),
        type = Color(0xFF82AAFF), number = Color(0xFFF78C6C), string = Color(0xFFC3E88D),
        keyword = Color(0xFFC792EA),
    ),
)

val daylight = ThemeSpec(
    id = "daylight", name = "日间", dark = false,
    bg = Color(0xFFF6F8FA), bar = Color(0xFFEAEFF2), panel = Color(0xFFFFFFFF),
    divider = Color(0xFFD0D7DE), accent = Color(0xFF0969DA), dim = Color(0xFF57606A),
    dock = Color(0xFFEAEFF2), hexBg = Color(0xFFFFFFFF), hexFg = Color(0xFF24292F),
    hl = Color(0xFFCFE3FF), hlStrong = Color(0xFFA8CEFF), hlFg = Color(0xFF1B1F24),
    palette = KsyPalette(
        comment = Color(0xFF6E7781), key = Color(0xFF0550AE), dash = Color(0xFFCF222E),
        type = Color(0xFF953800), number = Color(0xFF0550AE), string = Color(0xFF0A3069),
        keyword = Color(0xFF8250DF),
    ),
)

val themes = listOf(githubDark, graphite, forest, warmNight, daylight)

fun themeById(id: String): ThemeSpec = themes.firstOrNull { it.id == id } ?: githubDark

fun colorSchemeOf(t: ThemeSpec): ColorScheme =
    if (t.dark) darkColorScheme(primary = t.accent, background = t.bg, surface = t.bg, secondary = t.accent)
    else lightColorScheme(primary = t.accent, background = t.bg, surface = t.bg, secondary = t.accent)
