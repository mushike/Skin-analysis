package com.example.skindemo

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class OfflineSkinAnalyzer(
    private val context: Context
) {
    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.08f)
            .build()

        FaceDetection.getClient(options)
    }

    /*
     * MediaPipe Image Segmenter
     *
     * 作用：
     * 1. 对裁剪后的人脸图做人像多类别分割；
     * 2. 取 face-skin 类别作为有效皮肤区域；
     * 3. 传给 SkinImageAnalyzer，避免嘴唇、头发、衣服、背景、轮廓阴影参与分析。
     *
     * 注意：
     * 需要你已经新增 MediaPipeSkinSegmenter.kt；
     * 需要 app/src/main/assets/ 下有：
     *     selfie_multiclass_256x256.tflite
     */
    private var skinSegmenter: MediaPipeSkinSegmenter? = null

    suspend fun analyze(bitmap: Bitmap): SkinReport = withContext(Dispatchers.Default) {
        val input = ImageUtils.resizeMax(bitmap, 1400)
        val image = InputImage.fromBitmap(input, 0)

        val faces = try {
            detector.process(image).await()
        } catch (e: Exception) {
            return@withContext SkinReport(
                success = false,
                message = "人脸检测失败：${e.message ?: "unknown"}"
            )
        }

        if (faces.isEmpty()) {
            return@withContext SkinReport(
                success = false,
                message = "未检测到人脸，请上传清晰、正脸、无遮挡照片。"
            )
        }

        val face = selectLargestFace(faces)

        val crop = try {
            ImageUtils.cropFaceWithExpand(
                src = input,
                bbox = face.boundingBox,
                expandRatio = 0.28
            )
        } catch (e: Exception) {
            return@withContext SkinReport(
                success = false,
                message = "人脸裁剪失败：${e.message ?: "unknown"}"
            )
        }

        if (crop.bitmap.width < 120 || crop.bitmap.height < 120) {
            return@withContext SkinReport(
                success = false,
                message = "人脸区域太小，请上传更清晰、更近的正脸照片。"
            )
        }

        /*
         * 尝试使用 MediaPipe 分割有效皮肤区域。
         *
         * 如果分割失败，不直接让 App 崩溃；
         * 而是 skinMask = null，让 SkinImageAnalyzer 回退到原来的规则区域。
         */
        val skinMask: Array<BooleanArray>? = try {
            val segmenter = getSkinSegmenter()
            segmenter.segmentFaceSkinMask(crop.bitmap)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

        /*
         * 这里要求 SkinImageAnalyzer.kt 已经改成：
         *
         * fun analyzeFace(
         *     face: Bitmap,
         *     faceAreaRatio: Double,
         *     skinMask: Array<BooleanArray>? = null
         * ): SkinReport
         *
         * 如果你还没改 SkinImageAnalyzer.kt，这里会编译报错。
         */
        SkinImageAnalyzer.analyzeFace(
            face = crop.bitmap,
            faceAreaRatio = crop.faceAreaRatio,
            skinMask = skinMask
        )
    }

    fun close() {
        try {
            detector.close()
        } catch (_: Exception) {
        }

        try {
            skinSegmenter?.close()
            skinSegmenter = null
        } catch (_: Exception) {
        }
    }

    private fun getSkinSegmenter(): MediaPipeSkinSegmenter {
        val current = skinSegmenter
        if (current != null) {
            return current
        }

        val created = MediaPipeSkinSegmenter(context)
        skinSegmenter = created
        return created
    }

    private fun selectLargestFace(faces: List<Face>): Face {
        return faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
    }
}
