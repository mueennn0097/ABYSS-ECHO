package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom geometric Abyss eclipse emblem (singularity core + open orbital horizon ring + mote).
 * Replaces generic sparkle/star icons across all AI entry points so Abyss has its own distinct mark.
 */
object AbyssLogo {

    val Filled: ImageVector by lazy {
        ImageVector.Builder(
            name = "AbyssLogoFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Solid singularity core
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 7.6f)
                arcTo(4.4f, 4.4f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 16.4f)
                arcTo(4.4f, 4.4f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 7.6f)
                close()
            }
            // Inner gravitational lensing crescent hugging the lower-left horizon
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.80f, 17.54f)
                arcTo(6.4f, 6.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.81f, 5.98f)
            }
            // Outer open eclipse ring (310° sweep leaving upper-right opening)
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.50f, 9.72f)
                arcTo(8.8f, 8.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 15.72f, 4.02f)
            }
            // Orbiting horizon mote seated inside the ring break
            path(fill = SolidColor(Color.Black)) {
                moveTo(18.60f, 4.45f)
                arcTo(1.65f, 1.65f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.60f, 7.75f)
                arcTo(1.65f, 1.65f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.60f, 4.45f)
                close()
            }
        }.build()
    }

    val Outlined: ImageVector by lazy {
        ImageVector.Builder(
            name = "AbyssLogoOutlined",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Hollow event-horizon core ring
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 7.8f)
                arcTo(4.2f, 4.2f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 16.2f)
                arcTo(4.2f, 4.2f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 7.8f)
                close()
            }
            // Outer open orbital ring
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.50f, 9.72f)
                arcTo(8.8f, 8.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 15.72f, 4.02f)
            }
            // Orbiting horizon mote
            path(fill = SolidColor(Color.Black)) {
                moveTo(18.60f, 4.65f)
                arcTo(1.45f, 1.45f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.60f, 7.55f)
                arcTo(1.45f, 1.45f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.60f, 4.65f)
                close()
            }
        }.build()
    }
}
