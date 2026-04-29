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

class MediaPipeSkinSegmenter(
    context: Context
) : Closeable {

    private val segmenter: ImageSegmenter

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("selfie_multiclass_256x256.tflite")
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
     * 输出和 faceBitmap 同尺寸的皮肤 mask。
     *
     * selfie_multiclass_256x256 标签：
     * 0 = background
     * 1 = hair
     * 2 = body-skin
     * 3 = face-skin
     * 4 = clothes
     * 5 = others/accessories
     */
    fun segmentFaceSkinMask(faceBitmap: Bitmap): Array<BooleanArray> {
        val mpImage = BitmapImageBuilder(faceBitmap).build()
        val result = segmenter.segment(mpImage)

        val categoryMask = result.categoryMask().orElse(null)
            ?: return Array(faceBitmap.height) { BooleanArray(faceBitmap.width) { true } }

        val maskBuffer: ByteBuffer = ByteBufferExtractor.extract(categoryMask)
        maskBuffer.rewind()

        val maskW = categoryMask.width
        val maskH = categoryMask.height

        val outW = faceBitmap.width
        val outH = faceBitmap.height

        val skinMask = Array(outH) { BooleanArray(outW) }

        for (y in 0 until outH) {
            val my = y * maskH / outH

            for (x in 0 until outW) {
                val mx = x * maskW / outW
                val index = my * maskW + mx

                val label = maskBuffer.get(index).toInt() and 0xFF

                // 重点：只保留 face-skin。
                // 如果你后面发现下巴/脖子附近漏掉，可以临时把 BODY_SKIN 也加进去。
                val isFaceSkin = label == FACE_SKIN

                skinMask[y][x] = isFaceSkin
            }
        }

        return skinMask
    }

    override fun close() {
        segmenter.close()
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