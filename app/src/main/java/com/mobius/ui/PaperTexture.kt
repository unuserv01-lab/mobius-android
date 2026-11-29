package com.mobius.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.random.Random

/**
 * v9.2 — paper grain texture (29 Nov 2026, tema kertas blog Rivalisme).
 *
 * A SUBTLE grain drawn over the whole UI so the flat scheme colors feel
 * like paper, not a screen. Barely visible by design: a 128x128 noise
 * tile of sparse black/white speckles, repeated across the screen and
 * blended at ~4% alpha. It is a draw-phase overlay only — it never
 * intercepts touches, never changes layout, and never touches any
 * behavior, string, or logic.
 *
 * Performance: the bitmap is generated ONCE (remember) and the shader
 * brush is built ONCE; the draw itself is a single tiled rect, which
 * the GPU handles cheaply. The tile is seeded (Random(20261129)), so
 * the grain is identical on every launch and every recomposition —
 * it never flickers or shifts.
 */

/** One 128x128 tile of sparse black/white speckles on transparent pixels. */
private fun makePaperGrainBitmap(size: Int = 128): ImageBitmap {
    val pixels = IntArray(size * size)
    val random = Random(20261129) // seeded — same grain every launch
    for (i in pixels.indices) {
        // Sparse: about half the pixels carry a speckle; the rest stay
        // transparent so the paper color shows through cleanly.
        if (random.nextFloat() < 0.5f) {
            val white = random.nextBoolean()
            pixels[i] = if (white) AndroidColor.WHITE else AndroidColor.BLACK
        }
    }
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    return bitmap.asImageBitmap()
}

/** The tiled grain as a Brush, built once and reused across recompositions. */
@Composable
fun rememberPaperGrainBrush(): Brush {
    val grain = remember { makePaperGrainBitmap() }
    return remember(grain) {
        ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated))
    }
}

/**
 * Draws the paper grain over the content of the receiver, at a barely
 * visible alpha. Draw-phase only: no pointer input, no layout change,
 * no touch interception — touches pass straight through to the content
 * below, exactly as if the overlay were not there.
 */
fun Modifier.paperGrain(brush: Brush, alpha: Float = 0.04f): Modifier = this.then(
    Modifier.drawWithContent {
        drawContent()
        drawRect(brush = brush, alpha = alpha)
    },
)

/**
 * Wraps [content] in a Box with the paper grain drawn over it.
 * Used by [MobiusTheme] so the grain covers the whole app AND the
 * floating bubble panel (both are wrapped in MobiusTheme).
 *
 * v9.2.1 FIX (29 Nov 2026): this Box must NOT use fillMaxSize().
 * The bubble and the panel are overlay windows sized WRAP_CONTENT —
 * a fillMaxSize child expands to the screen size inside them, which
 * made the bubble window (nearly) full-screen: it then intercepted
 * touches far from the visible bubble and the bubble's drag/tap went
 * crazy. A plain Box sizes to its content, so the window keeps its
 * real size and the grain covers exactly the content area.
 */
@Composable
fun PaperGrainBox(content: @Composable () -> Unit) {
    val grainBrush = rememberPaperGrainBrush()
    Box(
        modifier = Modifier.paperGrain(grainBrush),
    ) {
        content()
    }
}
