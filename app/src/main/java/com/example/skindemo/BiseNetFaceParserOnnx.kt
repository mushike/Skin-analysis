package com.example.skindemo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * BiSeNet Face Parsing ONNX 人脸解析。
 *
 * 模型文件：
 *   app/src/main/assets/bisenet_face_parsing.onnx
 *
 * 推荐安卓先用：
 *   yakhyo/face-parsing releases 里的 resnet18.onnx
 *   下载后重命名为 bisenet_face_parsing.onnx
 *
 * 输入预处理：
 *   resize 512x512
 *   RGB
 *   ToTensor 0..1
 *   Normalize(mean=[0.485,0.456,0.406], std=[0.229,0.224,0.225])
 *   NCHW [1,3,512,512]
 *
 * 常见输出：
 *   [1,19,512,512]
 *
 * 当前只保留：
 *   1 = skin
 *   10 = nose
 *
 * 这样可以自动排除：
 *   lip / mouth / eyebrow / eye / hair / background / cloth
 */
class BiseNetFaceParserOnnx(
    private val context: Context,
    private val modelAssetName: String = "bisenet_face_parsing.onnx",
    private val inputSize: Int = 512
) : Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    private val inputName: String

    init {
        val modelFile = copyAssetToCache(modelAssetName)

        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        session = env.createSession(modelFile.absolutePath, opts)
        inputName = session.inputNames.first()
    }

    /**
     * 返回和 faceBitmap 同尺寸的有效皮肤 mask。
     *
     * true  = 参与肤质分析
     * false = 排除
     */
    fun segmentSkinMask(faceBitmap: Bitmap): Array<BooleanArray> {
        val srcW = faceBitmap.width
        val srcH = faceBitmap.height

        val resized = Bitmap.createScaledBitmap(faceBitmap, inputSize, inputSize, true)
        val inputBuffer = preprocessToNchwFloatBuffer(resized)

        val inputTensor = OnnxTensor.createTensor(
            env,
            inputBuffer,
            longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
        )

        inputTensor.use { tensor ->
            session.run(mapOf(inputName to tensor)).use { outputs ->

                /*
                 * 重点修复：
                 *
                 * 不要用：
                 *   val out = outputs[outputName] ?: outputs[0]
                 *   val value = out.value
                 *
                 * 在部分 onnxruntime-android 版本里，outputs[outputName]
                 * 得到的类型不是 OnnxTensor，Kotlin 里会报：
                 *   Unresolved reference: value
                 *
                 * 最稳的是直接取第 0 个输出，并强转成 OnnxTensor。
                 */
                val outputTensor = outputs.get(0) as OnnxTensor
                val outputValue = outputTensor.value

                val mask512 = parseOutputValue(outputValue)

                return resizeMaskNearest(mask512, srcW, srcH)
            }
        }
    }

    /**
     * NCHW float buffer。
     */
    private fun preprocessToNchwFloatBuffer(bitmap: Bitmap): FloatBuffer {
        val size = inputSize * inputSize
        val data = FloatArray(3 * size)

        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)

        var idx = 0
        for (y in 0 until inputSize) {
            for (x in 0 until inputSize) {
                val c = bitmap.getPixel(x, y)

                val r = Color.red(c) / 255.0f
                val g = Color.green(c) / 255.0f
                val b = Color.blue(c) / 255.0f

                data[0 * size + idx] = (r - mean[0]) / std[0]
                data[1 * size + idx] = (g - mean[1]) / std[1]
                data[2 * size + idx] = (b - mean[2]) / std[2]

                idx++
            }
        }

        return FloatBuffer.wrap(data)
    }

    /**
     * 解析 ONNX 输出。
     *
     * 目前重点支持：
     *   [1, 19, H, W]
     *   [19, H, W]
     *
     * 如果你的模型输出是 [1,H,W,19]，后续需要改这里。
     */
    @Suppress("UNCHECKED_CAST")
    private fun parseOutputValue(value: Any): Array<BooleanArray> {
        if (value !is Array<*>) {
            throw IllegalStateException("ONNX 输出不是 Array 类型: ${value.javaClass}")
        }

        val chw: Array<Array<FloatArray>> = when {
            // [1][C][H][W]
            value.isNotEmpty() &&
                    value[0] is Array<*> &&
                    (value[0] as Array<*>).isNotEmpty() &&
                    (value[0] as Array<*>)[0] is Array<*> -> {
                value[0] as Array<Array<FloatArray>>
            }

            // [C][H][W]
            value.isNotEmpty() &&
                    value[0] is Array<*> &&
                    (value[0] as Array<*>).isNotEmpty() &&
                    (value[0] as Array<*>)[0] is FloatArray -> {
                value as Array<Array<FloatArray>>
            }

            else -> {
                throw IllegalStateException("无法解析 ONNX 输出数组结构: ${value.javaClass}")
            }
        }

        val numClasses = chw.size
        val outH = chw[0].size
        val outW = chw[0][0].size

        val mask = Array(outH) { BooleanArray(outW) }

        for (y in 0 until outH) {
            for (x in 0 until outW) {
                var bestClass = 0
                var bestScore = -Float.MAX_VALUE

                for (c in 0 until numClasses) {
                    val score = chw[c][y][x]
                    if (score > bestScore) {
                        bestScore = score
                        bestClass = c
                    }
                }

                mask[y][x] = isValidFaceSkinClass(bestClass)
            }
        }

        return mask
    }

    private fun isValidFaceSkinClass(cls: Int): Boolean {
        return cls == CLASS_SKIN || cls == CLASS_NOSE
    }

    private fun resizeMaskNearest(
        mask: Array<BooleanArray>,
        outW: Int,
        outH: Int
    ): Array<BooleanArray> {
        val inH = mask.size
        val inW = if (inH > 0) mask[0].size else 0

        val out = Array(outH) { BooleanArray(outW) }
        if (inW <= 0 || inH <= 0) return out

        for (y in 0 until outH) {
            val sy = (y * inH / max(outH, 1)).coerceIn(0, inH - 1)
            for (x in 0 until outW) {
                val sx = (x * inW / max(outW, 1)).coerceIn(0, inW - 1)
                out[y][x] = mask[sy][sx]
            }
        }

        return out
    }

    private fun copyAssetToCache(assetName: String): File {
        val outFile = File(context.cacheDir, assetName)

        if (outFile.exists() && outFile.length() > 0L) {
            return outFile
        }

        context.assets.open(assetName).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }

        return outFile
    }

    override fun close() {
        try {
            session.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val CLASS_BACKGROUND = 0
        private const val CLASS_SKIN = 1
        private const val CLASS_LEFT_BROW = 2
        private const val CLASS_RIGHT_BROW = 3
        private const val CLASS_LEFT_EYE = 4
        private const val CLASS_RIGHT_EYE = 5
        private const val CLASS_EYEGLASSES = 6
        private const val CLASS_LEFT_EAR = 7
        private const val CLASS_RIGHT_EAR = 8
        private const val CLASS_EARRING = 9
        private const val CLASS_NOSE = 10
        private const val CLASS_MOUTH = 11
        private const val CLASS_UPPER_LIP = 12
        private const val CLASS_LOWER_LIP = 13
        private const val CLASS_NECK = 14
        private const val CLASS_NECKLACE = 15
        private const val CLASS_CLOTH = 16
        private const val CLASS_HAIR = 17
        private const val CLASS_HAT = 18
    }
}
