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

/**
 * 皮肤分割后端选择。
 *
 * MEDIAPIPE:
 *   使用 MediaPipe Image Segmenter。
 *   需要：
 *     app/src/main/assets/selfie_multiclass_256x256.tflite
 *     MediaPipeSkinSegmenter.kt
 *     implementation("com.google.mediapipe:tasks-vision:0.10.14")
 *     minSdk >= 24
 *
 * BISENET_ONNX:
 *   使用 BiSeNet Face Parsing ONNX。
 *   需要：
 *     app/src/main/assets/bisenet_face_parsing.onnx
 *     BiseNetFaceParserOnnx.kt
 *     implementation("com.microsoft.onnxruntime:onnxruntime-android:1.25.1")
 *
 * NONE:
 *   不使用模型分割，SkinImageAnalyzer 会回退到规则区域。
 */
enum class SkinSegmentBackend {
    MEDIAPIPE,
    BISENET_ONNX,
    NONE
}

class OfflineSkinAnalyzer(
    private val context: Context,

    /*
     * 在这里切换分割方式：
     *
     * 使用 MediaPipe：
     *   SkinSegmentBackend.MEDIAPIPE
     *
     * 使用 BiSeNet ONNX：
     *   SkinSegmentBackend.BISENET_ONNX
     *
     * 不使用模型，回退规则：
     *   SkinSegmentBackend.NONE
     */
    private val segmentBackend: SkinSegmentBackend = SkinSegmentBackend.BISENET_ONNX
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

    /**
     * MediaPipe 分割器。
     *
     * 只有 segmentBackend == MEDIAPIPE 时才会初始化。
     */
    private var skinSegmenter: MediaPipeSkinSegmenter? = null

    /**
     * BiSeNet ONNX 人脸解析器。
     *
     * 只有 segmentBackend == BISENET_ONNX 时才会初始化。
     */
    private var faceParser: BiseNetFaceParserOnnx? = null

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
         * 这里是 MediaPipe / BiSeNet / NONE 的真正切换点。
         *
         * 注意：
         * SkinImageAnalyzer.kt 必须是支持 skinMask 的版本：
         *
         * fun analyzeFace(
         *     face: Bitmap,
         *     faceAreaRatio: Double,
         *     skinMask: Array<BooleanArray>? = null
         * ): SkinReport
         *
         * 如果 SkinImageAnalyzer 还是旧版，即使这里生成了 skinMask，效果也不会变化。
         */
        val skinMask: Array<BooleanArray>? = createSkinMask(crop.bitmap)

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

        try {
            faceParser?.close()
            faceParser = null
        } catch (_: Exception) {
        }
    }

    /**
     * 根据 segmentBackend 创建 skinMask。
     *
     * 如果模型加载失败 / 推理失败，返回 null。
     * 返回 null 后，SkinImageAnalyzer 会自动回退到规则区域。
     */
    private fun createSkinMask(faceBitmap: Bitmap): Array<BooleanArray>? {
        return try {
            when (segmentBackend) {
                SkinSegmentBackend.MEDIAPIPE -> {
                    val segmenter = getSkinSegmenter()
                    segmenter.segmentFaceSkinMask(faceBitmap)
                }

                SkinSegmentBackend.BISENET_ONNX -> {
                    val parser = getFaceParser()
                    parser.segmentSkinMask(faceBitmap)
                }

                SkinSegmentBackend.NONE -> {
                    null
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getSkinSegmenter(): MediaPipeSkinSegmenter {
        val current = skinSegmenter
        if (current != null) {
            return current
        }

        /*
         * includeBodySkin = false:
         *   只保留 face-skin。
         *
         * 如果绿色皮肤区域漏得比较多，比如下巴/脸颊缺失，
         * 可以改成 true：
         *
         * val created = MediaPipeSkinSegmenter(
         *     context = context,
         *     includeBodySkin = true
         * )
         */
        val created = MediaPipeSkinSegmenter(
            context = context,
            includeBodySkin = false
        )

        skinSegmenter = created
        return created
    }

    private fun getFaceParser(): BiseNetFaceParserOnnx {
        val current = faceParser
        if (current != null) {
            return current
        }

        val created = BiseNetFaceParserOnnx(
            context = context,
            modelAssetName = "bisenet_face_parsing.onnx",
            inputSize = 512
        )

        faceParser = created
        return created
    }

    private fun selectLargestFace(faces: List<Face>): Face {
        return faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
    }
}
