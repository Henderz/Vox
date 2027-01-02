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
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode

/**
 * A keycap of colored glass with a bright rim, highlights and a soft glow around it. The glow is drawn outside of the bounds,
 * or if [isGlowInside] the key gets smaller, for views that can't draw outside.
 */
class GlossyKeyDrawable(private val palette: EffectPalette, private val isGlowInside: Boolean = false) : Drawable() {
    enum class Look(val isPill: Boolean, val isAccent: Boolean) {
        KEY(false, false), PILL(true, false), ACCENT(false, true), ACCENT_PILL(true, true);

        companion object {
            fun of(key: Key) = when {
                key.hasActionKeyBackground() -> ACCENT_PILL
                key.code == KeyCode.SHIFT || key.code == KeyCode.DELETE -> ACCENT
                key.code == KeyCode.SYMBOL_ALPHA || key.code == KeyCode.SYMBOL || key.code == KeyCode.ALPHA -> PILL
                else -> KEY
            }
        }
    }

    private data class CacheKey(val width: Int, val height: Int, val look: Look, val isPressed: Boolean)

    var look = Look.KEY
    private val density = Resources.getSystem().displayMetrics.density
    private val margin = (GLOW_DP * 2 * density).toInt()
    // blurring is slow, and there are only a few different keys
    private val cache = LruCache<CacheKey, Bitmap>(40)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        val isPressed = android.R.attr.state_pressed in state
        // emojis and some others have no background
        if (android.R.attr.state_empty in state && !isPressed || bounds.isEmpty) return
        val cacheKey = CacheKey(bounds.width(), bounds.height(), look, isPressed)
        val bitmap = cache[cacheKey] ?: render(cacheKey).also { cache.put(cacheKey, it) }
        canvas.drawBitmap(bitmap, (bounds.left - margin).toFloat(), (bounds.top - margin).toFloat(), bitmapPaint)
    }

    private fun render(key: CacheKey): Bitmap {
        val bitmap = createBitmap(key.width + 2 * margin, key.height + 2 * margin)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val inset = density * if (isGlowInside) 2.5f else 1f // the gaps between keys are small
        val body = RectF(margin + inset, margin + inset, margin + key.width - inset, margin + key.height - inset)
        val radius = if (key.look.isPill) body.height() / 2 else minOf(density * RADIUS_DP, body.height() / 2)
        val isAccent = key.look.isAccent

        // glow
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * 2
        paint.color = ColorUtils.setAlphaComponent(palette.glow, if (key.isPressed) 255 else if (isAccent) 200 else 125)
        paint.maskFilter = BlurMaskFilter(density * GLOW_DP * if (key.isPressed) 1.4f else 1f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawRoundRect(body, radius, radius, paint)
        paint.maskFilter = null
        paint.alpha = 255 // also applies to shaders

        // glass
        val base = if (isAccent) palette.accent else palette.key
        val colors = when {
            isAccent -> intArrayOf(mix(base, Color.WHITE, if (key.isPressed) 0.3f else 0.16f), base, mix(base, Color.BLACK, 0.12f))
            key.isPressed -> intArrayOf(mix(base, palette.accent, 0.5f), mix(base, palette.accent, 0.45f), mix(base, palette.accent, 0.7f))
            else -> intArrayOf(mix(base, palette.background, 0.3f), mix(base, palette.background, 0.4f), mix(base, palette.accent, 0.16f))
        }
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, body.top, 0f, body.bottom, colors, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(body, radius, radius, paint)

        // reflection in the upper part. Weak, because there is text
        val shine = RectF(body).apply { inset(density * 2f, density * 2f); bottom = top + height() * 0.42f }
        val shineRadius = (radius - density * 2f).coerceIn(0f, shine.height() / 2)
        paint.shader = LinearGradient(0f, shine.top, 0f, shine.bottom, white(if (isAccent) 46 else 30), white(4), Shader.TileMode.CLAMP)
        canvas.withSave {
            clipPath(Path().apply { addRoundRect(body, radius, radius, Path.Direction.CW) })
            drawRoundRect(shine, shineRadius, shineRadius, paint)
        }

        // rim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * 1.3f
        val rim = if (isAccent) mix(palette.glow, Color.WHITE, 0.45f) else mix(palette.glow, Color.WHITE, 0.12f)
        paint.shader = LinearGradient(0f, body.top, 0f, body.bottom, rim, if (isAccent) palette.glow else mix(palette.glow, palette.key, 0.3f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(body, radius, radius, paint)

        // light on the edges: top left and, weaker, bottom right
        val edge = RectF(body).apply { inset(density * 2.2f, density * 2.2f) }
        val edgeRadius = (radius - density * 2.2f).coerceAtLeast(0f)
        paint.strokeWidth = density * 1.1f
        paint.strokeCap = Paint.Cap.ROUND
        val length = minOf(edge.width(), edge.height())
        paint.shader = LinearGradient(edge.left, edge.top, edge.left + length * 0.45f, edge.top + length * 0.45f, white(190), white(0), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(edge, edgeRadius, edgeRadius, paint)
        paint.shader = LinearGradient(edge.right, edge.bottom, edge.right - length * 0.35f, edge.bottom - length * 0.35f, white(110), white(0), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(edge, edgeRadius, edgeRadius, paint)
        return bitmap
    }

    override fun setAlpha(alpha: Int) { bitmapPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private const val GLOW_DP = 4f
        private const val RADIUS_DP = 8f

        internal fun mix(a: Int, b: Int, amount: Float) = ColorUtils.blendARGB(a, b, amount)
        private fun white(alpha: Int) = ColorUtils.setAlphaComponent(Color.WHITE, alpha)
    }
}
