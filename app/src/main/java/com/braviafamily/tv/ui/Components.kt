package com.braviafamily.tv.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.SuccessResult
import android.util.LruCache
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import coil.request.ImageRequest
import coil.request.CachePolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import coil.size.Precision
import coil.size.Scale
import com.braviafamily.tv.R
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Art(val res: Int) {
    Live(R.drawable.hero_live_tv), Opera(R.drawable.hero_chaoshan_opera), Cinema(R.drawable.hero_quark_cinema)
}

internal val LocalTiles = staticCompositionLocalOf<Map<Art, ImageBitmap>> { emptyMap() }
private val LocalAtmospheres = staticCompositionLocalOf<Map<Boolean, ImageBitmap>> { emptyMap() }
private val LocalPhotos = staticCompositionLocalOf<Map<Art, ImageBitmap>> { emptyMap() }

@Composable fun WithPhotos(content: @Composable () -> Unit) {
    val resources = LocalContext.current.resources
    // Keep the exact three WebPs alive from the first composition, independent of focus changes.
    val tiles = remember(resources) {
        Art.entries.associateWith { art -> ImageBitmap.imageResource(resources, when (art) {
            Art.Live -> R.drawable.tile_live_tv
            Art.Opera -> R.drawable.tile_chaoshan_opera
            Art.Cinema -> R.drawable.tile_quark_cinema
        }).also { it.prepareToDraw() } }
    }
    val photos by produceState(emptyMap<Art, ImageBitmap>(), resources) {
        value = withContext(Dispatchers.IO) {
            Art.entries.associateWith { art ->
                // The bundled 1280 × 720 nodpi assets are sampled into the same hero slot as stills.
                BitmapFactory.decodeResource(resources, art.res, BitmapFactory.Options().apply {
                    inDensity = 1280
                    inTargetDensity = Slot.Hero.width
                    inScaled = true
                }).asImageBitmap().let { composeBackdrop(it) }
            }
        }
    }
    val atmospheres by produceState(emptyMap<Boolean, ImageBitmap>()) {
        value = withContext(Dispatchers.Default) { listOf(false, true).associateWith(::atmosphere) }
    }
    CompositionLocalProvider(LocalPhotos provides photos, LocalTiles provides tiles,
        LocalAtmospheres provides atmospheres, content = content)
}

// Render the design's elliptical gradients once. A low-resolution thumbnail stays on its card
// instead of becoming a second enlarged title underneath the controls.
private fun DrawScope.ellipse(cx: Float, cy: Float, rx: Float, ry: Float, vararg stops: Pair<Float, Color>) {
    val center = Offset(size.width * cx, size.height * cy)
    val radius = rx * size.width
    scale(1f, ry * size.height / radius, center) {
        drawCircle(Brush.radialGradient(*stops, center = center, radius = radius), radius, center)
    }
}

private fun atmosphere(opera: Boolean): ImageBitmap {
    val target = ImageBitmap(960, 540)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(960f, 540f)) {
        val start = Offset(105f, -105f)
        val end = Offset(855f, 645f)
        if (opera) {
            drawRect(Brush.linearGradient(0f to Color(0xff1a0b0e), .52f to Color(0xff3d1418),
                .80f to Color(0xff5a221c), 1f to Color(0xff16090c), start = start, end = end))
            drawRect(Brush.verticalGradient(0f to Color(0xff0c0608).copy(.22f), .36f to Color(0xff12080a).copy(.14f),
                .76f to Color(0xff06070b).copy(.84f), 1f to Fade))
            ellipse(.18f, .52f, .46f, .38f, 0f to Fade.copy(.54f), .72f to Color.Transparent)
            ellipse(.54f, .18f, .52f, .45f, 0f to Color(0xff7a1a1c).copy(.42f), .74f to Color.Transparent)
            ellipse(.76f, .30f, .42f, .46f, 0f to Color(0xffffba56).copy(.44f),
                .48f to Color(0xffa8342a).copy(.28f), .76f to Color.Transparent)
        } else {
            drawRect(Brush.linearGradient(0f to Color(0xff0b0e1a), .55f to Color(0xff19213c),
                .84f to Color(0xff2b274d), 1f to Color(0xff080a12), start = start, end = end))
            drawRect(Brush.verticalGradient(0f to Color(0xff080a12).copy(.22f), .36f to Color(0xff0a0e1a).copy(.16f),
                .76f to Color(0xff06080e).copy(.86f), 1f to Fade))
            ellipse(.18f, .50f, .44f, .38f, 0f to Fade.copy(.55f), .74f to Color.Transparent)
            ellipse(.72f, .26f, .58f, .48f, 0f to Color(0xff7086e8).copy(.34f),
                .48f to Color(0xff2c3a7a).copy(.22f), .76f to Color.Transparent)
        }
    }
    target.prepareToDraw()
    return target
}

@Composable fun Atmosphere(opera: Boolean) {
    val bitmap = LocalAtmospheres.current[opera]
    if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

enum class Slot(val width: Int, val height: Int) {
    Landscape(560,315), Portrait(320,480), Hero(960,540)
}

private fun photoRequest(context: Context, url: String, slot: Slot) =
    ImageRequest.Builder(context).data(url).size(slot.width, slot.height)
        .apply { if (url.toHttpUrlOrNull()?.driveStill() == true) diskCachePolicy(CachePolicy.DISABLED) }
        .scale(Scale.FIT).precision(Precision.EXACT).allowHardware(false).build()

@Composable fun RemotePhoto(source: String, slot: Slot = Slot.Landscape, onLoaded: () -> Unit = {}) {
    if (source.isBlank()) return
    val context = LocalContext.current
    val urls = remember(source) { source.lines().filter(String::isNotBlank) }
    var index by remember(source) { mutableIntStateOf(0) }
    val url = urls.getOrNull(index) ?: return
    val request = remember(context, url, slot) { photoRequest(context, url, slot) }
    AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { onLoaded() },
        onError = { if (urls.getOrNull(index) == url) index++ })
}

// Precompose the two cinematic gradients in the 960 × 540 design coordinate system.
// Compose never animates two full-screen textures or draws the gradients during a focus lift.
private fun composeBackdrop(source: ImageBitmap): ImageBitmap {
    val width = Slot.Hero.width
    val height = Slot.Hero.height
    val target = ImageBitmap(width, height)
    val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
    val w = (source.width * scale).roundToInt()
    val h = (source.height * scale).roundToInt()
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(width.toFloat(), height.toFloat())) {
        drawImage(source, dstSize = IntSize(w, h), dstOffset = IntOffset((width - w) / 2, (height - h) / 2))
        val deep = Color(0xff06080e)
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(.20f), .24f to Color.Transparent,
            .54f to deep.copy(.32f), .78f to deep.copy(.84f), 1f to Fade))
        drawRect(Brush.radialGradient(listOf(Fade.copy(.54f), Color.Transparent),
            center = Offset(180f, 260f), radius = 360f))
    }
    target.prepareToDraw()
    return target
}

@Composable fun Scene(art: Art, url: String = "", shade: Float = 0f) {
    val context = LocalContext.current
    val fallback = LocalPhotos.current[art]
    val stills = remember { LruCache<String, ImageBitmap>(2) }
    var current by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(fallback, url) {
        if (current == null) current = fallback else delay(140)
        val shot = url.lineSequence().filter(String::isNotBlank).firstNotNullOfOrNull { source ->
            stills.get(source) ?: run {
                val result = context.imageLoader.execute(photoRequest(context, source, Slot.Hero))
                val image = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                    ?: return@firstNotNullOfOrNull null
                withContext(Dispatchers.Default) { composeBackdrop(image.asImageBitmap()) }
                    .also { stills.put(source, it) }
            }
        } ?: fallback
        if (shot != null && shot != current) {
            fade.snapTo(.62f)
            current = shot
        }
        if (fade.value < 1f) fade.animateTo(1f, tween(165))
    }
    Canvas(Modifier.fillMaxSize().background(CanvasDeep)) {
        current?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            alpha = fade.value * (1f - shade)) }
    }
}

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}

fun Watch.percent() = if (ended) 100 else if (duration > 0) (position * 100 / duration).coerceIn(0,100).toInt() else 0

internal fun Watch.progressLabel(): String {
    val percent = percent()
    return if (percent == 0) clock(position) else "$percent%"
}

internal fun Watch.resumeLabel() = "上次看到 ${progressLabel()}"

fun episodeLabel(file: Entry) = MediaFilenameParser.parse(file.name).episode.ifBlank {
    listOf("上集","中集","下集").firstOrNull { it in file.name } ?: OperaTitleCleaner.title(file.name)
}

fun Show.subtitle(): String = listOfNotNull(
    if (episodes.size > 1) "共 ${episodes.size} 集" else null,
    (recent?.duration ?: resume.duration).takeIf { it > 0 }?.let(::clock),
    tags.take(2).joinToString(" · ").ifBlank { null }
).joinToString("   ·   ")
