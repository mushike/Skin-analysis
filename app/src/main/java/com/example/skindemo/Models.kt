package com.example.skindemo

import android.graphics.Bitmap
import android.graphics.Rect

data class SkinMetric(val level: String, val score: Int, val valueText: String = "", val description: String = "")
data class QualityInfo(val blurValue: Double, val brightness: Double, val faceAreaRatio: Double, val warnings: List<String>)
data class SkinReport(
    val success: Boolean,
    val message: String,
    val score: Int = 0,
    val level: String = "",
    val quality: QualityInfo? = null,
    val acne: SkinMetric? = null,
    val spots: SkinMetric? = null,
    val redness: SkinMetric? = null,
    val darkCircle: SkinMetric? = null,
    val oil: SkinMetric? = null,
    val texture: SkinMetric? = null,
    val wrinkle: SkinMetric? = null,
    val suggestions: List<String> = emptyList(),
    val faceBitmap: Bitmap? = null,
    val overlayBitmap: Bitmap? = null
)
data class FaceCrop(val bitmap: Bitmap, val rectOnOriginal: Rect, val faceAreaRatio: Double)
data class RectRegion(val name: String, val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    fun contains(x: Int, y: Int, w: Int, h: Int): Boolean {
        val xx = x.toDouble() / w
        val yy = y.toDouble() / h
        return xx >= x1 && xx <= x2 && yy >= y1 && yy <= y2
    }
}
class FaceRegions {
    val forehead = RectRegion("forehead", 0.22, 0.05, 0.78, 0.28)
    val nose = RectRegion("nose", 0.38, 0.30, 0.62, 0.68)
    val leftCheek = RectRegion("left_cheek", 0.10, 0.35, 0.42, 0.72)
    val rightCheek = RectRegion("right_cheek", 0.58, 0.35, 0.90, 0.72)
    val chin = RectRegion("chin", 0.30, 0.70, 0.70, 0.95)
    private val underLeftEye = RectRegion("under_left_eye", 0.18, 0.33, 0.43, 0.48)
    private val underRightEye = RectRegion("under_right_eye", 0.57, 0.33, 0.82, 0.48)
    private val eyeWrinkleLeft = RectRegion("eye_wrinkle_left", 0.08, 0.25, 0.33, 0.47)
    private val eyeWrinkleRight = RectRegion("eye_wrinkle_right", 0.67, 0.25, 0.92, 0.47)
    fun isCheek(x: Int, y: Int, w: Int, h: Int) = leftCheek.contains(x, y, w, h) || rightCheek.contains(x, y, w, h)
    fun isUnderEye(x: Int, y: Int, w: Int, h: Int) = underLeftEye.contains(x, y, w, h) || underRightEye.contains(x, y, w, h)
    fun isTZone(x: Int, y: Int, w: Int, h: Int): Boolean {
        val foreheadCenter = RectRegion("forehead_center", 0.30, 0.05, 0.70, 0.30)
        return foreheadCenter.contains(x, y, w, h) || nose.contains(x, y, w, h)
    }
    fun isWrinkleArea(x: Int, y: Int, w: Int, h: Int) = forehead.contains(x, y, w, h) || eyeWrinkleLeft.contains(x, y, w, h) || eyeWrinkleRight.contains(x, y, w, h)
    fun isMainSkinArea(x: Int, y: Int, w: Int, h: Int) = forehead.contains(x, y, w, h) || nose.contains(x, y, w, h) || leftCheek.contains(x, y, w, h) || rightCheek.contains(x, y, w, h) || chin.contains(x, y, w, h)
}
