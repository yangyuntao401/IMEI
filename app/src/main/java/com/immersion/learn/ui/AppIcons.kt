package com.immersion.learn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 极简线性图标，对齐 immersionlearn.html 中的 stroke 图标风格。 */

@Composable
fun SearchIcon(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF94A3B8),
    strokeWidth: Dp = 1.8.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val stroke = Stroke(
            width = strokeWidth.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        drawCircle(
            color = color,
            radius = 6f * s,
            center = Offset(11f * s, 11f * s),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(15.6f * s, 15.6f * s),
            end = Offset(20f * s, 20f * s),
            strokeWidth = strokeWidth.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun TrashIcon(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFFCBD5E1),
    strokeWidth: Dp = 1.7.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = strokeWidth.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(
                color = color,
                start = Offset(x1 * s, y1 * s),
                end = Offset(x2 * s, y2 * s),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
        }
        line(4f, 7f, 20f, 7f)
        val handle = Path().apply {
            moveTo(9f * s, 7f * s)
            lineTo(9f * s, 4f * s)
            lineTo(15f * s, 4f * s)
            lineTo(15f * s, 7f * s)
        }
        drawPath(handle, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val can = Path().apply {
            moveTo(6.5f * s, 7f * s)
            lineTo(7.4f * s, 19.4f * s)
            lineTo(16.6f * s, 19.4f * s)
            lineTo(17.5f * s, 7f * s)
        }
        drawPath(can, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        line(10f, 11f, 10f, 16f)
        line(14f, 11f, 14f, 16f)
    }
}

@Composable
fun BookIcon(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF4F46E5),
    strokeWidth: Dp = 1.9.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = strokeWidth.toPx()
        val path = Path().apply {
            moveTo(12f * s, 6.6f * s)
            cubicTo(10.2f * s, 5.5f * s, 8.4f * s, 5f * s, 6.4f * s, 5f * s)
            lineTo(3f * s, 5.6f * s)
            lineTo(3f * s, 18.4f * s)
            lineTo(6.4f * s, 17.8f * s)
            cubicTo(8.4f * s, 17.8f * s, 10.2f * s, 18.2f * s, 12f * s, 19.3f * s)
            moveTo(12f * s, 6.6f * s)
            cubicTo(13.8f * s, 5.5f * s, 15.6f * s, 5f * s, 17.6f * s, 5f * s)
            lineTo(21f * s, 5.6f * s)
            lineTo(21f * s, 18.4f * s)
            lineTo(17.6f * s, 17.8f * s)
            cubicTo(15.6f * s, 17.8f * s, 13.8f * s, 18.2f * s, 12f * s, 19.3f * s)
            lineTo(12f * s, 6.6f * s)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun DownloadIcon(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF94A3B8),
    strokeWidth: Dp = 1.9.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = strokeWidth.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(
                color = color,
                start = Offset(x1 * s, y1 * s),
                end = Offset(x2 * s, y2 * s),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
        }
        line(12f, 4f, 12f, 15.5f)
        line(7.8f, 11.5f, 12f, 15.7f)
        line(16.2f, 11.5f, 12f, 15.7f)
        line(4f, 15.5f, 4f, 19f)
        line(4f, 19f, 20f, 19f)
        line(20f, 19f, 20f, 15.5f)
    }
}

@Composable
fun CheckMarkIcon(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    strokeWidth: Dp = 2.4.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = strokeWidth.toPx()
        val path = Path().apply {
            moveTo(5f * s, 13f * s)
            lineTo(9.5f * s, 17.5f * s)
            lineTo(19f * s, 7.5f * s)
        }
        drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun WarningIcon(
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    strokeWidth: Dp = 2.2.dp
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = strokeWidth.toPx()
        val tri = Path().apply {
            moveTo(12f * s, 4f * s)
            lineTo(2.8f * s, 19.4f * s)
            lineTo(21.2f * s, 19.4f * s)
            close()
        }
        drawPath(tri, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(
            color = color,
            start = Offset(12f * s, 9.8f * s),
            end = Offset(12f * s, 14f * s),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawCircle(color = color, radius = 1.2f * s, center = Offset(12f * s, 16.6f * s))
    }
}