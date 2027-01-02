// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.common

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import helium314.keyboard.keyboard.Keyboard
import kotlin.math.hypot
import kotlin.random.Random

/** A dark sky with two faint clouds and very small stars. Always the same for the same size. */
class StardustDrawable(private val palette: EffectPalette) : Drawable() {
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        // everything is blurry, so half of the size is enough
        val width = (bounds.width() / 2).coerceAtLeast(1)
        val height = (bounds.height() / 2).coerceAtLeast(1)
        val current = bitmap?.takeIf { it.width == width && it.height == height } ?: render(width, height).also { bitmap = it }
        canvas.drawBitmap(current, null, bounds, paint)
    }

    private fun render(width: Int, height: Int): Bitmap {
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        val density = Resources.getSystem().displayMetrics.density / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bottom = GlossyKeyDrawable.mix(palette.background, Color.BLACK, 0.25f)
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), palette.background, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        fun cloud(x: Float, y: Float, radius: Float, alpha: Int) = canvas.withSave {
            translate(x * width, y * height)
            rotate(-28f)
            scale(1f, 0.38f)
            val size = radius * width
            val colors = intArrayOf(ColorUtils.setAlphaComponent(palette.glow, alpha), ColorUtils.setAlphaComponent(palette.accent, alpha / 3), Color.TRANSPARENT)
            paint.shader = RadialGradient(0f, 0f, size, colors, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            drawCircle(0f, 0f, size, paint)
        }
        cloud(0.1f, 0.8f, 0.5f, 62)
        cloud(0.92f, 0.3f, 0.48f, 56)
        cloud(0.5f, 0.02f, 0.3f, 30)

        paint.shader = null
        val random = Random(SEED)
        repeat((width * height / (density * density * 900)).toInt().coerceAtMost(400)) {
            paint.color = ColorUtils.setAlphaComponent(GlossyKeyDrawable.mix(palette.glow, Color.WHITE, 0.6f), random.nextInt(50, 170))
            canvas.drawCircle(random.nextFloat() * width, random.nextFloat() * height, density * (0.35f + random.nextFloat() * 0.5f), paint)
        }
        return bitmap
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    companion object {
        internal const val SEED = 7
    }
}

/** Stars with four points in the free space around the keys of a keyboard. They are never behind or on a key. */
class KeyStars(private val palette: EffectPalette) {
    class Star(val x: Float, val y: Float, val radius: Float, val isGold: Boolean)

    private var keyboard: Keyboard? = null
    private var stars = emptyList<Star>()
    private val density = Resources.getSystem().displayMetrics.density
    private val sprite by lazy { sprite(GlossyKeyDrawable.mix(palette.glow, Color.WHITE, 0.55f), palette.glow) }
    private val goldSprite by lazy { sprite(Color.rgb(255, 232, 170), Color.rgb(255, 190, 90)) }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()

    fun draw(canvas: Canvas, keyboard: Keyboard, left: Int, top: Int) {
        if (this.keyboard !== keyboard) {
            this.keyboard = keyboard
            val keys = keyboard.sortedKeys.filter { !it.isSpacer }
                .map { Rect(it.drawX, it.y, it.drawX + it.drawWidth, it.y + it.height) }
            stars = place(keys, keyboard.mOccupiedWidth, keyboard.mOccupiedHeight, density)
        }
        for (star in stars) {
            // the glow needs as much space as the star itself
            val size = star.radius * 2
            target.set(left + star.x - size, top + star.y - size, left + star.x + size, top + star.y + size)
            canvas.drawBitmap(if (star.isGold) goldSprite else sprite, null, target, paint)
        }
    }

    private fun sprite(color: Int, glow: Int): Bitmap {
        val size = (density * MAX_RADIUS_DP * 4).toInt()
        val bitmap = createBitmap(size, size)
        val center = size / 2f
        val radius = size / 4f
        val path = Path().apply {
            moveTo(center, center - radius)
            for ((x, y) in listOf(1f to 0f, 0f to 1f, -1f to 0f, 0f to -1f)) quadTo(center, center, center + x * radius, center + y * radius)
            close()
        }
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = ColorUtils.setAlphaComponent(glow, 150)
        paint.maskFilter = BlurMaskFilter(radius * 0.45f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawCircle(center, center, radius * 0.45f, paint)
        paint.maskFilter = null
        paint.color = color
        canvas.drawPath(path, paint)
        canvas.drawCircle(center, center, radius * 0.2f, paint)
        return bitmap
    }

    companion object {
        private const val MAX_RADIUS_DP = 7f
        private const val MAX_STARS = 48

        /** Always the same for the same keys. Larger stars are only where there is enough space for them. */
        fun place(keys: List<Rect>, width: Int, height: Int, density: Float): List<Star> {
            if (width <= 0 || height <= 0) return emptyList()
            val random = Random(StardustDrawable.SEED)
            val stars = mutableListOf<Star>()
            repeat(3000) {
                if (stars.size >= MAX_STARS) return stars
                val x = random.nextFloat() * width
                val y = random.nextFloat() * height
                val space = keys.minOfOrNull { key ->
                    hypot(maxOf(key.left - x, x - key.right, 0f).toDouble(), maxOf(key.top - y, y - key.bottom, 0f).toDouble()).toFloat()
                } ?: Float.MAX_VALUE
                val radius = minOf(space, x, y, width - x, height - y, density * MAX_RADIUS_DP * (0.4f + 0.6f * random.nextFloat()))
                if (radius < density * 1.5f) return@repeat
                // not too close to each other
                if (stars.any { hypot(it.x - x, it.y - y) < (it.radius + radius) * 2 + density * 14 }) return@repeat
                stars.add(Star(x, y, radius, random.nextInt(7) == 0))
            }
            return stars
        }
    }
}
