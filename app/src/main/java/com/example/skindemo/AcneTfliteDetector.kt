package com.example.skindemo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

data class AcneBox(
    val rect: RectF,
    val score: Float
)

data class AcneDetectionResult(
    val boxes: List<AcneBox>,
    val mask: Array<BooleanArray>,
    val metric: SkinMetric
)

/**
 * YOLOv8 TFLite 痘痘检测器。
 *
 * 模型：
 *   app/src/main/assets/acne_float32.tflite
 *
 * 推荐导出：
 *   yolo export model=acne.pt format=tflite imgsz=640 nms=False
 *
 * 支持常见输出：
 *   [1, 5, 8400]  -> YOLOv8 单类 detect 输出，xywh + conf
 *   [1, 8400, 5]  -> 部分 TFLite 输出布局
 *   [1, N, 6]     -> 如果导出带 NMS，xyxy + score + class 或类似
 *
 * 当前假设：
 *   只有一个类别：acne
 */
class AcneTfliteDetector(
    private val context: Context,
    private val modelAssetName: String = "acne_float32.tflite",
    private val inputSize: Int = 640,
    private val confThreshold: Float = 0.25f,
    private val iouThreshold: Float = 0.45f,
    private val maxDetections: Int = 80
) : Closeable {

    private val interpreter: Interpreter

    init {
        val options = Interpreter.Options().apply {
            setNumThreads(4)
        }
        interpreter = Interpreter(loadModelFile(modelAssetName), options)
    }

    /**
     * 在裁剪后的人脸图上检测痘痘。
     *
     * skinMask:
     *   建议传入 BiSeNet/MediaPipe 得到的有效皮肤 mask。
     *   如果 box 中心不在 skinMask 内，会被过滤掉。
     */
    fun detect(faceBitmap: Bitmap, skinMask: Array<BooleanArray>? = null): AcneDetectionResult {
        val srcW = faceBitmap.width
        val srcH = faceBitmap.height

        val resized = Bitmap.createScaledBitmap(faceBitmap, inputSize, inputSize, true)
        val input = bitmapToFloatInput(resized)

        val outputTensor = interpreter.getOutputTensor(0)
        val outputShape = outputTensor.shape()
        val outputElementCount = outputShape.fold(1) { acc, v -> acc * v }

        val outputBuffer = ByteBuffer
            .allocateDirect(outputElementCount * 4)
            .order(ByteOrder.nativeOrder())

        interpreter.run(input, outputBuffer)
        outputBuffer.rewind()

        val output = FloatArray(outputElementCount)
        outputBuffer.asFloatBuffer().get(output)

        val rawBoxes = parseYoloOutput(
            output = output,
            shape = outputShape,
            srcW = srcW,
            srcH = srcH
        )

        val skinFiltered = rawBoxes.filter { box ->
            isBoxOnSkin(box.rect, srcW, srcH, skinMask)
        }

        val nmsBoxes = nms(skinFiltered, iouThreshold)
            .sortedByDescending { it.score }
            .take(maxDetections)

        val mask = boxesToMask(nmsBoxes, srcW, srcH)

        val metric = buildMetric(nmsBoxes, srcW, srcH)

        return AcneDetectionResult(
            boxes = nmsBoxes,
            mask = mask,
            metric = metric
        )
    }

    private fun bitmapToFloatInput(bitmap: Bitmap): ByteBuffer {
        val input = ByteBuffer
            .allocateDirect(1 * inputSize * inputSize * 3 * 4)
            .order(ByteOrder.nativeOrder())

        for (y in 0 until inputSize) {
            for (x in 0 until inputSize) {
                val c = bitmap.getPixel(x, y)

                // Ultralytics TFLite 通常使用 RGB 0..1 float32 NHWC
                input.putFloat(Color.red(c) / 255.0f)
                input.putFloat(Color.green(c) / 255.0f)
                input.putFloat(Color.blue(c) / 255.0f)
            }
        }

        input.rewind()
        return input
    }

    private fun parseYoloOutput(
        output: FloatArray,
        shape: IntArray,
        srcW: Int,
        srcH: Int
    ): List<AcneBox> {
        if (shape.size != 3) {
            throw IllegalStateException("暂不支持的 YOLO TFLite 输出 shape=${shape.joinToString()}")
        }

        val d1 = shape[1]
        val d2 = shape[2]

        return when {
            // [1, 5, 8400] 或 [1, C, N]
            d1 <= 20 && d2 > d1 -> {
                parseChannelFirst(output, channels = d1, anchors = d2, srcW = srcW, srcH = srcH)
            }

            // [1, 8400, 5] 或 [1, N, C]
            d2 <= 20 && d1 > d2 -> {
                parseChannelLast(output, anchors = d1, channels = d2, srcW = srcW, srcH = srcH)
            }

            else -> {
                throw IllegalStateException("无法识别 YOLO TFLite 输出 shape=${shape.joinToString()}")
            }
        }
    }

    /**
     * [1, C, N]
     * 单类常见 C=5: cx,cy,w,h,conf
     */
    private fun parseChannelFirst(
        output: FloatArray,
        channels: Int,
        anchors: Int,
        srcW: Int,
        srcH: Int
    ): List<AcneBox> {
        val boxes = ArrayList<AcneBox>()

        for (i in 0 until anchors) {
            val cx = output[0 * anchors + i]
            val cy = output[1 * anchors + i]
            val bw = output[2 * anchors + i]
            val bh = output[3 * anchors + i]

            var score = if (channels >= 5) output[4 * anchors + i] else 0f

            // 多类别时，取第 4 之后最大类别分数。
            if (channels > 5) {
                var maxCls = output[4 * anchors + i]
                for (c in 5 until channels) {
                    maxCls = max(maxCls, output[c * anchors + i])
                }
                score = maxCls
            }

            if (score < confThreshold) continue

            boxes.add(
                makeBoxFromCxCyWh(cx, cy, bw, bh, score, srcW, srcH)
            )
        }

        return boxes
    }

    /**
     * [1, N, C]
     * 单类常见 C=5: cx,cy,w,h,conf
     * 如果 C=6，兼容 xyxy,score,class 或 cxcywh,score,class。
     */
    private fun parseChannelLast(
        output: FloatArray,
        anchors: Int,
        channels: Int,
        srcW: Int,
        srcH: Int
    ): List<AcneBox> {
        val boxes = ArrayList<AcneBox>()

        for (i in 0 until anchors) {
            val base = i * channels

            val v0 = output[base + 0]
            val v1 = output[base + 1]
            val v2 = output[base + 2]
            val v3 = output[base + 3]
            val score = if (channels >= 5) output[base + 4] else 0f

            if (score < confThreshold) continue

            // 通常 YOLO TFLite 是 cxcywh。
            // 如果是带 NMS 的 xyxy，也能通过下面启发式稍微兼容。
            val box = if (v2 > v0 && v3 > v1 && channels >= 6) {
                makeBoxFromXyxy(v0, v1, v2, v3, score, srcW, srcH)
            } else {
                makeBoxFromCxCyWh(v0, v1, v2, v3, score, srcW, srcH)
            }

            boxes.add(box)
        }

        return boxes
    }

    private fun makeBoxFromCxCyWh(
        cxRaw: Float,
        cyRaw: Float,
        wRaw: Float,
        hRaw: Float,
        score: Float,
        srcW: Int,
        srcH: Int
    ): AcneBox {
        val normalized = cxRaw <= 2f && cyRaw <= 2f && wRaw <= 2f && hRaw <= 2f

        val cx = if (normalized) cxRaw * inputSize else cxRaw
        val cy = if (normalized) cyRaw * inputSize else cyRaw
        val bw = if (normalized) wRaw * inputSize else wRaw
        val bh = if (normalized) hRaw * inputSize else hRaw

        val x1 = (cx - bw / 2f) / inputSize * srcW
        val y1 = (cy - bh / 2f) / inputSize * srcH
        val x2 = (cx + bw / 2f) / inputSize * srcW
        val y2 = (cy + bh / 2f) / inputSize * srcH

        return AcneBox(
            rect = RectF(
                x1.coerceIn(0f, srcW.toFloat()),
                y1.coerceIn(0f, srcH.toFloat()),
                x2.coerceIn(0f, srcW.toFloat()),
                y2.coerceIn(0f, srcH.toFloat())
            ),
            score = score
        )
    }

    private fun makeBoxFromXyxy(
        x1Raw: Float,
        y1Raw: Float,
        x2Raw: Float,
        y2Raw: Float,
        score: Float,
        srcW: Int,
        srcH: Int
    ): AcneBox {
        val normalized = x2Raw <= 2f && y2Raw <= 2f

        val x1 = if (normalized) x1Raw * srcW else x1Raw / inputSize * srcW
        val y1 = if (normalized) y1Raw * srcH else y1Raw / inputSize * srcH
        val x2 = if (normalized) x2Raw * srcW else x2Raw / inputSize * srcW
        val y2 = if (normalized) y2Raw * srcH else y2Raw / inputSize * srcH

        return AcneBox(
            rect = RectF(
                x1.coerceIn(0f, srcW.toFloat()),
                y1.coerceIn(0f, srcH.toFloat()),
                x2.coerceIn(0f, srcW.toFloat()),
                y2.coerceIn(0f, srcH.toFloat())
            ),
            score = score
        )
    }

    private fun isBoxOnSkin(
        rect: RectF,
        w: Int,
        h: Int,
        skinMask: Array<BooleanArray>?
    ): Boolean {
        if (skinMask == null) return true

        val cx = ((rect.left + rect.right) / 2f).toInt().coerceIn(0, w - 1)
        val cy = ((rect.top + rect.bottom) / 2f).toInt().coerceIn(0, h - 1)

        if (cy !in skinMask.indices) return false
        if (cx !in skinMask[cy].indices) return false

        return skinMask[cy][cx]
    }

    private fun boxesToMask(
        boxes: List<AcneBox>,
        w: Int,
        h: Int
    ): Array<BooleanArray> {
        val mask = Array(h) { BooleanArray(w) }

        for (box in boxes) {
            val l = box.rect.left.toInt().coerceIn(0, w - 1)
            val t = box.rect.top.toInt().coerceIn(0, h - 1)
            val r = box.rect.right.toInt().coerceIn(l + 1, w)
            val b = box.rect.bottom.toInt().coerceIn(t + 1, h)

            for (y in t until b) {
                for (x in l until r) {
                    mask[y][x] = true
                }
            }
        }

        return mask
    }

    private fun buildMetric(
        boxes: List<AcneBox>,
        w: Int,
        h: Int
    ): SkinMetric {
        val count = boxes.size

        var area = 0.0
        for (b in boxes) {
            area += max(0f, b.rect.width()) * max(0f, b.rect.height())
        }

        val areaRatio = area / max(1.0, (w * h).toDouble())

        val level = when {
            count <= 0 -> "无明显"
            count <= 5 && areaRatio < 0.015 -> "轻度"
            count <= 15 && areaRatio < 0.045 -> "中度"
            else -> "明显"
        }

        return SkinMetric(
            level = level,
            score = ImageUtils.metricScore(level),
            valueText = "数量 ${count}，面积占比 ${roundPercent(areaRatio)}",
            description = "基于 TFLite YOLO 痘痘检测模型"
        )
    }

    private fun nms(
        boxes: List<AcneBox>,
        threshold: Float
    ): List<AcneBox> {
        val sorted = boxes.sortedByDescending { it.score }.toMutableList()
        val keep = ArrayList<AcneBox>()

        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0)
            keep.add(best)

            val iter = sorted.iterator()
            while (iter.hasNext()) {
                val other = iter.next()
                if (iou(best.rect, other.rect) > threshold) {
                    iter.remove()
                }
            }
        }

        return keep
    }

    private fun iou(a: RectF, b: RectF): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)

        val interW = max(0f, right - left)
        val interH = max(0f, bottom - top)
        val inter = interW * interH

        val areaA = max(0f, a.width()) * max(0f, a.height())
        val areaB = max(0f, b.width()) * max(0f, b.height())

        return inter / max(1e-6f, areaA + areaB - inter)
    }

    private fun loadModelFile(assetName: String): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(assetName)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel

        return fileChannel.map(
            FileChannel.MapMode.READ_ONLY,
            fileDescriptor.startOffset,
            fileDescriptor.declaredLength
        )
    }

    override fun close() {
        try {
            interpreter.close()
        } catch (_: Exception) {
        }
    }

    private fun roundPercent(v: Double): String {
        val p = kotlin.math.round(v * 10000.0) / 100.0
        return "$p%"
    }
}
