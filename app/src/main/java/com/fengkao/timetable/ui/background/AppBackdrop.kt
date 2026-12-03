package com.fengkao.timetable.ui.background

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import kotlin.math.max
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.R
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.IsDark
import com.fengkao.timetable.ui.theme.appBackground
import com.fengkao.timetable.ui.theme.appBackgroundColor

/**
 * 沉浸式水彩背景。图铺满，内容盖在上面。
 *
 * 浅色 → bg_home（日景）  深色 → bg_home_dark（暮色版）
 * 两张都是 1080×2340，ContentScale.Crop 居中裁切，不同屏幕比例不会变形。
 *
 * 相对外部给的原始版本，这里改了三处（不改就编译不过或行为不对）：
 * 1. `appBackground()` 的返回类型是 `Brush`，没有 `copy(alpha)`；
 *    遮罩色改用同源的 `appBackgroundColor()`（Color），语义不变，仍不做硬编码。
 * 2. `darkTheme` 的默认值改成 `IsDark` 而不是 `isSystemInDarkTheme()`：
 *    本 App 的主题有「跟随系统 / 浅色 / 深色」三档，用系统值会导致
 *    App 内强制深色时背景仍是日景、而文字已是近白。
 * 3. `WeekLabel` 保留自带的 statusBarsPadding()，因此调用方所在页面**不能**
 *    再套一层 statusBarsPadding，否则顶部会多出一次内边距。
 */
/**
 * 把水彩底图 + 顶部遮罩画在调用方的 Modifier 上。
 *
 * 早期版本用 Compose 的 Box + Image 分层实现，但在服务页这种嵌套容器里
 * 图片只铺到了顶部一条（实测红色染色验证过），改用 drawWithContent 直接
 * 绑定在页面根容器上，尺寸必然与页面一致，不再依赖子项测量。
 */
@Composable
fun Modifier.appBackdrop(scrim: BackdropScrim = BackdropScrim.None): Modifier {
    val dark = IsDark
    val painter = painterResource(id = if (dark) R.drawable.bg_home_dark else R.drawable.bg_home)
    val baseColor = appBackgroundColor()
    // 深色图本身已经压过一遍，遮罩系数减半，免得顶部糊成一片。
    val k = if (dark) 0.55f else 1f
    return this
        .background(baseColor) // 首帧兜底：图还没解码完也不会闪白/闪黑
        .drawWithContent {
            val iw = painter.intrinsicSize.width
            val ih = painter.intrinsicSize.height
            if (iw > 0f && ih > 0f) {
                // 等比铺满再居中裁切，效果等同 ContentScale.Crop
                val scale = max(size.width / iw, size.height / ih)
                val w = iw * scale
                val h = ih * scale
                translate(left = (size.width - w) / 2f, top = (size.height - h) / 2f) {
                    with(painter) { draw(Size(w, h)) }
                }
            }
            if (scrim != BackdropScrim.None) {
                // 遮罩色取自页面底色本身：浅色叠出白雾、深色叠出压暗，同一段代码两种主题都成立。
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to baseColor.copy(alpha = scrim.top * k),
                        0.34f to Color.Transparent,
                        0.72f to Color.Transparent,
                        1f to baseColor.copy(alpha = scrim.bottom * k),
                    )
                )
            }
            drawContent()
        }
}

/**
 * 遮罩强度，按页面顶部文字的实际高度选。数值是叠在画面上的 alpha，
 * 调太猛水彩会糊成一片。
 */
@Immutable
enum class BackdropScrim(val top: Float, val bottom: Float) {
    /** 裸图，不放任何文字时用 */
    None(0f, 0f),

    /** 课表页：顶部只有 14sp 的「第 N 周」，一点点就够 */
    WeekHeader(0.38f, 0f),

    /** 服务页：34sp 大标题，下方紧跟内容，两头都带一点 */
    LargeTitle(0.30f, 0.22f),
}

/** 课表页顶部的「第 N 周」14sp。自带 statusBarsPadding()，外层不要再套。 */
@Composable
fun WeekLabel(
    weekIndex: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "第 $weekIndex 周",
        color = InkDark,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

/**
 * 服务页 34sp 大标题。可能压在明暗交界处，给一层同色系柔光投影兜底：
 * 浅色下是白晕、深色下是黑晕，跟着 token 走，不用为两套主题各写一次。
 */
@Composable
fun ServiceTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val halo = appBackgroundColor().copy(alpha = 0.45f)

    Text(
        text = text,
        color = InkDark,
        fontSize = 34.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
        style = TextStyle(
            shadow = Shadow(
                color = halo,
                offset = with(density) { Offset(0f, 1.dp.toPx()) },
                blurRadius = with(density) { 8.dp.toPx() },
            )
        ),
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
    )
}
