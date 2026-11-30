package com.shenjj.edu.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shenjj.edu.R
import com.shenjj.edu.ui.theme.Ink
import com.shenjj.edu.ui.theme.Ok
import com.shenjj.edu.ui.theme.OnDarkMuted
import com.shenjj.edu.ui.theme.ScatterVeilTint
import com.shenjj.edu.ui.theme.Spark
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/* ============================================================
   打散字幕遮罩 —— 实时对话里双击 AI 字幕后的全屏选词层。

   一句话被拆成一个个单词漂浮在毛玻璃上（每个词带随机小幅倾斜），
   点一个词 = 收单词，连续拖过几个词 = 收习语。每次选择只提交一次收录，
   提交后遮罩**不关**（可以接着挑下一个词），返回键 / 侧边划入 / 关闭按钮才退出。
   ============================================================ */

/**
 * 一个漂浮的 token。
 *
 * 倾斜、字号与浮动相位都以**文本内容**做种子：这样选中态变化、外层重组
 * 都不会让单词在屏幕上乱跳（用下标做种子就会，因为同一句里换行位置一变下标就变）。
 */
data class ScatterToken(
    val text: String,
    /** 静态倾斜角，度 */
    val tilt: Float,
    val sizeSp: Float,
    /** 垂直浮幅，dp */
    val floatAmp: Float,
    /** 摆动相位偏移 0..1，让每个词不在同一拍上 */
    val phase: Float,
)

/**
 * 把一句字幕拆成可漂浮的 token，保留原句顺序（下标即顺序，拖选拼短语靠它）。
 *
 * 按 [TOKEN_REGEX] 切字母词：标点与不含字母的碎片天然丢掉，连字符与撇号算词内字符
 * （`carry-on`、`don't` 是一个词，不该拆成两半），带重音的字母算字母（`café` 不是 `caf`）。
 * 字幕里偶尔混进的中文按分隔符处理，不会漂到屏幕上。
 */
fun splitCaptionTokens(text: String): List<ScatterToken> =
    TOKEN_REGEX
        .findAll(text)
        .map { it.value }
        .map { word ->
            val random = Random(word.lowercase().hashCode())
            ScatterToken(
                text = word,
                tilt = -MAX_TILT_DEG + random.nextFloat() * 2 * MAX_TILT_DEG,
                sizeSp = 15f + random.nextInt(6) * 1.1f,
                floatAmp = 1.5f + random.nextInt(3),
                phase = random.nextFloat(),
            )
        }
        .toList()

/**
 * 全屏毛玻璃选词层。
 *
 * 一次手势里要同时判定三件事，所以只挂**一个** pointerInput，避免多个检测器互抢事件：
 * - 划过 ≥2 个词 → 收为短语；
 * - 只碰着一个词（不论是否移动）→ 收为该单词；
 * - 起点贴着左右边缘且横向划过一定距离 → 关闭遮罩。
 *
 * @param tokens [splitCaptionTokens] 的结果，调用方需先剥掉 `[[en|zh|word]]` 内联标记
 * @param hazeState 毛玻璃采样源，调用方给通话页内容加 [dev.chrisbanes.haze.hazeSource]
 * @param savedTerms 已收录词条（小写），命中的词渲染为「已收录」绿
 * @param pendingTerms 正在生成释义的词条（小写），命中的词半透明并带省略号
 * @param onPick 选定的词条；已收录的词由调用方的服务判重，这里不拦点击
 * @param onDismiss 关闭遮罩
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordScatterOverlay(
    tokens: List<ScatterToken>,
    hazeState: HazeState,
    savedTerms: Set<String>,
    pendingTerms: Set<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    /**
     * 词块在遮罩内坐标系（px）的矩形。用普通 map 而非 snapshot state：
     * 只有手势协程读它、不参与渲染；做成可观察状态的话每次布局都会重启
     * pointerInput，把手上的拖拽打断。
     */
    val bounds = remember { mutableMapOf<Int, Rect>() }
    /** 本次拖拽划过的 token 下标，按划过顺序 */
    val dragged = remember { mutableStateListOf<Int>() }
    var veilOrigin by remember { mutableStateOf(Offset.Zero) }

    // 全层共用一条无限动画：逐词只在 graphicsLayer lambda 里取相位差值，
    // 一屏十几个词也不会堆出十几个 transition，更不会因为动画每帧重组子树
    val sway = rememberSwayProgress()

    val currentPick by rememberUpdatedState(onPick)
    val currentDismiss by rememberUpdatedState(onDismiss)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { veilOrigin = it.positionInRoot() }
            // 毛玻璃：采样身后的字幕，再叠暗色 tint 让白字读得清（原型 blur(18px) + 暗底）
            .hazeEffect(state = hazeState) {
                blurRadius = VEIL_BLUR
                backgroundColor = Ink
                tints = listOf(HazeTint(ScatterVeilTint))
            }
            // key 用 tokens 本身而不是 size：两句词数相同但内容不同时也必须重启，
            // 否则这段闭包会一直拿着上一句的词，选中后收录的是上一句的单词
            .pointerInput(tokens) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = down.position
                    val edgeStart = EDGE_START_DP.toPx()
                    val fromEdge = start.x < edgeStart || start.x > size.width - edgeStart
                    hitTest(bounds, start, tokens.size)?.let { dragged += it }

                    var swipeToClose = false
                    val swipeClose = SWIPE_CLOSE_DP.toPx()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val pos = change.position
                        hitTest(bounds, pos, tokens.size)?.let { index ->
                            if (index !in dragged) dragged += index
                        }
                        val dx = pos.x - start.x
                        // 侧边划入：横向位移远大于纵向，才认定是「退出」而不是斜着选词
                        if (fromEdge && abs(dx) > swipeClose && abs(dx) > abs(pos.y - start.y)) {
                            swipeToClose = true
                        }
                        change.consume()
                    }

                    val picked = dragged.toList()
                    dragged.clear()
                    when {
                        swipeToClose -> currentDismiss()
                        picked.isEmpty() -> Unit // 只划过空白：什么也不做，别误收录
                        picked.size >= 2 -> currentPick(phraseOf(picked, tokens))
                        else -> currentPick(tokens[picked[0]].text)
                    }
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ScatterTopBar(
                hint = if (dragged.size >= 2) {
                    "松手收成习语：" + phraseOf(dragged.toList(), tokens)
                } else {
                    "点一个词收进单词本 · 连续拖过几个词收成习语"
                },
                onDismiss = currentDismiss,
            )

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            ) {
                tokens.forEachIndexed { index, token ->
                    val normalized = token.text.lowercase()
                    ScatterWord(
                        token = token,
                        sway = sway,
                        saved = normalized in savedTerms,
                        pending = normalized in pendingTerms,
                        selected = index in dragged,
                        modifier = Modifier.onGloballyPositioned { coords ->
                            val inVeil = coords.positionInRoot() - veilOrigin
                            bounds[index] = Rect(
                                left = inVeil.x,
                                top = inVeil.y,
                                right = inVeil.x + coords.size.width,
                                bottom = inVeil.y + coords.size.height,
                            )
                        },
                    )
                }
            }

            Text(
                text = "选完不关，可继续挑 · 返回键或从侧边划入退出",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = Color.White.copy(alpha = 0.42f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 26.dp),
            )
        }
    }
}

/**
 * 命中检测：返回指针所在的 token 下标，没有则 null。
 *
 * 只认 [tokenCount] 以内的下标：换一句字幕重新打开遮罩时，旧句子留下的矩形可能还在
 * map 里（新句子词更少），按下标去取 tokens 会直接越界崩溃。
 */
private fun hitTest(bounds: Map<Int, Rect>, position: Offset, tokenCount: Int): Int? =
    bounds.entries
        .filter { it.key < tokenCount }
        .firstOrNull { it.value.contains(position) }
        ?.key

/**
 * 把划过的下标拼成短语。
 *
 * 只取**原句里最长的一段连续** token：斜着划过两个相隔很远的词时，
 * 拼出 "café noon" 这种原文中根本不存在的短语会污染单词本，
 * 不如只收其中最连贯的一段。结果转小写，与服务的归一化口径一致。
 */
private fun phraseOf(indices: List<Int>, tokens: List<ScatterToken>): String {
    val sorted = indices.distinct().sorted()
    var bestStart = 0
    var bestLength = 1
    var runStart = 0
    var runLength = 1
    for (i in 1 until sorted.size) {
        if (sorted[i] == sorted[i - 1] + 1) {
            runLength++
        } else {
            runStart = i
            runLength = 1
        }
        if (runLength > bestLength) {
            bestLength = runLength
            bestStart = runStart
        }
    }
    return (0 until bestLength)
        .map { tokens[sorted[bestStart + it]].text }
        .joinToString(" ")
        .lowercase()
}

/** 顶栏：操作说明 + 右上角轻量关闭 */
@Composable
private fun ScatterTopBar(hint: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 22.dp, end = 16.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
            color = OnDarkMuted,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.14f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_x),
                contentDescription = "关闭",
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 单个漂浮的单词块 */
@Composable
private fun ScatterWord(
    token: ScatterToken,
    sway: State<Float>,
    saved: Boolean,
    pending: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val amplitudePx = with(LocalDensity.current) { token.floatAmp.dp.toPx() }
    Box(
        modifier = modifier
            .padding(horizontal = 3.dp, vertical = 8.dp)
            // 位移与旋转都在 lambda 里读动画值：动画帧只重绘，不重组这棵子树
            .graphicsLayer {
                val t = (sway.value + token.phase) % 1f
                translationY = cos(t * TAU) * amplitudePx
                rotationZ = token.tilt + sin(t * TAU) * amplitudePx * ROTATE_FACTOR
            }
            .then(
                if (selected) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Spark.copy(alpha = 0.26f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                } else {
                    Modifier
                },
            ),
    ) {
        Text(
            text = if (pending) "${token.text}…" else token.text,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = token.sizeSp.sp,
                fontWeight = if (saved) FontWeight.SemiBold else FontWeight.Bold,
                letterSpacing = (-0.3).sp,
            ),
            color = when {
                saved -> Ok
                pending -> Color.White.copy(alpha = 0.45f)
                selected -> Color.White
                else -> Color.White.copy(alpha = 0.92f)
            },
        )
    }
}

/** 共享的摆动进度 0..1（[ScatterWord] 各自加 phase 错开） */
@Composable
private fun rememberSwayProgress(): State<Float> {
    val transition = rememberInfiniteTransition(label = "scatter-sway")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        // 一整圈约 4.2 秒，慢到不会看晕，又足以让人觉得词是"浮"着的
        animationSpec = infiniteRepeatable(tween(SWAY_PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "scatter-sway-progress",
    )
}

/*
 * 拉丁字母的显式码位区间：Basic Latin + Latin-1 附加 + 拉丁扩展 A（é、ü、ł 都在内）。
 *
 * 不用 `\p{IsLatin}` / `\p{Script=Latin}`：JVM 上确实能解析（实测 café 能整词切出），
 * 但 Android 的 java.util.regex 由 ICU 提供，属性名写法不保证一致，写错就是运行期
 * PatternSyntaxException —— 打散字幕是通话页上的浮层，崩在这里等于整屏不可用。
 * 汉字不在区间内，所以字幕里混进的中文天然按分隔符处理。
 *
 * 撇号与连字符**并进同一个字符类**（不是与字母类串联）：串联的话正则变成
 * 「字母+撇号+右引号+减号」的四字符序列，整句会被逐字母切碎。
 */
private const val LATIN_RANGES =
    "A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF\u0100-\u017F"

private val TOKEN_REGEX = Regex("[$LATIN_RANGES][$LATIN_RANGES'\u2019-]*")

private const val MAX_TILT_DEG = 7f
private const val SWAY_PERIOD_MS = 4200

/** 浮幅换算成旋转的系数：倾斜角也跟着轻微摆动，不是整块刚性平移 */
private const val ROTATE_FACTOR = 0.6f
private const val TAU = 6.2831855f

/** 毛玻璃模糊半径，比页签栏的 20dp 更重一档（原型 blur(18px) 铺满全屏） */
private val VEIL_BLUR = 24.dp

/** 侧滑关闭：起点距左右边缘的判定范围 / 需要划过的横向距离 */
private val EDGE_START_DP = 24.dp
private val SWIPE_CLOSE_DP = 70.dp
