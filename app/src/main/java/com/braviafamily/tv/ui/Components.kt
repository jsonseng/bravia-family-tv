package com.braviafamily.tv.ui

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import coil.transform.Transformation
import com.braviafamily.tv.R
import com.braviafamily.tv.data.db.Watch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val Red = Color(0xffff655f)
val Jade = Color(0xff54e0a4)
val Gold = Color(0xffffd057)
val Sky = Color(0xff91cfff)
val White = Color.White
val Soft = Color(0xffd5dce7)
val Ink = Color(0xff0b0f17)
val Paper = Color(0xfff5f7fa)
val Night = Color(0xff070a10)

@Composable fun Label(
    text: String, modifier: Modifier = Modifier, size: Int = 18, color: Color = White,
    lines: Int = 1, bold: Boolean = false, shadow: Boolean = false,
    weight: FontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
    font: FontFamily = FontFamily.Default
) {
    Text(text, modifier, color = color, style = TextStyle(fontSize = size.sp, fontFamily = font,
        fontWeight = weight, fontFeatureSettings = "tnum", lineHeight = (size * 1.28).sp,
        lineBreak = if (lines == 2 && bold) LineBreak.Heading else LineBreak.Simple,
        shadow = if (shadow) Shadow(Color.Black.copy(.62f), Offset(0f, 3f), 10f) else null),
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

enum class Art(val res: Int) {
    Live(R.drawable.hero_live_tv), Opera(R.drawable.hero_chaoshan_opera), Cinema(R.drawable.hero_quark_cinema)
}

private val LocalPhotos = staticCompositionLocalOf<Map<Art, ImageBitmap>> { emptyMap() }

// One copy of each nodpi bitmap shared by backdrop, dock and poster fallbacks (10.55 MiB in ARGB).
@Composable fun WithPhotos(content: @Composable () -> Unit) {
    val resources = LocalContext.current.resources
    val photos by produceState(emptyMap<Art, ImageBitmap>(), resources) {
        value = withContext(Dispatchers.IO) {
            Art.entries.associateWith { ImageBitmap.imageResource(resources, it.res) }
        }
    }
    CompositionLocalProvider(LocalPhotos provides photos, content = content)
}

@Composable fun Photo(art: Art, modifier: Modifier = Modifier, alignment: Alignment = Alignment.Center) {
    LocalPhotos.current[art]?.let {
        Image(it, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = alignment)
    }
}

// Build the diffuse colour field once on Coil's worker thread. A live, full-screen RenderEffect
// on the Sony GPU costs several frame intervals even when only the focus ring has changed.
private object Ambient : Transformation {
    override val cacheKey = "ambient-36-v1"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap {
        var result = input
        while (maxOf(result.width, result.height) > 36) {
            result = Bitmap.createScaledBitmap(result, (result.width / 2).coerceAtLeast(1),
                (result.height / 2).coerceAtLeast(1), true)
        }
        return result
    }
}

@Composable fun RemotePhoto(url: String, modifier: Modifier = Modifier, landscape: Boolean = false,
                            ambient: Boolean = false, failed: () -> Unit = {}) {
    if (url.isBlank()) return
    val context = LocalContext.current
    val request = remember(context, url, landscape, ambient) {
        ImageRequest.Builder(context).data(url)
            .size(if (landscape) 960 else 300, if (landscape) 540 else 450)
            .scale(Scale.FIT).precision(Precision.EXACT).allowHardware(false)
            .apply { if (ambient) transformations(Ambient) }
            .build()
    }
    AsyncImage(request, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        alpha = if (ambient) .52f else 1f, onError = {
            val status = (it.result.throwable as? coil.network.HttpException)?.response?.code
            Log.w("FamilyArt", "Artwork unavailable, status=" + (status ?: "offline or decode failure"))
            failed()
        })
}

// Flatten the three gradients once, rather than redrawing several 1080p translucent layers per frame.
private fun scrim(shade: Color): ImageBitmap {
    val bitmap = ImageBitmap(320, 180)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap),
        androidx.compose.ui.geometry.Size(320f, 180f)) {
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(.58f), .20f to Color.Transparent))
        drawRect(Brush.verticalGradient(.25f to Color.Transparent, .58f to Night.copy(.72f), 1f to Night.copy(.96f)))
        drawRect(Brush.horizontalGradient(0f to Night.copy(.65f), .52f to Color.Transparent))
        drawRect(shade)
    }
    return bitmap
}

@Composable fun Scene(art: Art, url: String = "", ambient: Boolean = false, shade: Color = Color.Transparent) {
    Crossfade(art to url, Modifier.fillMaxSize().background(Night), tween(420), label = "scene") { (base, src) ->
        Box(Modifier.fillMaxSize()) {
            Photo(base)
            RemotePhoto(src, landscape = true, ambient = ambient)
        }
    }
    Image(remember(shade) { scrim(shade) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
}

fun Modifier.glass(shape: Shape = CircleShape, fill: Color = White.copy(.10f)) =
    background(fill, shape).border(1.dp, White.copy(.18f), shape)

@Composable fun Badge(text: String, modifier: Modifier = Modifier, dot: Color? = null, size: Int = 13,
                      background: Color = Ink.copy(.68f), color: Color = White) {
    Row(modifier.glass(fill = background).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
        Label(text, size = size, color = color)
    }
}

@Composable private fun Modifier.selectableSurface(
    initial: Boolean, onFocus: (Boolean) -> Unit, click: () -> Unit
): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(initial) {
        if (initial) {
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    return focusRequester(requester).onFocusChanged { onFocus(it.isFocused) }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = click)
}

@Composable fun GlassControl(
    click: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false, selected: Boolean = false,
    row: Boolean = false, onFocus: (Boolean) -> Unit = {}, content: @Composable (Color) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val zoom by animateFloatAsState(if (!focused) 1f else if (row) 1.03f else 1.05f, label = "control")
    val shape = if (row) RoundedCornerShape(14.dp) else CircleShape
    val fill = if (focused) Paper else White.copy(if (selected) .22f else .10f)
    Box(modifier.graphicsLayer {
        scaleX = zoom
        scaleY = zoom
        this.shape = shape
        shadowElevation = if (focused) 14.dp.toPx() else 0f
    }.glass(shape, fill).clip(shape).selectableSurface(initial, { focused = it; onFocus(it) }, click),
        contentAlignment = Alignment.Center) { content(if (focused) Ink else White) }
}

@Composable fun Chip(text: String, modifier: Modifier = Modifier, initial: Boolean = false,
                     selected: Boolean = false, click: () -> Unit) {
    GlassControl(click, modifier, initial, selected) { ink ->
        Label(text, Modifier.padding(horizontal = 17.dp, vertical = 10.dp), color = ink, bold = ink == Ink)
    }
}

@Composable fun PosterFrame(
    click: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false, radius: Dp = 18.dp,
    zoom: Float = 1.07f, dim: Float = .22f, onFocus: (Boolean) -> Unit = {},
    content: @Composable BoxScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (focused) 1f else 0f,
        spring(dampingRatio = .82f, stiffness = 400f), label = "poster")
    val shape = RoundedCornerShape(radius)
    Box(modifier.zIndex(if (focused) 1f else 0f).graphicsLayer {
        scaleX = 1f + (zoom - 1f) * lift
        scaleY = scaleX
        translationY = -5.dp.toPx() * lift
        this.shape = shape
        shadowElevation = 28.dp.toPx() * lift.coerceAtLeast(0f)
    }.border(if (focused) 2.5.dp else 1.dp, White.copy(if (focused) .94f else .14f), shape)
        .clip(shape).background(Ink)
        .selectableSurface(initial, { focused = it; onFocus(it) }, click)) {
        content()
        Box(Modifier.matchParentSize().background(if (focused)
            Brush.verticalGradient(0f to White.copy(.24f), .28f to Color.Transparent)
        else SolidColor(Color.Black.copy(dim))))
    }
}

val bottomScrim = Brush.verticalGradient(.30f to Color.Transparent, 1f to Color(0xd905070c))

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}
fun Watch.percent() = if (ended) 100 else if (duration > 0) (position * 100 / duration).coerceIn(0,100).toInt() else 0

@Composable fun Progress(fraction: Float, color: Color, height: Dp = 6.dp) {
    Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(White.copy(.25f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}
