package com.example.skindemo

import android.graphics.*
import kotlin.math.*

object ImageUtils {
    fun cropFaceWithExpand(src: Bitmap, bbox: Rect, expandRatio: Double = 0.28): FaceCrop {
        val bw = bbox.width(); val bh = bbox.height()
        val dx = (bw * expandRatio).toInt(); val dyTop = (bh * expandRatio * 1.15).toInt(); val dyBottom = (bh * expandRatio * 0.65).toInt()
        val left = (bbox.left - dx).coerceIn(0, src.width - 1)
        val top = (bbox.top - dyTop).coerceIn(0, src.height - 1)
        val right = (bbox.right + dx).coerceIn(left + 1, src.width)
        val bottom = (bbox.bottom + dyBottom).coerceIn(top + 1, src.height)
        val crop = Bitmap.createBitmap(src, left, top, right - left, bottom - top)
        val ratio = ((right - left) * (bottom - top)).toDouble() / (src.width * src.height).toDouble()
        return FaceCrop(crop, Rect(left, top, right, bottom), ratio)
    }
    fun resizeMax(src: Bitmap, maxSide: Int = 900): Bitmap {
        val m = max(src.width, src.height)
        if (m <= maxSide) return src
        val scale = maxSide.toDouble() / m.toDouble()
        return Bitmap.createScaledBitmap(src, (src.width * scale).roundToInt().coerceAtLeast(1), (src.height * scale).roundToInt().coerceAtLeast(1), true)
    }
    fun rgbToGray(r: Int, g: Int, b: Int) = 0.299 * r + 0.587 * g + 0.114 * b
    fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray { val hsv = FloatArray(3); Color.RGBToHSV(r, g, b, hsv); return hsv }
    fun rgbToLab(r0: Int, g0: Int, b0: Int): DoubleArray {
        fun pivotRgb(n: Double): Double { val v = n / 255.0; return if (v > 0.04045) ((v + 0.055) / 1.055).pow(2.4) else v / 12.92 }
        val r = pivotRgb(r0.toDouble()) * 100.0; val g = pivotRgb(g0.toDouble()) * 100.0; val b = pivotRgb(b0.toDouble()) * 100.0
        val x = r * 0.4124 + g * 0.3576 + b * 0.1805; val y = r * 0.2126 + g * 0.7152 + b * 0.0722; val z = r * 0.0193 + g * 0.1192 + b * 0.9505
        fun pivotXyz(n0: Double): Double { return if (n0 > 0.008856) n0.pow(1.0 / 3.0) else (7.787 * n0) + (16.0 / 116.0) }
        val xr = pivotXyz(x / 95.047); val yr = pivotXyz(y / 100.000); val zr = pivotXyz(z / 108.883)
        return doubleArrayOf((116.0 * yr) - 16.0, 500.0 * (xr - yr), 200.0 * (yr - zr))
    }
    fun median(values: MutableList<Double>): Double { if (values.isEmpty()) return 0.0; values.sort(); val n = values.size; return if (n % 2 == 1) values[n / 2] else (values[n / 2 - 1] + values[n / 2]) / 2.0 }
    fun mean(values: List<Double>) = if (values.isEmpty()) 0.0 else values.sum() / values.size
    fun std(values: List<Double>, mean: Double): Double { if (values.isEmpty()) return 0.0; var s = 0.0; for (v in values) { val d = v - mean; s += d * d }; return sqrt(s / values.size) }
    fun levelByRatio(ratio: Double, t1: Double, t2: Double, t3: Double) = when { ratio < t1 -> "无明显"; ratio < t2 -> "轻度"; ratio < t3 -> "中度"; else -> "明显" }
    fun metricScore(level: String) = when (level) { "无明显", "较细腻" -> 90; "轻度", "一般" -> 75; "中度", "偏粗糙" -> 60; "明显", "明显粗糙" -> 40; else -> 60 }
}
