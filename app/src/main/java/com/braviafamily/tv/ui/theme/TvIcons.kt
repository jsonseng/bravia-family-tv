package com.braviafamily.tv.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import kotlin.math.*

enum class Symbol {
    TV, Opera, Cinema, Gear, Refresh, Search, Play, Pause, Left, Right, Folder, Star, Check,
    Audio, Captions, Quality, Speed, Forward, Rewind, Wifi, Close, Clock, Grid, Info, Person
}

@Composable fun Glyph(
    icon: Symbol, size: Dp, modifier: Modifier = Modifier,
    tint: Color = TextPrimary, description: String? = null
) {
    Canvas(modifier.size(size).semantics { if (description != null) contentDescription = description }) {
        scale(this.size.width / 32f, pivot = Offset.Zero) { drawSymbol(icon, tint) }
    }
}

private fun DrawScope.drawSymbol(icon: Symbol, ink: Color) {
    val pen = Stroke(width = 2.25f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(x: Float, y: Float, u: Float, v: Float, width: Float = pen.width) =
        drawLine(ink, Offset(x, y), Offset(u, v), width, StrokeCap.Round)
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Boolean = false) =
        drawRoundRect(ink, Offset(x, y), Size(w, h), CornerRadius(r), style = if (fill) Fill else pen)
    fun circle(x: Float, y: Float, radius: Float) = drawCircle(ink, radius, Offset(x, y))
    fun shape(fill: Boolean = false, create: Path.() -> Unit) =
        drawPath(Path().apply(create), ink, style = if (fill) Fill else pen)
    fun wave(x: Float, y: Float, r: Float, start: Float, sweep: Float) =
        drawArc(ink, start, sweep, false, Offset(x - r, y - r), Size(r * 2, r * 2), style = pen)
    fun triangle(x: Float, y: Float, w: Float, h: Float) {
        shape(true) {
            moveTo(x, y - h)
            quadraticTo(x, y - h - 1.5f, x + 2, y - h)
            lineTo(x + w, y - 1)
            quadraticTo(x + w + 1.5f, y, x + w, y + 1)
            lineTo(x + 2, y + h)
            quadraticTo(x, y + h + 1.5f, x, y + h - .5f)
            close()
        }
    }
    when (icon) {
        Symbol.TV -> {
            box(2f, 5.5f, 28f, 18.5f, 3.6f)
            line(10f, 28f, 22f, 28f)
            circle(16f, 19f, 1.45f)
            wave(16f, 19f, 5f, 225f, 90f)
            wave(16f, 19f, 9f, 225f, 90f)
        }
        Symbol.Opera -> {
            // Lacquer fan, with an open scalloped edge and crossed ivory ribs.
            shape(true) {
                moveTo(1f, 12.4f)
                cubicTo(7f, 1.4f, 25f, 1.4f, 31f, 12.4f)
                lineTo(24.8f, 18.2f)
                cubicTo(20f, 13f, 12f, 13f, 7.2f, 18.2f)
                close()
            }
            for (angle in -2..2) {
                val a = angle * .40f
                line(16f - 3 * sin(a), 25f + 3 * cos(a), 16f + 15 * sin(a), 25f - 15 * cos(a), 1.45f)
            }
            circle(16f, 25f, 1.7f)
        }
        Symbol.Cinema -> {
            shape {
                moveTo(18f, 6f)
                lineTo(6f, 6f)
                quadraticTo(2f, 6f, 2f, 10f)
                lineTo(2f, 22f)
                quadraticTo(2f, 26f, 6f, 26f)
                lineTo(24f, 26f)
                quadraticTo(28f, 26f, 28f, 22f)
                lineTo(28f, 15f)
            }
            triangle(11f, 16.3f, 8.6f, 5f)
            shape(true) {
                moveTo(25f, 1f)
                quadraticTo(26f, 7f, 32f, 8f)
                quadraticTo(26f, 9f, 25f, 15f)
                quadraticTo(24f, 9f, 18f, 8f)
                quadraticTo(24f, 7f, 25f, 1f)
            }
        }
        Symbol.Gear -> {
            shape {
                for (i in 0 until 32) {
                    val r = if ((i + 1) % 4 <= 1) 14f else 10.8f
                    val a = (i + .5f) * PI.toFloat() / 16
                    val x = 16f + r * cos(a)
                    val y = 16f + r * sin(a)
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawCircle(ink, 4.7f, Offset(16f,16f), style = pen)
        }
        Symbol.Refresh -> {
            wave(16f, 16f, 11f, -12f, 310f)
            line(26.6f, 13.7f, 27f, 6f)
            line(26.6f, 13.7f, 20f, 11f)
        }
        Symbol.Search -> {
            drawCircle(ink, 9.5f, Offset(13f,13f), style = pen)
            line(20f, 20f, 28f, 28f, 3f)
        }
        Symbol.Play -> triangle(7f, 16f, 19f, 11f)
        Symbol.Speed -> {
            wave(16f, 17f, 13f, 139f, 262f)
            for (degrees in 180..360 step 45) {
                val angle = degrees * PI.toFloat() / 180
                val x = cos(angle)
                val y = sin(angle)
                line(16 + 8 * x, 17 + 8 * y, 16 + 10 * x, 17 + 10 * y, 1.8f)
            }
            circle(16f, 20f, 2.5f)
            line(16f, 20f, 23f, 11f)
        }
        Symbol.Pause -> { box(7f, 5f, 6f, 22f, 1.7f, true); box(19f, 5f, 6f, 22f, 1.7f, true) }
        Symbol.Left, Symbol.Right -> {
            val s = if (icon == Symbol.Right) 1 else -1
            line(16f - 5 * s, 6f, 16f + 5 * s, 16f, 3f)
            line(16f - 5 * s, 26f, 16f + 5 * s, 16f, 3f)
        }
        Symbol.Folder -> shape(true) {
            moveTo(2f, 9f)
            quadraticTo(2f, 5f, 6f, 5f)
            lineTo(12f, 5f); lineTo(16f, 9f); lineTo(27f, 9f)
            quadraticTo(30f, 9f, 30f, 12f)
            lineTo(30f, 23f)
            quadraticTo(30f, 27f, 26f, 27f)
            lineTo(6f, 27f)
            quadraticTo(2f, 27f, 2f, 23f)
            close()
        }
        Symbol.Star -> shape(true) {
            for (i in 0..9) {
                val r = if (i % 2 == 0) 15f else 7f
                val a = i * PI.toFloat() / 5
                if (i == 0) moveTo(16f, 1f) else lineTo(16f + sin(a)*r, 16f - cos(a)*r)
            }
            close()
        }
        Symbol.Check -> { line(4f,16f,12f,24f,3.2f); line(12f,24f,28f,7f,3.2f) }
        Symbol.Audio -> listOf(3,8,13,5,10,4).forEachIndexed { i, h ->
            line(3.5f + i*5, 16f-h, 3.5f + i*5, 16f+h, 2.7f)
        }
        Symbol.Captions -> {
            box(2f,5f,28f,22f,4f)
            line(7f,16f,10f,16f); line(15f,16f,25f,16f); line(7f,21f,18f,21f); line(23f,21f,25f,21f)
        }
        Symbol.Quality -> {
            box(2f,5f,28f,22f,4f)
            line(7f,12f,7f,20f); line(13f,12f,13f,20f); line(7f,16f,13f,16f)
            shape { moveTo(19f,12f); lineTo(19f,20f); cubicTo(27f,21f,27f,11f,19f,12f); close() }
        }
        Symbol.Forward, Symbol.Rewind -> rotate(if (icon == Symbol.Rewind) 180f else 0f, Offset(16f,16f)) {
            triangle(3f, 16f, 13f, 9f); triangle(16f, 16f, 13f, 9f)
        }
        Symbol.Wifi -> {
            for (r in listOf(7f, 12f, 17f)) wave(16f, 25f, r, 220f, 100f)
            circle(16f, 25f, 2f)
        }
        Symbol.Close -> { line(7f,7f,25f,25f); line(7f,25f,25f,7f) }
        Symbol.Clock, Symbol.Info -> {
            drawCircle(ink, 13f, Offset(16f,16f), style = pen)
            if (icon == Symbol.Clock) { line(16f,8f,16f,16f); line(16f,16f,21f,19f) }
            else { circle(16f,10f,1.6f); line(16f,15f,16f,23f,3f) }
        }
        Symbol.Grid -> for (x in listOf(3f,18f)) for (y in listOf(3f,18f)) box(x,y,11f,11f,3f,true)
        Symbol.Person -> {
            circle(16f,10f,6f)
            shape(true) { moveTo(4f,27f); cubicTo(4f,14f,28f,14f,28f,27f); close() }
        }
    }
}
