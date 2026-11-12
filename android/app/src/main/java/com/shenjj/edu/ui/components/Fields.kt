package com.shenjj.edu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shenjj.edu.R
import com.shenjj.edu.ui.theme.AppSurface
import com.shenjj.edu.ui.theme.Ink
import com.shenjj.edu.ui.theme.Line
import com.shenjj.edu.ui.theme.Muted
import com.shenjj.edu.ui.theme.Radii

/* ============================================================
   输入框 —— 对应原型 .field：白底 + 1px 描边 + 16px 圆角，
   :focus 时描边转墨色并带 4px 柔光环
   ============================================================ */

/** 聚焦时的柔光环颜色：原型 box-shadow rgba(17,19,24,.05) */
private val FocusHalo = Color(0x0D111318)

/**
 * 文本输入框。
 * @param width 固定宽度（原型设置页里昵称 150dp、年龄 90dp），null 时占满
 * @param align 文字对齐（设置页行内输入用 End）
 * @param numeric 数字键盘（手机号、验证码、年龄）
 * @param bordered 是否画描边。行内编辑场景（如学习档案的昵称）设为 false，
 *   只保留文字与下划线，避免与相邻控件的描边框互相打架。
 * @param underline 是否在底部画一条细线（无描边时的行内输入提示）
 * @param onFocusChanged 焦点变化回调（步进器靠它判断何时收敛非法输入）
 */
@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    width: Dp? = null,
    align: TextAlign = TextAlign.Start,
    numeric: Boolean = false,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    compact: Boolean = false,
    bordered: Boolean = true,
    underline: Boolean = false,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    LaunchedEffect(focused) { onFocusChanged(focused) }
    val shape = RoundedCornerShape(Radii.Field)

    val style: TextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = if (compact) 15.sp else 16.sp,
        fontWeight = FontWeight.Normal,
        textAlign = align,
        color = Ink,
    )

    val padding = if (compact) {
        Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
    } else {
        Modifier.padding(horizontal = 16.dp, vertical = 15.dp)
    }

    // 宽度只在这里决定一次：调用方 modifier（可能是 weight / 固定宽）+ 可选 width。
    // 之前内部再套一层 Column 且无条件 fillMaxWidth，与调用方的 weight 抢同一份空间，
    // 结果标签被压成 0 宽竖排、步进器溢出盖住标签。
    Box(
        modifier = modifier.then(if (width != null) Modifier.width(width) else Modifier),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (bordered) AppSurface else Color.Transparent, shape)
                .then(
                    if (!bordered) Modifier
                    else Modifier.border(
                        width = if (focused) 1.5.dp else 1.dp,
                        color = if (focused) Ink else Line,
                        shape = shape,
                    )
                )
                .then(padding),
            enabled = enabled,
            singleLine = singleLine,
            textStyle = style,
            cursorBrush = SolidColor(Ink),
            interactionSource = interaction,
            keyboardOptions = if (numeric) {
                KeyboardOptions(keyboardType = KeyboardType.Number)
            } else {
                KeyboardOptions.Default
            },
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            style = style.copy(color = Muted),
                        )
                    }
                    inner()
                }
            },
        )
        if (underline) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (focused) Ink else Line),
            )
        }
    }
}

/**
 * 行内输入：左侧标签 + 右侧固定宽度的输入框。
 * 对应原型 `.item` 里嵌 `.field`（`.lbl{flex:1}` + `.field{width:150px}`）。
 *
 * 布局要点：标签用 weight 吃掉剩余空间，输入框**固定宽度**。
 * 两者都用 weight 会互相挤压，标签会被压成一列竖排字。
 * 标签固定 maxLines = 1，杜绝竖排。
 *
 * @param width 输入区固定宽度（原型 .field 为 150px）
 * @param bordered 是否画描边（false = 无外框，文字直接落在卡片底上）
 * @param underline 是否在底部画一条细线（无描边时的行内输入提示）
 */
@Composable
fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 150.dp,
    numeric: Boolean = false,
    placeholder: String = "",
    bordered: Boolean = true,
    underline: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = Ink,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f),
        )
        TextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.width(width),
            width = width,
            align = TextAlign.End,
            numeric = numeric,
            placeholder = placeholder,
            compact = true,
            bordered = bordered,
            underline = underline,
        )
    }
}

/**
 * 数字步进器：左侧标签 + 右侧「－ 数字 ＋」。
 *
 * 用于年龄这类小范围数值：既能直接键入，也能点 ± 微调，
 * 视觉上比裸输入框更像一个「数字组件」，也不会和外框输入框打架。
 *
 * @param min/max 取值边界，超出时自动收敛；输入非法时在失焦后回落到最近合法值
 */
@Composable
fun StepperField(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    min: Int = 6,
    max: Int = 99,
    step: Int = 1,
) {
    // 内部保留一份可编辑文本，允许「先清空再重输」这类中间态
    var text by remember { mutableStateOf(value.toString()) }
    // 文本是否处于「用户正在输入」的临时态（此时不被外部 value 覆盖）
    var editing by remember { mutableStateOf(false) }

    // 外部值变化（点 ± 或上层重置）时同步显示文本
    LaunchedEffect(value) {
        if (!editing) text = value.toString()
    }

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = Ink,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f),
        )
        // 步进器组：宽度固定（34 + 44 + 34 + 2*10），不参与 weight 分配，
        // 避免把左侧标签挤成竖排。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StepperButton(
                iconRes = R.drawable.ic_minus,
                enabled = value > min,
                onClick = {
                    val next = (value - step).coerceIn(min, max)
                    editing = false
                    text = next.toString()
                    onValueChange(next)
                },
            )
            TextField(
                value = text,
                onValueChange = { input ->
                    val digits = input.filter(Char::isDigit).take(3)
                    editing = true
                    text = digits
                    digits.toIntOrNull()?.let { onValueChange(it.coerceIn(min, max)) }
                },
                width = 44.dp,
                align = TextAlign.Center,
                numeric = true,
                bordered = false,
                compact = true,
                onFocusChanged = { focused ->
                    // 失焦时收敛：空输入或越界都回落到合法值，避免出现空白年龄
                    if (!focused) {
                        val parsed = text.toIntOrNull()
                        val settled = (parsed ?: value).coerceIn(min, max)
                        editing = false
                        if (parsed != settled) onValueChange(settled)
                        text = settled.toString()
                    }
                },
            )
            StepperButton(
                iconRes = R.drawable.ic_plus,
                enabled = value < max,
                onClick = {
                    val next = (value + step).coerceIn(min, max)
                    editing = false
                    text = next.toString()
                    onValueChange(next)
                },
            )
        }
    }
}

/** 步进器的圆形加减按钮：白底 + 1dp 描边 + 按压缩放 */
@Composable
private fun StepperButton(
    iconRes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(34.dp)
            .graphicsLayer {
                val s = if (pressed) 0.92f else 1f
                scaleX = s
                scaleY = s
            }
            .background(AppSurface, CircleShape)
            .border(1.dp, if (enabled) Line else Line.copy(alpha = 0.6f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (enabled) Ink else Muted.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
}
