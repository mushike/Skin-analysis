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

class OfflineSkinAnalyzer(private val context: Context) {
    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.08f)
            .build()
        FaceDetection.getClient(options)
    }
    suspend fun analyze(bitmap: Bitmap): SkinReport = withContext(Dispatchers.Default) {
        val input = ImageUtils.resizeMax(bitmap, 1400)
        val image = InputImage.fromBitmap(input, 0)
        val faces = try { detector.process(image).await() } catch (e: Exception) {
            return@withContext SkinReport(false, "人脸检测失败：${e.message ?: "unknown"}")
        }
        if (faces.isEmpty()) return@withContext SkinReport(false, "未检测到人脸，请上传清晰、正脸、无遮挡照片。")
        val face = selectLargestFace(faces)
        val crop = ImageUtils.cropFaceWithExpand(input, face.boundingBox, expandRatio = 0.28)
        if (crop.bitmap.width < 120 || crop.bitmap.height < 120) return@withContext SkinReport(false, "人脸区域太小，请上传更清晰、更近的正脸照片。")
        SkinImageAnalyzer.analyzeFace(crop.bitmap, crop.faceAreaRatio)
    }
    fun close() { detector.close() }
    private fun selectLargestFace(faces: List<Face>): Face = faces.maxBy { it.boundingBox.width() * it.boundingBox.height() }
}
