package dev.adblocker.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Liquid-glass design tokens. */
object Palette {
    val Night = Color(0xFF05070F)
    val Deep = Color(0xFF0B1030)
    val Teal = Color(0xFF2DD4BF)
    val Cyan = Color(0xFF38BDF8)
    val Blue = Color(0xFF3B82F6)
    val Green = Color(0xFF4ADE80)
    val Red = Color(0xFFFF6B81)
    val Amber = Color(0xFFFBBF24)
    val Text = Color.White
    val TextSecondary = Color.White.copy(alpha = 0.70f)
    val TextTertiary = Color.White.copy(alpha = 0.45f)
}

object Type {
    val largeTitle = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Palette.Text, letterSpacing = (-0.6).sp)
    val title = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Palette.Text, letterSpacing = (-0.2).sp)
    val headline = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Palette.Text)
    val body = TextStyle(fontSize = 15.sp, color = Palette.Text)
    val secondary = TextStyle(fontSize = 14.sp, color = Palette.TextSecondary, lineHeight = 19.sp)
    val caption = TextStyle(fontSize = 12.sp, color = Palette.TextTertiary, letterSpacing = 0.2.sp)
    val section = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary, letterSpacing = 0.8.sp)
}

/**
 * Translucent glass surface: tinted gradient fill, specular highlight along the
 * top edge, and a light rim that is brighter where "light" hits it.
 */
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(28.dp),
    tint: Color = Color.White,
    strength: Float = 1f,
): Modifier = this
    .clip(shape)
    .background(
        Brush.linearGradient(
            listOf(tint.copy(alpha = (0.17f * strength).coerceAtMost(1f)), tint.copy(alpha = (0.05f * strength).coerceAtMost(1f))),
        ),
    )
    .drawBehind {
        drawRect(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.16f * strength.coerceAtMost(1.5f)),
                0.42f to Color.Transparent,
                endY = size.height,
            ),
        )
    }
    .border(
        1.dp,
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.24f)),
        ),
        shape,
    )

/** Press feedback that squishes like liquid instead of a ripple. */
@Composable
fun Modifier.liquidClick(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.95f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 500f),
        label = "press",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/** Slowly drifting colour fields behind everything; brighter while protection is on. */
@Composable
fun LiquidBackground(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "bg")
    val phase by transition.animateFloat(
        0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(26_000, easing = LinearEasing)),
        label = "phase",
    )
    val energy by animateFloatAsState(if (active) 1f else 0.6f, tween(1200), label = "energy")
    val lead by animateColorAsState(if (active) Palette.Teal else Palette.Blue, tween(1200), label = "lead")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Palette.Night, Palette.Deep, Palette.Night)))
        val w = size.width
        val h = size.height
        fun blob(color: Color, x: Float, y: Float, r: Float, alpha: Float = 0.55f) {
            val c = Offset(x, y)
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = alpha * energy), Color.Transparent), center = c, radius = r),
                radius = r,
                center = c,
            )
        }
        blob(lead, w * (0.15f + 0.12f * sin(phase)), h * (0.16f + 0.05f * cos(phase)), w * 0.85f)
        blob(Palette.Blue, w * (0.92f + 0.08f * cos(phase)), h * (0.40f + 0.07f * sin(phase)), w * 0.75f, 0.40f)
        blob(Palette.Green, w * (0.20f + 0.14f * cos(phase)), h * (0.82f + 0.05f * sin(phase)), w * 0.65f, 0.22f)
        blob(Palette.Cyan, w * (0.75f + 0.10f * sin(phase)), h * (0.98f + 0.03f * cos(phase)), w * 0.6f, 0.35f)
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    padding: Int = 20,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().glass(tint = tint).padding(padding.dp), content = content)
}

@Composable
fun GlassButton(
    text: String,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    icon: Int? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .glass(RoundedCornerShape(18.dp), tint = accent ?: Color.White, strength = if (accent != null) 2.2f else 1f)
            .liquidClick(enabled, onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, tint = Palette.Text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Type.headline.copy(fontSize = 15.sp))
    }
}

@Composable
fun GlassSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val x by animateDpAsState(if (checked) 24.dp else 3.dp, spring(dampingRatio = 0.55f, stiffness = 500f), label = "thumb")
    val track by animateColorAsState(
        if (checked) Palette.Teal.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.14f),
        tween(250),
        label = "track",
    )
    Box(
        Modifier
            .size(52.dp, 30.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .liquidClick { onCheckedChange(!checked) },
    ) {
        Box(
            Modifier
                .offset(x = x, y = 3.dp)
                .size(24.dp)
                .shadow(6.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    leadingIcon: Int? = null,
) {
    val style = TextStyle(
        color = Palette.Text,
        fontSize = 15.sp,
        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        minLines = minLines,
        textStyle = style,
        cursorBrush = SolidColor(Palette.Teal),
        decorationBox = { inner ->
            Row(
                Modifier.glass(RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leadingIcon != null) {
                    Icon(painterResource(leadingIcon), null, tint = Palette.TextTertiary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = style.copy(color = Palette.TextTertiary))
                    inner()
                }
            }
        },
    )
}

@Composable
fun GlassChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = Type.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (selected) Palette.Text else Palette.TextSecondary),
        modifier = Modifier
            .glass(CircleShape, tint = if (selected) Palette.Teal else Color.White, strength = if (selected) 2f else 0.8f)
            .liquidClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
        Text(title, style = Type.largeTitle)
        if (subtitle != null) Text(subtitle, style = Type.secondary, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(text.uppercase(), style = Type.section, modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp))
}

/** A settings-style row inside a glass card. */
@Composable
fun GlassRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.liquidClick(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = Type.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Type.secondary.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 2.dp))
        }
        trailing?.invoke()
    }
}

@Composable
fun Hairline() {
    Box(Modifier.padding(vertical = 2.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
}
