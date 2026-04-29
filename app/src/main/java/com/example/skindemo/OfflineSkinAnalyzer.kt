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

enum class SkinSegmentBackend {
    MEDIAPIPE,
    BISENET_ONNX,
    NONE
}

class OfflineSkinAnalyzer(
    private val context: Context,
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

    private var skinSegmenter: MediaPipeSkinSegmenter? = null
    private var faceParser: BiseNetFaceParserOnnx? = null
    private var acneDetector: AcneTfliteDetector? = null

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

        val skinMask: Array<BooleanArray>? = createSkinMask(crop.bitmap)

        /*
         * 新增：TFLite 痘痘检测。
         *
         * 如果模型不存在或推理失败，acneResult = null，
         * SkinImageAnalyzer 会回退到原来的颜色规则痘痘判断。
         */
        val acneResult: AcneDetectionResult? = createAcneResult(
            faceBitmap = crop.bitmap,
            skinMask = skinMask
        )

        SkinImageAnalyzer.analyzeFace(
            face = crop.bitmap,
            faceAreaRatio = crop.faceAreaRatio,
            skinMask = skinMask,
            acneResult = acneResult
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

        try {
            acneDetector?.close()
            acneDetector = null
        } catch (_: Exception) {
        }
    }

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

    private fun createAcneResult(
        faceBitmap: Bitmap,
        skinMask: Array<BooleanArray>?
    ): AcneDetectionResult? {
        return try {
            val detector = getAcneDetector()
            detector.detect(faceBitmap, skinMask)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getSkinSegmenter(): MediaPipeSkinSegmenter {
        val current = skinSegmenter
        if (current != null) return current

        val created = MediaPipeSkinSegmenter(
            context = context,
            includeBodySkin = false
        )

        skinSegmenter = created
        return created
    }

    private fun getFaceParser(): BiseNetFaceParserOnnx {
        val current = faceParser
        if (current != null) return current

        val created = BiseNetFaceParserOnnx(
            context = context,
            modelAssetName = "bisenet_face_parsing.onnx",
            inputSize = 512
        )

        faceParser = created
        return created
    }

    private fun getAcneDetector(): AcneTfliteDetector {
        val current = acneDetector
        if (current != null) return current

        val created = AcneTfliteDetector(
            context = context,
            modelAssetName = "acne_float32.tflite",
            inputSize = 640,
            confThreshold = 0.25f,
            iouThreshold = 0.45f,
            maxDetections = 80
        )

        acneDetector = created
        return created
    }

    private fun selectLargestFace(faces: List<Face>): Face {
        return faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
    }
}
