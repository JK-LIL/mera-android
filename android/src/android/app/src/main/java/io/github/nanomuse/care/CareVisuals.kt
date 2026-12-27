package io.github.nanomuse.care

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nanomuse.ui.home.MuseTones
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The visual vocabulary of the care HUD: Mera's pearl white, soft lilac and warm gold, with a
 * light and a dark variant chosen from the chat palette. The HUD stays readable over both the
 * light and dark pet backdrops; no Material surface is required.
 */
internal data class CarePalette(
    val dark: Boolean,
    val ink: Color,
    val inkSoft: Color,
    val inkMuted: Color,
    val lavender: Color,
    val lavenderDeep: Color,
    val lavenderSoft: Color,
    val lilacInk: Color,
    val gold: Color,
    val goldDeep: Color,
    val goldInk: Color,
    val goldSoft: Color,
    val goldStart: Color,
    val goldEnd: Color,
    val goldButtonInk: Color,
    val rose: Color,
    val roseSoft: Color,
    val peach: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerInk: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glassEdge: Color,
    val glassLight: Color,
    val panelTop: Color,
    val panelBottom: Color,
    val panelEdge: Color,
    val surface: Color,
    val surfaceSoft: Color,
    val surfaceLift: Color,
    val hairline: Color,
    val scrim: Color,
    val onLavender: Color,
)

private val lightCarePalette = CarePalette(
    dark = false,
    ink = Color(0xFF352C47),
    inkSoft = Color(0xFF5F5576),
    inkMuted = Color(0xFF8A7F9E),
    lavender = Color(0xFFB4A0E3),
    lavenderDeep = Color(0xFF7B64B8),
    lavenderSoft = Color(0xFFF0E9FB),
    lilacInk = Color(0xFF5B4889),
    gold = Color(0xFFE5C27C),
    goldDeep = Color(0xFFB68B3E),
    goldInk = Color(0xFF8A6323),
    goldSoft = Color(0xFFFBF1D9),
    goldStart = Color(0xFFF5E0AC),
    goldEnd = Color(0xFFE5BE77),
    goldButtonInk = Color(0xFF49330F),
    rose = Color(0xFFE7A0B5),
    roseSoft = Color(0xFFFBEAF0),
    peach = Color(0xFFF4C5A7),
    danger = Color(0xFFC05768),
    dangerSoft = Color(0xFFFBE6EA),
    dangerInk = Color(0xFF8E3547),
    glassTop = Color(0xEFFFFCF9),
    glassBottom = Color(0xDEF7F0FC),
    glassEdge = Color(0xB3FFFFFF),
    glassLight = Color(0xF2FFFFFF),
    panelTop = Color(0xFBFFFCF8),
    panelBottom = Color(0xF8F8F2FD),
    panelEdge = Color(0xD9E7DBF4),
    surface = Color(0xFFFFFCFA),
    surfaceSoft = Color(0xFFF6F0FA),
    surfaceLift = Color(0xFFFFFFFF),
    hairline = Color(0xFFEDE4F4),
    scrim = Color(0x3D1B1430),
    onLavender = Color(0xFFFFFFFF),
)

private val darkCarePalette = CarePalette(
    dark = true,
    ink = Color(0xFFF7F2FF),
    inkSoft = Color(0xFFD8CCEA),
    inkMuted = Color(0xFFA99EBC),
    lavender = Color(0xFFA995DC),
    lavenderDeep = Color(0xFFCDBBFF),
    lavenderSoft = Color(0xFF3B3154),
    lilacInk = Color(0xFFE1D3FF),
    gold = Color(0xFFE5C27C),
    goldDeep = Color(0xFFF0D59A),
    goldInk = Color(0xFFF0D396),
    goldSoft = Color(0xFF433726),
    goldStart = Color(0xFFF0D18F),
    goldEnd = Color(0xFFD7AE69),
    goldButtonInk = Color(0xFF2E2112),
    rose = Color(0xFFEBA8BF),
    roseSoft = Color(0xFF422C3A),
    peach = Color(0xFFE9B697),
    danger = Color(0xFFF29BAE),
    dangerSoft = Color(0xFF462A34),
    dangerInk = Color(0xFFFFC4D0),
    glassTop = Color(0xED2B243B),
    glassBottom = Color(0xE4211C30),
    glassEdge = Color(0x33FFFFFF),
    glassLight = Color(0x40FFFFFF),
    panelTop = Color(0xFA2C263D),
    panelBottom = Color(0xF7211C2F),
    panelEdge = Color(0x66FFFFFF),
    surface = Color(0xFF292236),
    surfaceSoft = Color(0xFF342C46),
    surfaceLift = Color(0xFF3B324F),
    hairline = Color(0xFF3D3555),
    scrim = Color(0x8008050E),
    onLavender = Color(0xFF21182F),
)

internal fun carePaletteFor(dark: Boolean): CarePalette =
    if (dark) darkCarePalette else lightCarePalette

@Composable
internal fun rememberCarePalette(): CarePalette {
    val dark = MuseTones.isDark
    return remember(dark) { carePaletteFor(dark) }
}

/** The tint family of one drink: halo behind its art, a soft card wash and an accent line. */
internal data class DrinkSplash(
    val haloCenter: Color,
    val haloEdge: Color,
    val cardTop: Color,
    val cardBottom: Color,
    val border: Color,
    val accent: Color,
)

internal fun drinkSplash(drink: Drink, dark: Boolean): DrinkSplash {
    fun light(halo: Long, edge: Long, top: Long, bottom: Long, border: Long, accent: Long) = DrinkSplash(
        haloCenter = Color(halo),
        haloEdge = Color(edge),
        cardTop = Color(top),
        cardBottom = Color(bottom),
        border = Color(border),
        accent = Color(accent),
    )
    fun night(halo: Long, edge: Long, top: Long, bottom: Long, border: Long, accent: Long) = DrinkSplash(
        haloCenter = Color(halo),
        haloEdge = Color(edge),
        cardTop = Color(top),
        cardBottom = Color(bottom),
        border = Color(border),
        accent = Color(accent),
    )
    return if (dark) {
        when (drink) {
            Drink.ORANGE -> night(0xFF5C4132, 0xFF35261F, 0xFF3D2F2B, 0xFF2C2536, 0xFF8E644C, 0xFFF1B17B)
            Drink.BOBA -> night(0xFF5A4937, 0xFF342920, 0xFF3A302A, 0xFF2B2433, 0xFF8A7058, 0xFFE3BE91)
            Drink.BERRY -> night(0xFF593E51, 0xFF372436, 0xFF3A2838, 0xFF2B2234, 0xFF915F7D, 0xFFF2ABC4)
            Drink.MATCHA -> night(0xFF3D523B, 0xFF253328, 0xFF2F3D31, 0xFF242C2F, 0xFF657C5E, 0xFFB9D7A0)
        }
    } else {
        when (drink) {
            Drink.ORANGE -> light(0xFFFFFCF7, 0xFFFFD2AD, 0xFFFFF5EA, 0xFFFFFBF7, 0xFFE9B78B, 0xFFCD7A3D)
            Drink.BOBA -> light(0xFFFFFCF6, 0xFFE8CCAB, 0xFFFBF2E5, 0xFFFFFBF7, 0xFFD8B48D, 0xFFAD7D4D)
            Drink.BERRY -> light(0xFFFFF8FB, 0xFFF4C3D8, 0xFFFDF0F5, 0xFFFFFBFC, 0xFFE2A8C0, 0xFFCB6F94)
            Drink.MATCHA -> light(0xFFFBFEF5, 0xFFC6DDB0, 0xFFF2F8E9, 0xFFFCFEFA, 0xFFAFCB94, 0xFF78945E)
        }
    }
}

/** A translucent glass card in the selected theme. */
internal fun Modifier.careGlass(
    palette: CarePalette,
    shape: Shape,
    strong: Boolean = false,
    elevation: Dp = 6.dp,
): Modifier {
    val fill = if (strong) {
        Brush.verticalGradient(listOf(palette.panelTop, palette.panelBottom))
    } else {
        Brush.verticalGradient(listOf(palette.glassTop, palette.glassBottom))
    }
    val edge = if (strong) palette.panelEdge else palette.glassEdge
    return shadow(elevation = elevation, shape = shape, clip = false)
        .clip(shape)
        .background(fill, shape)
        .border(1.dp, Brush.verticalGradient(listOf(palette.glassLight, edge)), shape)
}

internal fun careTextStyle(
    size: TextUnit,
    weight: FontWeight = FontWeight.Normal,
    lineHeight: TextUnit = TextUnit.Unspecified,
    color: Color,
    align: TextAlign? = null,
): TextStyle = TextStyle(
    color = color,
    fontFamily = FontFamily.Default,
    fontSize = size,
    fontWeight = weight,
    lineHeight = lineHeight,
    textAlign = align ?: TextAlign.Unspecified,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    ),
)

/** The icon set drawn in-house so the HUD needs no icon dependency. */
internal enum class CareGlyph {
    TASKS,
    SHOP,
    BAG,
    HEART,
    SPARKLE,
    CHECK,
    CLOSE,
    BANG,
    CUP,
    HANGER,
    BOWL,
}

@Composable
internal fun CareGlyphIcon(
    glyph: CareGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    Canvas(modifier) {
        drawCareGlyph(glyph, tint, filled)
    }
}

private fun DrawScope.drawCareGlyph(glyph: CareGlyph, tint: Color, filled: Boolean) {
    val unit = size.minDimension / 24f
    if (unit <= 0f) return
    translate((size.width - 24f * unit) / 2f, (size.height - 24f * unit) / 2f) {
        scale(scaleX = unit, scaleY = unit, pivot = Offset.Zero) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (glyph) {
                CareGlyph.TASKS -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(5.4f, 4.6f),
                        size = Size(13.2f, 16f),
                        cornerRadius = CornerRadius(3.1f),
                        style = stroke,
                    )
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(9f, 2.4f),
                        size = Size(6f, 3.4f),
                        cornerRadius = CornerRadius(1.6f),
                        style = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    val check = Path().apply {
                        moveTo(8.2f, 10.4f)
                        lineTo(9.5f, 11.7f)
                        lineTo(11.8f, 9.3f)
                        moveTo(8.2f, 15.2f)
                        lineTo(9.5f, 16.5f)
                        lineTo(11.8f, 14.1f)
                    }
                    drawPath(check, tint, style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawLine(tint, Offset(13.3f, 10.5f), Offset(16.2f, 10.5f), strokeWidth = 1.6f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(13.3f, 15.3f), Offset(16.2f, 15.3f), strokeWidth = 1.6f, cap = StrokeCap.Round)
                }

                CareGlyph.SHOP -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(5f, 8.4f),
                        size = Size(14f, 11.6f),
                        cornerRadius = CornerRadius(3f),
                        style = stroke,
                    )
                    drawArc(
                        color = tint,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(8.4f, 3.3f),
                        size = Size(7.2f, 10.2f),
                        style = stroke,
                    )
                    drawCircle(tint, radius = 1.15f, center = Offset(12f, 14.3f))
                }

                CareGlyph.BAG -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(4.7f, 9.4f),
                        size = Size(14.6f, 11f),
                        cornerRadius = CornerRadius(3f),
                        style = stroke,
                    )
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(3.8f, 6.1f),
                        size = Size(16.4f, 4.5f),
                        cornerRadius = CornerRadius(1.9f),
                        style = stroke,
                    )
                    drawLine(tint, Offset(10f, 14.7f), Offset(14f, 14.7f), strokeWidth = 1.7f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = 1.05f, center = Offset(12f, 17.6f))
                }

                CareGlyph.HEART -> {
                    val heart = Path().apply {
                        moveTo(12f, 20.2f)
                        cubicTo(10f, 18.4f, 3.8f, 14.2f, 3.8f, 8.9f)
                        cubicTo(3.8f, 5.9f, 6.1f, 3.8f, 8.8f, 3.8f)
                        cubicTo(10.4f, 3.8f, 11.5f, 4.7f, 12f, 5.8f)
                        cubicTo(12.5f, 4.7f, 13.6f, 3.8f, 15.2f, 3.8f)
                        cubicTo(17.9f, 3.8f, 20.2f, 5.9f, 20.2f, 8.9f)
                        cubicTo(20.2f, 14.2f, 14f, 18.4f, 12f, 20.2f)
                        close()
                    }
                    if (filled) {
                        drawPath(heart, tint)
                    } else {
                        drawPath(heart, tint, style = stroke)
                    }
                }

                CareGlyph.SPARKLE -> {
                    val star = sparklePath(12f, 12f, 9f)
                    if (filled) {
                        drawPath(star, tint)
                        drawPath(sparklePath(18.6f, 5.4f, 3f), tint)
                    } else {
                        drawPath(star, tint, style = stroke)
                    }
                }

                CareGlyph.CHECK -> {
                    val check = Path().apply {
                        moveTo(5.2f, 12.6f)
                        lineTo(9.9f, 17.2f)
                        lineTo(18.8f, 7.2f)
                    }
                    drawPath(
                        check,
                        tint,
                        style = Stroke(width = 2.25f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                CareGlyph.CLOSE -> {
                    drawLine(tint, Offset(6.6f, 6.6f), Offset(17.4f, 17.4f), strokeWidth = 2f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(17.4f, 6.6f), Offset(6.6f, 17.4f), strokeWidth = 2f, cap = StrokeCap.Round)
                }

                CareGlyph.BANG -> {
                    drawCircle(color = tint, radius = 8.4f, center = Offset(12f, 12f), style = stroke)
                    drawLine(tint, Offset(12f, 7.3f), Offset(12f, 12.8f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = 1.15f, center = Offset(12f, 16.4f))
                }

                CareGlyph.CUP -> {
                    val cup = Path().apply {
                        moveTo(6.9f, 8f)
                        lineTo(17.1f, 8f)
                        lineTo(15.8f, 18.8f)
                        quadraticTo(15.55f, 20.5f, 13.8f, 20.5f)
                        lineTo(10.2f, 20.5f)
                        quadraticTo(8.45f, 20.5f, 8.2f, 18.8f)
                        close()
                    }
                    drawPath(cup, tint, style = stroke)
                    drawLine(tint, Offset(5.8f, 8f), Offset(18.2f, 8f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                    val straw = Path().apply {
                        moveTo(13.3f, 7.8f)
                        lineTo(16f, 3.4f)
                        lineTo(18.5f, 3.4f)
                    }
                    drawPath(straw, tint, style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    if (filled) {
                        drawCircle(tint, radius = 1.2f, center = Offset(10.7f, 16.8f))
                        drawCircle(tint, radius = 1.0f, center = Offset(13.2f, 15f))
                        drawCircle(tint, radius = 1.05f, center = Offset(12.1f, 11.4f))
                    }
                }

                CareGlyph.HANGER -> {
                    val hanger = Path().apply {
                        moveTo(12f, 10.4f)
                        lineTo(4.3f, 17f)
                        quadraticTo(2.9f, 18.3f, 4.6f, 19.2f)
                        lineTo(19.4f, 19.2f)
                        quadraticTo(21.1f, 18.3f, 19.7f, 17f)
                        close()
                    }
                    drawPath(hanger, tint, style = stroke)
                    val hook = Path().apply {
                        moveTo(12f, 10.6f)
                        lineTo(12f, 8.2f)
                        cubicTo(12f, 5.4f, 13.4f, 3.9f, 15.3f, 3.9f)
                        cubicTo(17.2f, 3.9f, 18.5f, 5.2f, 18.5f, 7f)
                        cubicTo(18.5f, 8.6f, 17.3f, 9.3f, 15.7f, 9.9f)
                        lineTo(12f, 11.4f)
                    }
                    drawPath(hook, tint, style = stroke)
                }

                CareGlyph.BOWL -> {
                    drawArc(
                        color = tint,
                        startAngle = 0f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(4.4f, 8.8f),
                        size = Size(15.2f, 11.2f),
                        style = stroke,
                    )
                    drawLine(tint, Offset(3.8f, 14.4f), Offset(20.2f, 14.4f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(9.2f, 21.3f), Offset(14.8f, 21.3f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                    val steam = Path().apply {
                        moveTo(9.2f, 10.8f)
                        cubicTo(8.1f, 9.3f, 10.3f, 8.4f, 9.2f, 6.7f)
                        cubicTo(8.5f, 5.8f, 9.4f, 5f, 9.1f, 4f)
                        moveTo(12.4f, 10.8f)
                        cubicTo(11.3f, 9.3f, 13.5f, 8.4f, 12.4f, 6.7f)
                        cubicTo(11.7f, 5.8f, 12.6f, 5f, 12.3f, 4f)
                        moveTo(15.6f, 10.8f)
                        cubicTo(14.5f, 9.3f, 16.7f, 8.4f, 15.6f, 6.7f)
                        cubicTo(14.9f, 5.8f, 15.8f, 5f, 15.5f, 4f)
                    }
                    drawPath(steam, tint, style = Stroke(width = 1.45f, cap = StrokeCap.Round), alpha = 0.72f)
                }
            }
        }
    }
}

private fun sparklePath(cx: Float, cy: Float, radius: Float): Path = Path().apply {
    val inner = radius * 0.22f
    moveTo(cx, cy - radius)
    cubicTo(cx + inner, cy - inner, cx + inner, cy - inner, cx + radius, cy)
    cubicTo(cx + inner, cy + inner, cx + inner, cy + inner, cx, cy + radius)
    cubicTo(cx - inner, cy + inner, cx - inner, cy + inner, cx - radius, cy)
    cubicTo(cx - inner, cy - inner, cx - inner, cy - inner, cx, cy - radius)
    close()
}

/** A round pearl halo with the drink cup in front, optionally marked as completed. */
@Composable
internal fun CareCupBadge(
    drink: Drink,
    palette: CarePalette,
    modifier: Modifier = Modifier,
    size: Dp = 54.dp,
    check: Boolean = false,
) {
    val splash = drinkSplash(drink, palette.dark)
    Box(modifier.size(size)) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height
            val center = Offset(w * 0.44f, h * 0.42f)
            val haloRadius = this.size.minDimension * 0.48f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(splash.haloCenter, splash.haloEdge),
                    center = center,
                    radius = haloRadius * 1.65f,
                ),
                radius = haloRadius,
                center = Offset(w / 2f, h / 2f),
            )
            drawCircle(
                color = splash.border.copy(alpha = if (palette.dark) 0.45f else 0.34f),
                radius = haloRadius - 0.7.dp.toPx(),
                center = Offset(w / 2f, h / 2f),
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = Color.White.copy(alpha = if (palette.dark) 0.10f else 0.55f),
                radius = haloRadius * 0.22f,
                center = Offset(w * 0.34f, h * 0.27f),
            )
        }
        Image(
            painter = painterResource(drink.artRes),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.matchParentSize(),
        )
        if (check) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.36f)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(palette.goldStart, palette.goldEnd)))
                    .border(1.5.dp, palette.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CareGlyphIcon(
                    glyph = CareGlyph.CHECK,
                    tint = palette.goldButtonInk,
                    modifier = Modifier.size(size * 0.18f),
                )
            }
        }
    }
}

/** One-shot gold sparkle burst, used when a drink is served. [play] starts at zero. */
@Composable
internal fun CareSparkleBurst(
    play: Int,
    palette: CarePalette,
    modifier: Modifier = Modifier,
    count: Int = 9,
) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(play) {
        if (play > 0) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 820, easing = FastOutSlowInEasing))
        }
    }
    val p = progress.value
    if (p < 1f) {
        Canvas(modifier) {
            val eased = 1f - (1f - p) * (1f - p)
            val alpha = (1f - p).coerceIn(0f, 1f)
            val cx = size.width / 2f
            val cy = size.height / 2f
            val base = size.minDimension
            for (i in 0 until count) {
                val angle = -PI * 0.92 + i * (PI * 1.84 / (count - 1).coerceAtLeast(1))
                val ring = base * (0.20f + 0.30f * eased) * if (i % 2 == 0) 1f else 0.86f
                val x = cx + cos(angle).toFloat() * ring
                val y = cy + sin(angle).toFloat() * ring * 0.92f
                val radius = base * (0.055f + 0.02f * (i % 3)) * (0.6f + 0.4f * eased)
                val tint = when (i % 3) {
                    0 -> palette.gold
                    1 -> palette.lavender
                    else -> palette.rose
                }
                drawPath(sparklePath(x, y, radius), tint.copy(alpha = alpha * 0.9f))
            }
        }
    }
}

/**
 * One short rotation when a transaction starts. It is deliberately finite: the spinner sits
 * inside a button, and a never-ending animation would make Compose UI tests wait forever.
 * Transactions are tiny file writes, so the held arc is a useful indicator if one runs long.
 */
@Composable
internal fun CareSpinner(
    color: Color,
    modifier: Modifier = Modifier,
) {
    val angle = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        angle.animateTo(
            targetValue = 300f,
            animationSpec = tween(durationMillis = 760, easing = FastOutSlowInEasing),
        )
    }
    Canvas(modifier) {
        val stroke = size.minDimension * 0.16f
        rotate(degrees = angle.value) {
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
internal fun CareProgressBar(
    progress: Float,
    palette: CarePalette,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "careProgress",
    )
    val shape = CircleShape
    Box(
        modifier = modifier
            .height(5.dp)
            .clip(shape)
            .background(palette.hairline),
    ) {
        if (animated > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .clip(shape)
                    .background(
                        Brush.horizontalGradient(listOf(palette.gold.copy(alpha = 0.9f), palette.goldDeep)),
                    ),
            )
        }
    }
}

@Composable
internal fun CareRewardBadge(
    text: String,
    palette: CarePalette,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(palette.goldSoft)
            .border(1.dp, palette.gold.copy(alpha = 0.42f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CareGlyphIcon(
            glyph = CareGlyph.SPARKLE,
            tint = palette.goldInk,
            filled = true,
            modifier = Modifier.size(11.dp),
        )
        BasicText(
            text = text,
            style = careTextStyle(11.sp, FontWeight.SemiBold, 14.sp, palette.goldInk),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CareDoneBadge(
    text: String,
    palette: CarePalette,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(palette.goldStart, palette.goldEnd)))
            .border(1.dp, palette.goldDeep.copy(alpha = 0.36f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        CareGlyphIcon(
            glyph = CareGlyph.CHECK,
            tint = palette.goldButtonInk,
            modifier = Modifier.size(11.dp),
        )
        BasicText(
            text = text,
            style = careTextStyle(11.sp, FontWeight.SemiBold, 14.sp, palette.goldButtonInk),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CarePriceBadge(
    price: Int,
    affordable: Boolean,
    palette: CarePalette,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
) {
    val tint = when {
        muted -> palette.inkMuted
        affordable -> palette.goldInk
        else -> palette.dangerInk
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Image(
            painter = painterResource(com.openminis.app.R.drawable.mera_care_coin),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(16.dp),
        )
        BasicText(
            text = price.toString(),
            style = careTextStyle(12.5.sp, FontWeight.SemiBold, 15.sp, tint),
            maxLines = 1,
        )
    }
}

/**
 * The single pill action style of the panels. A gold primary button is used for buying and
 * serving; lavender secondary buttons are used for navigation. Minimum touch height is 48dp.
 */
@Composable
internal fun CareActionButton(
    text: String,
    palette: CarePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    primary: Boolean = true,
    minWidth: Dp = 80.dp,
    maxWidth: Dp = 124.dp,
    actionDescription: String? = null,
) {
    val active = enabled && !loading
    val shape = RoundedCornerShape(50)
    val fill = when {
        !active -> Brush.horizontalGradient(listOf(palette.surfaceSoft, palette.surfaceSoft))
        primary -> Brush.horizontalGradient(listOf(palette.goldStart, palette.goldEnd))
        else -> Brush.horizontalGradient(listOf(palette.lavenderSoft, palette.lavenderSoft))
    }
    val content = when {
        !active -> palette.inkMuted
        primary -> palette.goldButtonInk
        else -> palette.lilacInk
    }
    val edge = when {
        !active -> palette.hairline
        primary -> palette.goldDeep.copy(alpha = 0.42f)
        else -> palette.lavender.copy(alpha = 0.38f)
    }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = minWidth, max = maxWidth)
            .shadow(elevation = if (active) 3.dp else 0.dp, shape = shape, clip = false)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, edge, shape)
            .clickable(enabled = active, role = Role.Button, onClickLabel = actionDescription, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CareSpinner(color = content.copy(alpha = 0.85f), modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
        }
        BasicText(
            text = text,
            style = careTextStyle(
                size = 12.5.sp,
                weight = FontWeight.SemiBold,
                lineHeight = 15.5.sp,
                color = if (active) content else content.copy(alpha = 0.82f),
                align = TextAlign.Center,
            ),
            maxLines = if (actionDescription == null) 2 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A round pearl button with only a decorative glyph and a localized content description. */
@Composable
internal fun CareRoundButton(
    glyph: CareGlyph,
    contentDescription: String,
    palette: CarePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(palette.surfaceSoft)
                .border(1.dp, palette.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            CareGlyphIcon(
                glyph = glyph,
                tint = palette.inkSoft,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A small pearl halo illustration for empty bag categories. */
@Composable
internal fun CareIllustration(
    glyph: CareGlyph,
    palette: CarePalette,
    modifier: Modifier = Modifier,
    size: Dp = 92.dp,
) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height
            val center = Offset(w / 2f, h / 2f)
            val radius = this.size.minDimension * 0.36f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.lavenderSoft.copy(alpha = 0.96f),
                        palette.roseSoft.copy(alpha = 0.62f),
                        palette.lavenderSoft.copy(alpha = 0.28f),
                    ),
                    center = Offset(w * 0.4f, h * 0.34f),
                    radius = radius * 1.7f,
                ),
                radius = radius * 1.18f,
                center = center,
            )
            drawCircle(
                color = palette.lavender.copy(alpha = if (palette.dark) 0.34f else 0.28f),
                radius = radius * 1.1f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            val pearls = listOf(
                Offset(w * 0.17f, h * 0.32f) to 2.1f,
                Offset(w * 0.83f, h * 0.28f) to 1.6f,
                Offset(w * 0.86f, h * 0.64f) to 2.4f,
                Offset(w * 0.22f, h * 0.72f) to 1.5f,
            )
            for ((point, radiusDp) in pearls) {
                drawCircle(
                    color = palette.gold.copy(alpha = 0.62f),
                    radius = radiusDp.dp.toPx(),
                    center = point,
                )
            }
            drawPath(
                sparklePath(w * 0.8f, h * 0.2f, this.size.minDimension * 0.075f),
                palette.gold.copy(alpha = 0.9f),
            )
            drawPath(
                sparklePath(w * 0.2f, h * 0.23f, this.size.minDimension * 0.04f),
                palette.lavender.copy(alpha = 0.85f),
            )
        }
        Box(
            modifier = Modifier
                .size(size * 0.43f)
                .clip(CircleShape)
                .background(palette.surface.copy(alpha = if (palette.dark) 0.78f else 0.88f))
                .border(1.dp, palette.gold.copy(alpha = 0.24f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            CareGlyphIcon(
                glyph = glyph,
                tint = palette.lilacInk,
                modifier = Modifier.size(size * 0.25f),
            )
        }
    }
}

/**
 * A small, self-contained pulse used when a tapped widget starts an action. Its spring return
 * is finite; no idle animation runs.
 */
@Composable
internal fun rememberCarePressScale(pressed: Boolean): Float {
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "carePressScale",
    )
    return scale
}

/** The stable instrumented-test tags exposed by the care HUD. */
internal object CareTags {
    const val OVERLAY = "care_overlay"
    const val MOOD = "care_mood"
    const val MOOD_VALUE = "care_mood_value"
    const val COINS = "care_coins"
    const val COIN_VALUE = "care_coin_value"
    const val COIN_DELTA = "care_coin_delta"
    const val DOCK_TASKS = "care_dock_tasks"
    const val DOCK_SHOP = "care_dock_shop"
    const val DOCK_BAG = "care_dock_bag"
    const val QUICK_DRINK = "care_quick_drink"
    const val QUICK_DRINK_VALUE = "care_quick_drink_value"
    const val PANEL_TASKS = "care_panel_tasks"
    const val PANEL_SHOP = "care_panel_shop"
    const val PANEL_BAG = "care_panel_bag"
    const val PANEL_QUICK = "care_panel_quick"
    const val CLOSE = "care_close"
    const val TAB_DRINKS = "care_tab_drinks"
    const val TAB_CLOTHES = "care_tab_clothes"
    const val TAB_FOOD = "care_tab_food"
    const val TAB_ITEMS = "care_tab_items"
    const val TAB_DECOR = "care_tab_decor"
    const val GO_SHOP = "care_go_shop"
    const val PET_TASK = "care_pet_task"
    const val TASK_PET_PROGRESS = "care_task_pet_progress"
    const val FEEDBACK = "care_feedback"
    const val BAG_EMPTY = "care_bag_empty"
    const val SHOP_EMPTY = "care_shop_empty"

    fun dock(panel: CarePanel): String = when (panel) {
        CarePanel.TASKS -> DOCK_TASKS
        CarePanel.SHOP -> DOCK_SHOP
        CarePanel.BAG -> DOCK_BAG
        CarePanel.QUICK -> QUICK_DRINK
    }

    fun panel(panel: CarePanel): String = when (panel) {
        CarePanel.TASKS -> PANEL_TASKS
        CarePanel.SHOP -> PANEL_SHOP
        CarePanel.BAG -> PANEL_BAG
        CarePanel.QUICK -> PANEL_QUICK
    }

    fun buy(drink: Drink): String = "care_buy_${drink.name.lowercase()}"

    fun buyAndServe(drink: Drink): String = "care_buy_and_serve_${drink.name.lowercase()}"

    fun serve(drink: Drink): String = "care_serve_${drink.name.lowercase()}"

    fun stock(drink: Drink): String = "care_stock_${drink.name.lowercase()}"
}
