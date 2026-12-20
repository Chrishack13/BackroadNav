package gr.chrishack.backroadnav.map

import android.graphics.*
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates crisp, high-contrast vector-drawn Bitmaps for MapLibre SymbolLayers:
 * traffic lights, STOP signs, pedestrian crossings, give-way triangles, speed cameras,
 * speed bumps, traffic jam badges, destination pins, and directional navigation puck.
 */
object MapIconFactory {
    const val ICON_TRAFFIC_LIGHT = "ic_traffic_light"
    const val ICON_STOP_SIGN = "ic_stop_sign"
    const val ICON_CROSSING = "ic_crossing"
    const val ICON_GIVE_WAY = "ic_give_way"
    const val ICON_SPEED_CAMERA = "ic_speed_camera"
    const val ICON_SPEED_BUMP = "ic_speed_bump"
    const val ICON_TRAFFIC_JAM = "ic_traffic_jam"
    const val ICON_DEST_PIN = "ic_destination_pin"
    const val ICON_USER_PUCK = "ic_user_puck"
    const val ICON_RALLY_H = "ic_rally_h"
    const val ICON_RALLY_1 = "ic_rally_1"
    const val ICON_RALLY_2 = "ic_rally_2"
    const val ICON_RALLY_3 = "ic_rally_3"
    const val ICON_RALLY_4 = "ic_rally_4"
    const val ICON_RALLY_5 = "ic_rally_5"
    const val ICON_RALLY_6 = "ic_rally_6"

    fun createAll(): Map<String, Bitmap> = mapOf(
        ICON_TRAFFIC_LIGHT to drawTrafficLight(),
        ICON_STOP_SIGN to drawStopSign(),
        ICON_CROSSING to drawCrossing(),
        ICON_GIVE_WAY to drawGiveWay(),
        ICON_SPEED_CAMERA to drawSpeedCamera(),
        ICON_SPEED_BUMP to drawSpeedBump(),
        ICON_TRAFFIC_JAM to drawTrafficJam(),
        ICON_DEST_PIN to drawDestinationPin(),
        ICON_USER_PUCK to drawUserPuck(),
        ICON_RALLY_H to drawRallyBadge("H", "#DC2626"),
        ICON_RALLY_1 to drawRallyBadge("1", "#EF4444"),
        ICON_RALLY_2 to drawRallyBadge("2", "#F97316"),
        ICON_RALLY_3 to drawRallyBadge("3", "#F59E0B"),
        ICON_RALLY_4 to drawRallyBadge("4", "#EAB308"),
        ICON_RALLY_5 to drawRallyBadge("5", "#84CC16"),
        ICON_RALLY_6 to drawRallyBadge("6", "#22C55E"),
    )

    private fun drawRallyBadge(label: String, colorHex: String): Bitmap {
        val size = 56
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(28f, 28f, 25f, aaPaint(Color.WHITE))
        c.drawCircle(28f, 28f, 21f, aaPaint(Color.parseColor(colorHex)))
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B1120")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = txt.fontMetrics
        c.drawText(label, 28f, 28f - (fm.ascent + fm.descent) / 2f, txt)
        return bmp
    }

    private fun aaPaint(color: Int, style: Paint.Style = Paint.Style.FILL, strokeW: Float = 0f): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.style = style
            this.strokeWidth = strokeW
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

    private fun drawTrafficLight(): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = RectF(18f, 6f, 46f, 58f)
        c.drawRoundRect(bg, 10f, 10f, aaPaint(Color.WHITE))
        c.drawRoundRect(RectF(20f, 8f, 44f, 56f), 8f, 8f, aaPaint(Color.parseColor("#1E293B")))
        c.drawCircle(32f, 18f, 5.5f, aaPaint(Color.parseColor("#EF4444")))
        c.drawCircle(32f, 32f, 5.5f, aaPaint(Color.parseColor("#F59E0B")))
        c.drawCircle(32f, 46f, 5.5f, aaPaint(Color.parseColor("#22C55E")))
        return bmp
    }

    private fun drawStopSign(): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val outer = octagonPath(cx, cy, 27f)
        val inner = octagonPath(cx, cy, 24f)
        c.drawPath(outer, aaPaint(Color.WHITE))
        c.drawPath(inner, aaPaint(Color.parseColor("#DC2626")))
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = txt.fontMetrics
        c.drawText("STOP", cx, cy - (fm.ascent + fm.descent) / 2f, txt)
        return bmp
    }

    private fun octagonPath(cx: Float, cy: Float, r: Float): Path {
        val path = Path()
        for (i in 0 until 8) {
            val angle = Math.toRadians(22.5 + i * 45.0)
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun drawCrossing(): Bitmap {
        val size = 60
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(6f, 6f, 54f, 54f), 10f, 10f, aaPaint(Color.WHITE))
        c.drawRoundRect(RectF(9f, 9f, 51f, 51f), 8f, 8f, aaPaint(Color.parseColor("#2563EB")))
        // Zebra stripes
        val white = aaPaint(Color.WHITE)
        c.drawRect(RectF(14f, 40f, 22f, 46f), white)
        c.drawRect(RectF(26f, 40f, 34f, 46f), white)
        c.drawRect(RectF(38f, 40f, 46f, 46f), white)
        // Minimal pedestrian figure
        c.drawCircle(30f, 18f, 4f, white)
        val stroke = aaPaint(Color.WHITE, Paint.Style.STROKE, 3.2f)
        c.drawLine(30f, 22f, 30f, 31f, stroke)
        c.drawLine(30f, 31f, 23f, 38f, stroke)
        c.drawLine(30f, 31f, 37f, 38f, stroke)
        c.drawLine(23f, 26f, 37f, 25f, stroke)
        return bmp
    }

    private fun drawGiveWay(): Bitmap {
        val size = 60
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val outer = Path().apply {
            moveTo(6f, 10f)
            lineTo(54f, 10f)
            lineTo(30f, 52f)
            close()
        }
        val inner = Path().apply {
            moveTo(15f, 16f)
            lineTo(45f, 16f)
            lineTo(30f, 43f)
            close()
        }
        c.drawPath(outer, aaPaint(Color.parseColor("#DC2626")))
        c.drawPath(inner, aaPaint(Color.WHITE))
        return bmp
    }

    private fun drawSpeedCamera(): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(32f, 32f, 27f, aaPaint(Color.WHITE))
        c.drawCircle(32f, 32f, 24f, aaPaint(Color.parseColor("#F59E0B")))
        // Camera body
        val dark = aaPaint(Color.parseColor("#0F172A"))
        c.drawRoundRect(RectF(16f, 23f, 42f, 41f), 4f, 4f, dark)
        val lens = Path().apply {
            moveTo(42f, 28f)
            lineTo(50f, 23f)
            lineTo(50f, 41f)
            lineTo(42f, 36f)
            close()
        }
        c.drawPath(lens, dark)
        c.drawCircle(29f, 32f, 4.5f, aaPaint(Color.WHITE))
        return bmp
    }

    private fun drawSpeedBump(): Bitmap {
        val size = 60
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val tri = Path().apply {
            moveTo(30f, 6f)
            lineTo(54f, 50f)
            lineTo(6f, 50f)
            close()
        }
        val triIn = Path().apply {
            moveTo(30f, 14f)
            lineTo(47f, 45f)
            lineTo(13f, 45f)
            close()
        }
        c.drawPath(tri, aaPaint(Color.parseColor("#DC2626")))
        c.drawPath(triIn, aaPaint(Color.parseColor("#FACC15")))
        val bump = Path().apply {
            moveTo(19f, 42f)
            quadTo(30f, 26f, 41f, 42f)
            close()
        }
        c.drawPath(bump, aaPaint(Color.parseColor("#0F172A")))
        return bmp
    }

    private fun drawTrafficJam(): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(32f, 32f, 26f, aaPaint(Color.WHITE))
        c.drawCircle(32f, 32f, 22f, aaPaint(Color.parseColor("#EF4444")))
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fm = txt.fontMetrics
        c.drawText("!", 32f, 32f - (fm.ascent + fm.descent) / 2f, txt)
        return bmp
    }

    private fun drawDestinationPin(): Bitmap {
        val w = 64
        val h = 76
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pin = Path().apply {
            moveTo(32f, 70f)
            cubicTo(14f, 46f, 10f, 36f, 10f, 26f)
            arcTo(RectF(10f, 4f, 54f, 48f), 180f, 180f, false)
            cubicTo(54f, 36f, 50f, 46f, 32f, 70f)
            close()
        }
        c.drawPath(pin, aaPaint(Color.parseColor("#EF4444")))
        c.drawPath(pin, aaPaint(Color.WHITE, Paint.Style.STROKE, 3.5f))
        c.drawCircle(32f, 26f, 9f, aaPaint(Color.WHITE))
        return bmp
    }

    private fun drawUserPuck(): Bitmap {
        val size = 84
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Soft halo
        c.drawCircle(42f, 42f, 36f, aaPaint(Color.parseColor("#3838BDF8")))
        c.drawCircle(42f, 42f, 24f, aaPaint(Color.WHITE))
        val arrow = Path().apply {
            moveTo(42f, 14f)
            lineTo(62f, 62f)
            lineTo(42f, 51f)
            lineTo(22f, 62f)
            close()
        }
        c.drawPath(arrow, aaPaint(Color.parseColor("#0EA5E9")))
        c.drawPath(arrow, aaPaint(Color.WHITE, Paint.Style.STROKE, 3f))
        return bmp
    }
}
