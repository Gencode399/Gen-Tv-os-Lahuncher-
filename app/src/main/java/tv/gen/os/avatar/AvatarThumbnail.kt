package tv.gen.os.avatar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader

/** Lightweight profile-badge rendering of the same anonymous style choices. */
object AvatarThumbnail {
    fun draw(canvas: Canvas, width: Int, height: Int, profileColor: Int, config: AvatarConfig) {
        if (width <= 0 || height <= 0) return
        val c = config.normalized()
        val skin = AvatarPalette.SKIN[c.skin]
        val hair = AvatarPalette.HAIR_COLOR[c.hairColor]
        val outfit = AvatarPalette.OUTFIT[c.outfit]
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.save()
        val scale = minOf(width, height) / 100f
        canvas.translate((width - 100f * scale) / 2f, (height - 100f * scale) / 2f)
        canvas.scale(scale, scale)
        val clip = Path().apply { addCircle(50f, 50f, 50f, Path.Direction.CW) }
        canvas.clipPath(clip)

        val background = blend(profileColor, AvatarPalette.BACKGROUND[c.background], 0.78f)
        paint.shader = LinearGradient(0f, 0f, 90f, 100f, background, blend(background, Color.BLACK, 0.38f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        paint.shader = null

        paint.color = outfit
        canvas.drawOval(RectF(12f, 73f, 88f, 116f), paint)
        paint.color = blend(outfit, Color.WHITE, 0.75f)
        canvas.drawOval(RectF(35f, 70f, 50f, 82f), paint)
        canvas.drawOval(RectF(50f, 70f, 65f, 82f), paint)
        paint.color = skin
        canvas.drawRect(RectF(43f, 59f, 57f, 78f), paint)
        canvas.drawCircle(26f, 46f, 6f, paint)
        canvas.drawCircle(74f, 46f, 6f, paint)
        canvas.drawOval(RectF(25f, 17f, 75f, 70f), paint)

        paint.color = hair
        when (c.hair) {
            0 -> {
                canvas.drawOval(RectF(22f, 10f, 78f, 46f), paint)
                canvas.drawOval(RectF(21f, 29f, 34f, 65f), paint)
                canvas.drawOval(RectF(66f, 29f, 79f, 65f), paint)
                paint.color = skin
                canvas.drawOval(RectF(29f, 29f, 71f, 48f), paint)
            }
            1 -> {
                canvas.drawOval(RectF(24f, 12f, 76f, 40f), paint)
                paint.color = skin
                canvas.drawOval(RectF(29f, 28f, 71f, 45f), paint)
            }
            2 -> {
                canvas.drawOval(RectF(23f, 11f, 77f, 43f), paint)
                for (i in 0 until 9) {
                    val angle = i * Math.PI.toFloat() * 2f / 9f
                    canvas.drawCircle(50f + kotlin.math.cos(angle) * 25f, 29f + kotlin.math.sin(angle) * 13f, 7f, paint)
                }
                paint.color = skin
                canvas.drawOval(RectF(30f, 30f, 70f, 47f), paint)
            }
            3 -> {
                canvas.drawOval(RectF(22f, 10f, 78f, 46f), paint)
                canvas.drawOval(RectF(18f, 29f, 35f, 88f), paint)
                canvas.drawOval(RectF(65f, 29f, 82f, 88f), paint)
                paint.color = skin
                canvas.drawOval(RectF(29f, 29f, 71f, 48f), paint)
            }
            else -> {
                canvas.drawOval(RectF(25f, 14f, 75f, 33f), paint)
                paint.color = skin
                canvas.drawOval(RectF(28f, 26f, 72f, 43f), paint)
            }
        }

        // Eyes and brows remain readable even in a 44 dp system badge.
        for (x in listOf(39f, 61f)) {
            paint.color = Color.WHITE
            canvas.drawOval(RectF(x - 5f, 43f, x + 5f, 51f), paint)
            paint.color = AvatarPalette.EYE[c.eyes]
            canvas.drawCircle(x, 47f, 2.8f, paint)
            paint.color = 0xff17151a.toInt()
            canvas.drawCircle(x, 47f, 1.25f, paint)
            paint.color = hair
            paint.strokeWidth = 1.8f
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(x - 5f, 39.5f, x + 5f, 39f, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = blend(skin, Color.BLACK, 0.18f)
        canvas.drawCircle(50f, 52f, 1.6f, paint)
        paint.color = 0xff8f4f55.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.7f
        canvas.drawArc(RectF(42f, 52f, 58f, 63f), 20f, 140f, false, paint)

        if (c.accessory > 0) {
            paint.color = if (c.accessory == 2) 0xff11151c.toInt() else 0xff4b3a2c.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f
            canvas.drawRoundRect(RectF(31f, 40f, 47f, 54f), 5f, 5f, paint)
            canvas.drawRoundRect(RectF(53f, 40f, 69f, 54f), 5f, 5f, paint)
            canvas.drawLine(47f, 45f, 53f, 45f, paint)
            canvas.drawLine(31f, 44f, 25f, 42f, paint)
            canvas.drawLine(69f, 44f, 75f, 42f, paint)
            if (c.accessory == 2) {
                paint.style = Paint.Style.FILL
                paint.alpha = 210
                canvas.drawRoundRect(RectF(33f, 42f, 45f, 52f), 4f, 4f, paint)
                canvas.drawRoundRect(RectF(55f, 42f, 67f, 52f), 4f, 4f, paint)
                paint.alpha = 255
            }
        }

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, 100f, 0x28ffffff, 0x00000000, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        canvas.restore()
    }

    private fun blend(a: Int, b: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) * (1f - t) + Color.red(b) * t).toInt(),
            (Color.green(a) * (1f - t) + Color.green(b) * t).toInt(),
            (Color.blue(a) * (1f - t) + Color.blue(b) * t).toInt(),
        )
    }
}
