package cz.vymak.lampyris.ui.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R

// Fixed Lampyris brand colours (brand guide: "Deep Base" background, "Surface Elevated", "Glow Cyan", "Amber Gold").
// The crystal firefly artwork is drawn for the dark Deep Base, so the badge keeps these colours in light and dark
// theme alike (and with dynamic colours).
private val LogoDeepBase = Color(0xFF081E26)
private val LogoSurfaceElevated = Color(0xFF133642)
private val LogoGlowCyan = Color(0xFF00D4B2)
private val LogoAmberGold = Color(0xFFFFD000)

/**
 * The Lampyris firefly (R.drawable.ic_splash_lampyris) on a Deep Base circle of [size], surrounded by a softly
 * pulsing amber and cyan glow. The whole composable is [size] * 1.6 wide because of the glow. Decorative: the app name
 * is always next to it. Shared by onboarding and the About screen.
 */
@Composable
internal fun AppLogo(
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
) {
    val transition = rememberInfiniteTransition(label = "logoGlow")
    val glow = transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "logoGlowAlpha",
    )
    Box(
        modifier = modifier
            .size(size * 1.6f)
            .drawBehind {
                val radius = this.size.minDimension / 2f
                drawCircle(
                    brush = Brush.radialGradient(
                        // The badge covers the inner 62.5 %: amber right at its edge, fading out through cyan.
                        0.6f to LogoAmberGold.copy(alpha = 0.34f * glow.value),
                        0.8f to LogoGlowCyan.copy(alpha = 0.16f * glow.value),
                        1f to Color.Transparent,
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(LogoSurfaceElevated, LogoDeepBase)))
                .border(width = 1.dp, color = LogoGlowCyan.copy(alpha = 0.35f), shape = CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // The 512 px splash artwork has a transparent margin around the firefly (about 60 % of its width):
            // drawn slightly larger than the circle, the firefly fills about two thirds of it.
            Image(
                painter = painterResource(R.drawable.ic_splash_lampyris),
                contentDescription = null,
                modifier = Modifier.requiredSize(size * 1.12f),
            )
        }
    }
}
