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
    val BgCanvas = Color(0xFF0B0B0D)
    val BgElevated = Color(0xFF121215)
    val BgSurface = Color(0xFF19191D)
    val BgSurfaceHover = Color(0xFF222227)
    val GlassCard = Color(0xEB121215)
    val GlassDock = Color(0xF5121215)
    val BorderHairline = Color(0x14FFFFFF)
    val BorderStrong = Color(0x29FFFFFF)

    val ActionPrimaryBg = Color(0xFFF4F4F5)
    val ActionPrimaryInk = Color(0xFF0B0B0D)

    val Crimson = Color(0xFFE5484D)
    val CrimsonDim = Color(0x24E5484D)
    val Cyan = Color(0xFF38BDF8)
    val CyanDim = Color(0x1F38BDF8)
    val Mint = Color(0xFF30A46C)
    val MintDim = Color(0x2030A46C)
    val Amber = Color(0xFFE59400)
    val AmberDim = Color(0x20E59400)
    val Emerald = Color(0xFF30A46C)
    val EmeraldDim = Color(0x2030A46C)
    val Sky = Color(0xFF38BDF8)

    val InkPrimary = Color(0xFFF4F4F5)
    val InkSecondary = Color(0xFFA1A1AA)
    val InkMuted = Color(0xFF7A7A85)
}

object LookoutIcons {
    val RecordLens: ImageVector by lazy {
        ImageVector.Builder("RecordLens", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, false, true, 12f, 21f)
                arcTo(9f, 9f, 0f, false, true, 12f, 3f)
                close()
            }
            path(fill = SolidColor(Color.White), pathFillType = PathFillType.NonZero) {
                moveTo(12f, 8.2f)
                arcTo(3.8f, 3.8f, 0f, false, true, 12f, 15.8f)
                arcTo(3.8f, 3.8f, 0f, false, true, 12f, 8.2f)
                close()
            }
        }.build()
    }

    val CodeTerminal: ImageVector by lazy {
        ImageVector.Builder("CodeTerminal", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 5f)
                horizontalLineTo(20f)
                verticalLineTo(19f)
                horizontalLineTo(4f)
                close()
                moveTo(8f, 9.5f)
                lineTo(11f, 12f)
                lineTo(8f, 14.5f)
                moveTo(13f, 14.5f)
                horizontalLineTo(16.5f)
            }
        }.build()
    }

    val Filmstrip: ImageVector by lazy {
        ImageVector.Builder("Filmstrip", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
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
                strokeLineWidth = 1.5f,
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

    val SettingsGear: ImageVector by lazy {
        ImageVector.Builder("SettingsGear", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Center ring
                moveTo(12f, 9f)
                arcTo(3f, 3f, 0f, false, true, 12f, 15f)
                arcTo(3f, 3f, 0f, false, true, 12f, 9f)
                close()
                // Outer gear body
                moveTo(12f, 5.5f)
                arcTo(6.5f, 6.5f, 0f, false, true, 12f, 18.5f)
                arcTo(6.5f, 6.5f, 0f, false, true, 12f, 5.5f)
                close()
                // 8 radial teeth
                moveTo(12f, 2.5f)
                verticalLineTo(5.2f)
                moveTo(12f, 18.8f)
                verticalLineTo(21.5f)
                moveTo(2.5f, 12f)
                horizontalLineTo(5.2f)
                moveTo(18.8f, 12f)
                horizontalLineTo(21.5f)
                moveTo(5.3f, 5.3f)
                lineTo(7.2f, 7.2f)
                moveTo(16.8f, 16.8f)
                lineTo(18.7f, 18.7f)
                moveTo(18.7f, 5.3f)
                lineTo(16.8f, 7.2f)
                moveTo(7.2f, 16.8f)
                lineTo(5.3f, 18.7f)
            }
        }.build()
    }

    val ScreenDisplay: ImageVector by lazy {
        ImageVector.Builder("ScreenDisplay", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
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
                strokeLineWidth = 1.5f,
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
                arcTo(3f, 3f, 0f, false, true, 12f, 16f)
                arcTo(3f, 3f, 0f, false, true, 12f, 10f)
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
                strokeLineWidth = 1.5f,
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
                strokeLineWidth = 1.5f,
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
                strokeLineWidth = 1.5f,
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
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, false, true, 12f, 21f)
                arcTo(9f, 9f, 0f, false, true, 12f, 3f)
                close()
                moveTo(8.5f, 12.2f)
                lineTo(10.8f, 14.5f)
                lineTo(15.8f, 9.5f)
            }
        }.build()
    }

    val Share: ImageVector by lazy {
        ImageVector.Builder("Share", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18f, 2.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 18f, 7.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 18f, 2.5f)
                close()
                moveTo(6f, 9.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 6f, 14.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 6f, 9.5f)
                close()
                moveTo(18f, 16.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 18f, 21.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 18f, 16.5f)
                close()
                moveTo(8.2f, 10.8f)
                lineTo(15.8f, 6.2f)
                moveTo(8.2f, 13.2f)
                lineTo(15.8f, 17.8f)
            }
        }.build()
    }

    val ExpandFull: ImageVector by lazy {
        ImageVector.Builder("ExpandFull", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.5f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 9f)
                verticalLineTo(4f)
                horizontalLineTo(9f)
                moveTo(20f, 9f)
                verticalLineTo(4f)
                horizontalLineTo(15f)
                moveTo(4f, 15f)
                verticalLineTo(20f)
                horizontalLineTo(9f)
                moveTo(20f, 15f)
                verticalLineTo(20f)
                horizontalLineTo(15f)
            }
        }.build()
    }
}
