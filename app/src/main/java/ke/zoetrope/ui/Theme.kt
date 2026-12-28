package ke.zoetrope.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/* 暗房色板(与设计稿一致) */
val FilmBlack = Color(0xFF08080A)
val PanelBlack = Color(0xFF101014)
val Safelight = Color(0xFFFF4B2E)
val Tungsten = Color(0xFFE8A33D)
val Paper = Color(0xFFEDE8DF)
val DimText = Color(0xFF8A8578)
val LineDark = Color(0xFF26262E)
val Line2 = Color(0xFF33333D)
val ChipBg = Color(0xFF1A1A20)
val ToastBg = Color(0xF20C0C10)

/** 元数据字体(设计稿 METADATA:IBM Plex Mono);中文字形缺失时由系统字体兜底 */
val PlexMono = androidx.compose.ui.text.font.FontFamily(
    androidx.compose.ui.text.font.Font(ke.zoetrope.R.font.plex_mono_regular, androidx.compose.ui.text.font.FontWeight.Normal),
    androidx.compose.ui.text.font.Font(ke.zoetrope.R.font.plex_mono_medium, androidx.compose.ui.text.font.FontWeight.Medium),
)

/** 文字形态的符号(加 U+FE0E 变体选择符,避免被渲染成彩色 emoji,与暗房单色风格统一) */
const val HEART = "\u2665\uFE0E"

/** 主题背景:system = 暗房黑,dark = 纯黑(OLED) */
fun ztBg(theme: String?): Color = if (theme == "dark") Color.Black else FilmBlack

/** Material 暗色方案:只为了按压水波纹/系统控件跟暗房色板一致 */
@Composable
fun ZtTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Safelight,
            onPrimary = Color.White,
            background = FilmBlack,
            surface = PanelBlack,
            onSurface = Paper,
            onBackground = Paper,
        ),
        content = content
    )
}

/**
 * 浮层面板(抽屉/底部面板/对话框/印样)的命中拦截:
 * 只要节点带 pointerInput,Compose 命中测试就停在它这层,下层兄弟(看图手势)收不到;
 * 这里刻意不 consume —— 父层消费会让子级滚动在 Final 阶段被判取消,列表就滚不动了。
 */
fun Modifier.blockTouches(): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        while (true) {
            if (awaitPointerEvent().changes.none { it.pressed }) break
        }
    }
}

/**
 * 看图页控制栏用:只吞「按下」,让外层看图手势(requireUnconsumed 的 awaitFirstDown)忽略这次触摸;
 * 不碰后续移动/抬起,按钮的点击判定不受影响。
 */
fun Modifier.swallowDown(onDown: () -> Unit = {}): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false).consume()
        onDown()
        while (true) {
            if (awaitPointerEvent().changes.none { it.pressed }) break
        }
    }
}

/** 圆角裁剪(让按压水波纹跟随圆角) */
fun Modifier.clip8(radius: Int = 8): Modifier = this.clip(RoundedCornerShape(radius.dp))
