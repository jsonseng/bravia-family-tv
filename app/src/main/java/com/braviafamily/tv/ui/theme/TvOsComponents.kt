package com.braviafamily.tv.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.*

fun Modifier.glass(shape: Shape = CircleShape, fill: Color = PillBarGlassFill) =
    background(fill, shape).border(.75.dp, Color.White.copy(.16f), shape)

fun Modifier.tray(shape: Shape = RoundedCornerShape(28.dp)) =
    background(Color(0xff10131c).copy(.32f), shape).background(DockGlassFill, shape).border(.75.dp, DockEdge, shape)

// Top-edge reflection only. Never leave a visible outline around an image or a circular control.
fun Modifier.topLight(radius: Dp, weight: Dp, alpha: Float) = drawWithCache {
    val line = weight.toPx()
    val glow = Brush.verticalGradient(listOf(Color.White.copy(alpha), Color.Transparent), endY = size.height * .36f)
    val corner = CornerRadius((radius.toPx() - line / 2).coerceAtLeast(0f))
    onDrawWithContent {
        drawContent()
        drawRoundRect(glow, Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
            corner, style = Stroke(line))
    }
}

// Build a small 2D falloff once per geometry. Moving focus only changes the opacity of this
// texture and the transform of the surface. No hardware elevation mesh or live blur pass.
private data class ShadowKey(val width: Int, val height: Int, val radius: Int, val spread: Int)
private val shadows = android.util.LruCache<ShadowKey, ImageBitmap>(20)

private fun shadowTexture(key: ShadowKey): ImageBitmap {
    shadows.get(key)?.let { return it }
    val (w, h, r, spread) = key
    val bitmap = android.graphics.Bitmap.createBitmap(w + spread * 2, h + spread * 2,
        android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    for (step in 15 downTo 0) {
        val blur = spread * step / 15f
        val inset = spread - blur
        paint.alpha = 2 + (15 - step) * 2
        canvas.drawRoundRect(inset, inset, w + spread + blur, h + spread + blur, r + blur, r + blur, paint)
    }
    return bitmap.asImageBitmap().also { shadows.put(key, it) }
}

fun Modifier.softShadow(radius: Dp, reach: Dp, intensity: () -> Float = { 1f }) = drawWithCache {
    val spread = reach.roundToPx()
    val key = ShadowKey((size.width.toInt() / 4).coerceAtLeast(1), (size.height.toInt() / 4).coerceAtLeast(1),
        radius.roundToPx() / 4, (spread / 4).coerceAtLeast(1))
    val origin = IntOffset(-spread, -spread / 2)
    val bounds = IntSize(size.width.toInt() + 2 * spread, size.height.toInt() + 2 * spread)
    onDrawBehind {
        val alpha = intensity().coerceIn(0f, 1f)
        if (alpha > 0f) drawImage(shadowTexture(key), dstOffset = origin, dstSize = bounds, alpha = alpha)
    }
}

@Composable fun Dot(color: Color, size: Dp = 7.dp) {
    Box(Modifier.size(size).background(color, CircleShape))
}

@Composable fun Badge(text: String, modifier: Modifier = Modifier, icon: Symbol? = null, dot: Color? = null) {
    Row(modifier.glass(fill = CanvasDeep.copy(.66f)).padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Glyph(icon, 13.dp)
        if (dot != null) Dot(dot, 6.dp)
        Label(text, type = Type.Badge)
    }
}

@Composable fun StatusBadge(text: String, tone: BadgeTone, modifier: Modifier = Modifier, leading: Boolean = true) {
    val shape = RoundedCornerShape(6.dp)
    Row(modifier.height(20.dp).background(tone.fill, shape).border(.75.dp, tone.edge, shape)
        .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (leading) tone.dot?.let { Dot(it, 5.dp) }
        Label(text, type = Type.Badge, size = 11, color = tone.ink)
    }
}

@Composable fun Progress(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(Color.White.copy(.26f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(TextPrimary))
    }
}

@Composable private fun Modifier.focusSurface(
    initial: Boolean, lift: Lift, radius: Dp, active: Boolean, focus: (Boolean) -> Unit, click: () -> Unit
): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(initial) {
        if (initial) {
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    val value by animateFloatAsState(if (active) 1f else 0f, FocusSpring, label = "lift")
    return zIndex(if (active) lift.depth else 0f).graphicsLayer {
        scaleX = 1f + (lift.zoom - 1f) * value
        scaleY = scaleX
        translationY = -lift.offset.toPx() * value
    }.softShadow(radius, lift.shadow) { value }.focusRequester(requester).onFocusChanged { focus(it.isFocused) }
        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = click)
}

@Composable fun TvOsCard(
    click: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false,
    lift: Lift = Lift.Card, radius: Dp = 16.dp, focus: (Boolean) -> Unit = {},
    content: @Composable BoxScope.() -> Unit
) {
    var active by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(radius)
    val edge = when {
        active && lift == Lift.Dock -> Modifier.border(1.dp, CardEdge, shape)
        active && lift != Lift.Wide -> Modifier.topLight(radius, 1.dp, .52f)
        else -> Modifier
    }
    Box(modifier.focusSurface(initial, lift, radius, active, { active = it; focus(it) }, click)
        .then(edge).clip(shape).background(CardSurfaceRest).drawWithCache {
            val sheen = if (active && lift != Lift.Wide) Brush.linearGradient(
                0f to Color.White.copy(.22f), .42f to Color.White.copy(.04f), .62f to Color.Transparent,
                end = Offset(size.width * .36f, size.height)) else null
            onDrawWithContent {
                drawContent()
                if (sheen != null) drawRect(sheen)
            }
        }, content = content)
}

// The directional focus search may otherwise choose a tab diagonally above a short row.
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.rowEdges(index: Int, count: Int, columns: Int = count) = focusProperties {
    if (index % columns == 0) left = FocusRequester.Cancel
    if (index == count - 1 || (index + 1) % columns == 0) right = FocusRequester.Cancel
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun TitledCard(
    title: String, click: () -> Unit, modifier: Modifier = Modifier, meta: String = "",
    initial: Boolean = false, portrait: Boolean = false, radius: Dp = if (portrait) 14.dp else 16.dp,
    lift: Lift = Lift.Card, imageHeight: Dp? = null,
    focus: () -> Unit = {}, content: @Composable BoxScope.() -> Unit
) {
    var active by remember { mutableStateOf(false) }
    val move by animateFloatAsState(if (active) 1f else 0f, FocusSpring, label = "caption")
    val caption = remember { BringIntoViewRequester() }
    if (active) LaunchedEffect(Unit) {
        withFrameNanos { }
        caption.bringIntoView()
    }
    Column(modifier.bringIntoViewRequester(caption).zIndex(if (active) 10f else 0f)) {
        val picture = if (imageHeight != null) Modifier.height(imageHeight) else Modifier.aspectRatio(if (portrait) 2f/3 else 16f/9)
        TvOsCard(click, Modifier.fillMaxWidth().then(picture),
            initial, lift, radius,
            { active = it; if (it) focus() }, content)
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).graphicsLayer { translationY = 3.dp.toPx() * move }) {
            Label(title, size = 15, color = TextPrimary.copy(if (active) 1f else .92f), weight = FontWeight.SemiBold)
            if (meta.isNotBlank()) Label(meta, Modifier.padding(top = 2.dp), type = Type.Meta, size = 12,
                color = TextPrimary.copy(if (active) .74f else .54f))
        }
    }
}

@Composable fun Control(
    click: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false,
    selected: Boolean = false, row: Boolean = false, segment: Boolean = false,
    lift: Lift = if (row) Lift.Wide else Lift.Pill, rest: Color = Color.White.copy(if (row) .075f else .15f),
    focus: (Boolean) -> Unit = {}, content: @Composable (Color, Boolean) -> Unit
) {
    var active by remember { mutableStateOf(false) }
    val shape = if (row) RoundedCornerShape(13.dp) else CircleShape
    val fill = when {
        active -> FocusPillSurface
        selected -> ActiveTabFill
        segment -> Color.Transparent
        else -> rest
    }
    Box(modifier.focusSurface(initial, lift, if (row) 13.dp else 20.dp, active, {
        active = it
        focus(it)
    }, click).background(fill, shape).clip(shape),
        contentAlignment = Alignment.Center) {
        content(if (active) FocusInk else if (segment && !selected) TextPrimary.copy(.68f) else TextPrimary, active)
    }
}

@Composable fun Pill(
    text: String, modifier: Modifier = Modifier, icon: Symbol? = null, initial: Boolean = false,
    selected: Boolean = false, segment: Boolean = false, compact: Boolean = false, dot: Color? = null, click: () -> Unit
) {
    Control(click, modifier, initial, selected, segment = segment) { ink, active ->
        Row(Modifier.padding(horizontal = if (segment) 14.dp else 18.dp, vertical = if (compact) 0.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (dot != null) Dot(dot, 5.dp)
            if (icon != null) Glyph(icon, 17.dp, tint = ink)
            Label(text, size = if (compact) 14 else 16, color = ink, weight = when {
                active -> FontWeight.Bold
                selected -> FontWeight.SemiBold
                else -> FontWeight.Medium
            })
        }
    }
}
