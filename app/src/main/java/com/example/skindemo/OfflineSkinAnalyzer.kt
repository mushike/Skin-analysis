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
     * 需要：
     *   1. app/src/main/assets/selfie_multiclass_256x256.tflite
     *   2. MediaPipeSkinSegmenter.kt
     *   3. build.gradle.kts 里添加 tasks-vision 依赖
     *   4. minSdk >= 24
     *
     * 如果分割失败，skinMask = null，SkinImageAnalyzer 会回退规则版。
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
         * 重点：
         * 这一步生成 MediaPipe skinMask。
         * 然后传给 SkinImageAnalyzer.analyzeFace(..., skinMask)。
         *
         * 你必须确认 SkinImageAnalyzer.kt 已经是支持 skinMask 的版本，
         * 否则 MediaPipe 虽然运行了，也不会改变分析结果。
         */
        val skinMask: Array<BooleanArray>? = try {
            val segmenter = getSkinSegmenter()
            segmenter.segmentFaceSkinMask(crop.bitmap)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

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
        if (current != null) return current

        /*
         * includeBodySkin = false:
         *   只保留 face-skin。
         *
         * 如果绿色皮肤区域漏得比较多，比如下巴/脸颊缺失，
         * 可以改成 true：
         *   MediaPipeSkinSegmenter(context, includeBodySkin = true)
         */
        val created = MediaPipeSkinSegmenter(
            context = context,
            includeBodySkin = false
        )

        skinSegmenter = created
        return created
    }

    private fun selectLargestFace(faces: List<Face>): Face {
        return faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
    }
}
