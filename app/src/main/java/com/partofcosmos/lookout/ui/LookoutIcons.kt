package com.partofcosmos.lookout.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object LookoutPalette {
    val BgCanvas = Color(0xFF0A0A0E)
    val BgElevated = Color(0xFF13131A)
    val BgSurface = Color(0xFF1A1A23)
    val BgSurfaceHover = Color(0xFF232330)
    val BorderHairline = Color(0xFF282836)
    val BorderStrong = Color(0xFF3A3A4D)

    val Crimson = Color(0xFFEC3750)
    val CrimsonDim = Color(0xFF3A151D)
    val Amber = Color(0xFFFF8C37)
    val AmberDim = Color(0xFF332012)
    val Emerald = Color(0xFF22C55E)
    val EmeraldDim = Color(0xFF112A1C)
    val Sky = Color(0xFF38BDF8)

    val InkPrimary = Color(0xFFF5F5F8)
    val InkSecondary = Color(0xFFA0A0B2)
    val InkMuted = Color(0xFF6B6B7D)
}

object LookoutIcons {
    val RecordLens: ImageVector by lazy {
        ImageVector.Builder("RecordLens", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
                close()
            }
            path(fill = SolidColor(Color.White), pathFillType = PathFillType.NonZero) {
                moveTo(12f, 8.2f)
                arcTo(3.8f, 3.8f, 0f, true, true, 11.99f, 8.2f)
                close()
            }
        }.build()
    }

    val Filmstrip: ImageVector by lazy {
        ImageVector.Builder("Filmstrip", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 5f)
                horizontalLineTo(20f)
                verticalLineTo(19f)
                horizontalLineTo(4f)
                close()
                moveTo(8f, 5f)
                verticalLineTo(19f)
                moveTo(16f, 5f)
                verticalLineTo(19f)
                moveTo(4f, 9.5f)
                horizontalLineTo(8f)
                moveTo(4f, 14.5f)
                horizontalLineTo(8f)
                moveTo(16f, 9.5f)
                horizontalLineTo(20f)
                moveTo(16f, 14.5f)
                horizontalLineTo(20f)
            }
        }.build()
    }

    val PlugConnect: ImageVector by lazy {
        ImageVector.Builder("PlugConnect", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 22f)
                verticalLineTo(17f)
                moveTo(9f, 7f)
                verticalLineTo(3f)
                moveTo(15f, 7f)
                verticalLineTo(3f)
                moveTo(7f, 7f)
                horizontalLineTo(17f)
                verticalLineTo(11f)
                arcTo(5f, 5f, 0f, false, true, 7f, 11f)
                close()
            }
        }.build()
    }

    val ScreenDisplay: ImageVector by lazy {
        ImageVector.Builder("ScreenDisplay", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 5f)
                horizontalLineTo(21f)
                verticalLineTo(16f)
                horizontalLineTo(3f)
                close()
                moveTo(8f, 20f)
                horizontalLineTo(16f)
                moveTo(12f, 16f)
                verticalLineTo(20f)
            }
        }.build()
    }

    val CameraLens: ImageVector by lazy {
        ImageVector.Builder("CameraLens", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                horizontalLineTo(7.5f)
                lineTo(9.2f, 4.5f)
                horizontalLineTo(14.8f)
                lineTo(16.5f, 7f)
                horizontalLineTo(20f)
                verticalLineTo(19f)
                horizontalLineTo(4f)
                close()
                moveTo(12f, 10f)
                arcTo(3f, 3f, 0f, true, true, 11.99f, 10f)
                close()
            }
        }.build()
    }

    val Bolt: ImageVector by lazy {
        ImageVector.Builder("Bolt", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(13.2f, 2.5f)
                lineTo(5f, 13.5f)
                horizontalLineTo(11.3f)
                lineTo(10.3f, 21.5f)
                lineTo(19f, 10.5f)
                horizontalLineTo(12.6f)
                close()
            }
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder("Pause", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(6f, 5f)
                horizontalLineTo(10f)
                verticalLineTo(19f)
                horizontalLineTo(6f)
                close()
                moveTo(14f, 5f)
                horizontalLineTo(18f)
                verticalLineTo(19f)
                horizontalLineTo(14f)
                close()
            }
        }.build()
    }

    val Play: ImageVector by lazy {
        ImageVector.Builder("Play", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(7f, 5f)
                lineTo(19f, 12f)
                lineTo(7f, 19f)
                close()
            }
        }.build()
    }

    val StopSquare: ImageVector by lazy {
        ImageVector.Builder("StopSquare", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(6f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(18f)
                horizontalLineTo(6f)
                close()
            }
        }.build()
    }

    val Copy: ImageVector by lazy {
        ImageVector.Builder("Copy", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 9f)
                horizontalLineTo(19f)
                verticalLineTo(19f)
                horizontalLineTo(9f)
                close()
                moveTo(5f, 15f)
                horizontalLineTo(4f)
                verticalLineTo(4f)
                horizontalLineTo(15f)
                verticalLineTo(5f)
            }
        }.build()
    }

    val Refresh: ImageVector by lazy {
        ImageVector.Builder("Refresh", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(20f, 12f)
                arcTo(8f, 8f, 0f, true, true, 17.6f, 6.3f)
                moveTo(20f, 4f)
                verticalLineTo(9f)
                horizontalLineTo(15f)
            }
        }.build()
    }

    val ExternalLink: ImageVector by lazy {
        ImageVector.Builder("ExternalLink", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(14f, 4f)
                horizontalLineTo(20f)
                verticalLineTo(10f)
                moveTo(10f, 14f)
                lineTo(20f, 4f)
                moveTo(18f, 14f)
                verticalLineTo(19f)
                horizontalLineTo(5f)
                verticalLineTo(6f)
                horizontalLineTo(10f)
            }
        }.build()
    }

    val CheckCircle: ImageVector by lazy {
        ImageVector.Builder("CheckCircle", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
                close()
                moveTo(8.5f, 12.2f)
                lineTo(10.8f, 14.5f)
                lineTo(15.8f, 9.5f)
            }
        }.build()
    }
}
