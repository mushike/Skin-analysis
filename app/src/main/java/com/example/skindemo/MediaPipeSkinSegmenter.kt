package com.example.skindemo

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import java.io.Closeable
import java.nio.ByteBuffer

/**
 * MediaPipe Image Segmenter 版皮肤分割。
 *
 * 使用模型：
 *   app/src/main/assets/selfie_multiclass_256x256.tflite
 *
 * selfie_multiclass_256x256 标签：
 *   0 = background
 *   1 = hair
 *   2 = body-skin
 *   3 = face-skin
 *   4 = clothes
 *   5 = others / accessories
 *
 * 当前默认只保留：
 *   3 = face-skin
 *
 * 如果你发现脸颊/下巴漏得比较多，可以把 includeBodySkin 改成 true。
 */
class MediaPipeSkinSegmenter(
    context: Context,
    private val modelAssetName: String = "selfie_multiclass_256x256.tflite",
    private val includeBodySkin: Boolean = false
) : Closeable {

    private val segmenter: ImageSegmenter

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetName)
            .build()

        val options = ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setOutputCategoryMask(true)
            .setOutputConfidenceMasks(false)
            .build()

        segmenter = ImageSegmenter.createFromOptions(context, options)
    }

    /**
     * 返回和 faceBitmap 同尺寸的 Boolean mask。
     *
     * true  = 有效皮肤区域
     * false = 排除区域
     */
    fun segmentFaceSkinMask(faceBitmap: Bitmap): Array<BooleanArray> {
        val mpImage = BitmapImageBuilder(faceBitmap).build()
        val result = segmenter.segment(mpImage)

        val categoryMask = result.categoryMask().orElse(null)
            ?: return fallbackAllFalse(faceBitmap.width, faceBitmap.height)

        val maskBuffer: ByteBuffer = ByteBufferExtractor.extract(categoryMask)
        maskBuffer.rewind()

        val maskW = categoryMask.width
        val maskH = categoryMask.height

        val outW = faceBitmap.width
        val outH = faceBitmap.height

        val skinMask = Array(outH) { BooleanArray(outW) }

        for (y in 0 until outH) {
            val my = (y * maskH / outH).coerceIn(0, maskH - 1)

            for (x in 0 until outW) {
                val mx = (x * maskW / outW).coerceIn(0, maskW - 1)
                val index = my * maskW + mx

                val label = maskBuffer.get(index).toInt() and 0xFF

                val isFaceSkin = label == FACE_SKIN
                val isBodySkin = includeBodySkin && label == BODY_SKIN

                skinMask[y][x] = isFaceSkin || isBodySkin
            }
        }

        return skinMask
    }

    override fun close() {
        try {
            segmenter.close()
        } catch (_: Exception) {
        }
    }

    private fun fallbackAllFalse(w: Int, h: Int): Array<BooleanArray> {
        return Array(h) { BooleanArray(w) { false } }
    }

    companion object {
        private const val BACKGROUND = 0
        private const val HAIR = 1
        private const val BODY_SKIN = 2
        private const val FACE_SKIN = 3
        private const val CLOTHES = 4
        private const val OTHERS = 5
    }
}
