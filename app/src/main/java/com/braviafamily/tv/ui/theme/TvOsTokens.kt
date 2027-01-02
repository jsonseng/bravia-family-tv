package com.braviafamily.tv.ui.theme

import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.tv.material3.Text

val CanvasBlack = Color.Black
val CanvasDeep = Color(0xff080a0f)
val Fade = Color(0xff05070b)
val CardSurfaceRest = Color(0xff151821)
val TextPrimary = Color(0xfff5f5f7)
val TextSecondary = TextPrimary.copy(.74f)
val TextTertiary = TextPrimary.copy(.50f)
val FocusPillSurface = TextPrimary
val FocusInk = Color(0xff111318)
val ActiveTabFill = Color.White.copy(.20f)
val PillBarGlassFill = Color(0xff1c1f26).copy(.72f)
val Television = Color(0xffff453a)
val OperaGreen = Color(0xff30d158)
val CinemaGold = Color(0xffffd60a)
val KeyColors = listOf(Television, OperaGreen, CinemaGold, Color(0xff409cff))

enum class BadgeTone(val fill: Color, val edge: Color, val ink: Color, val dot: Color?) {
    Frequent(Color(0xff231907).copy(.86f), CinemaGold.copy(.48f), Color(0xfffff3cc), CinemaGold),
    Fresh(Color(0xff0a1f14).copy(.84f), OperaGreen.copy(.50f), Color(0xffebfdf0), OperaGreen),
    Unseen(Color(0xff0e131d).copy(.78f), Color.White.copy(.24f), TextPrimary.copy(.94f), Color(0xff64d2ff).copy(.88f)),
    NewEpisode(Color(0xff0d192b).copy(.82f), Color(0xff409cff).copy(.46f), Color(0xffe5f2ff), Color(0xff409cff)),
    Info(CanvasDeep.copy(.66f), Color.White.copy(.16f), TextPrimary, null)
}

val DockGlassFill = Brush.verticalGradient(listOf(Color.White.copy(.16f), Color.White.copy(.07f)))
val DockEdge = Brush.verticalGradient(listOf(Color.White.copy(.34f), Color.White.copy(.08f)))
val CardEdge = Brush.verticalGradient(listOf(Color.White.copy(.56f), Color.White.copy(.14f)))
val FocusSpring = spring<Float>(dampingRatio = .78f, stiffness = 360f)

enum class Lift(val zoom: Float, val offset: Dp, val depth: Float, val shadow: Dp) {
    Dock(1.09f, 4.dp, 10f, 26.dp), Card(1.05f, 3.dp, 10f, 22.dp),
    Folder(1.06f, 4.dp, 10f, 24.dp), Wide(1.02f, 0.dp, 8f, 18.dp),
    Pill(1.04f, 0.dp, 8f, 10.dp), Gear(1.12f, 0.dp, 8f, 14.dp)
}

enum class Type(val spSize: Int, val weight: FontWeight, val spacing: Float = 0f, val height: Float = 1.25f) {
    Hero(42, FontWeight.Bold, -.7f, 1.1f),
    Page(28, FontWeight.SemiBold, -.3f),
    Section(20, FontWeight.SemiBold, -.2f),
    Card(17, FontWeight.Medium), Body(16, FontWeight.Normal, height = 1.45f),
    Meta(14, FontWeight.Normal), Badge(12, FontWeight.SemiBold)
}

@Composable fun Label(
    text: String, modifier: Modifier = Modifier, type: Type = Type.Card, size: Int = type.spSize,
    color: Color = if (type == Type.Meta || type == Type.Body) TextSecondary else TextPrimary,
    lines: Int = 1, weight: FontWeight = type.weight, mono: Boolean = false,
    align: TextAlign = TextAlign.Start, fontSp: Float = size.toFloat(), spacing: Float = type.spacing,
    shadow: Shadow? = if (type == Type.Hero) Shadow(Color.Black.copy(.45f), Offset(0f, 4f), 16f) else null
) {
    Text(text, modifier, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontSize = fontSp.sp, fontWeight = weight, textAlign = align,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
            fontFeatureSettings = "tnum", letterSpacing = spacing.sp,
            lineHeight = (fontSp * type.height).sp,
            lineBreak = if (type == Type.Hero) LineBreak.Heading else LineBreak.Simple,
            shadow = shadow))
}
