package com.example.skindemo

import android.graphics.*
import kotlin.math.*

object SkinImageAnalyzer {
    private val regions = FaceRegions()

    fun analyzeFace(
        face: Bitmap,
        faceAreaRatio: Double,
        skinMask: Array<BooleanArray>? = null,
        acneResult: AcneDetectionResult? = null
    ): SkinReport {
        val work = ImageUtils.resizeMax(face, 720)

        /*
         * 注意：
         * OfflineSkinAnalyzer 里传进来的 skinMask 通常对应 crop.bitmap 原始尺寸。
         * 这里 work 可能被 resize 到 720，因此必须把 mask 同步缩放到 work 尺寸。
         */
        val workMask = skinMask?.let {
            resizeMaskNearest(it, work.width, work.height)
        }

        val quality = analyzeQuality(work, faceAreaRatio)

        if (quality.blurValue < 35.0) {
            return SkinReport(
                success = false,
                message = "图片较模糊，请上传清晰正脸照片。"
            )
        }

        if (quality.brightness < 45.0) {
            return SkinReport(
                success = false,
                message = "光线较暗，请在自然光下重新拍摄。"
            )
        }

        if (quality.faceAreaRatio < 0.06) {
            return SkinReport(
                success = false,
                message = "人脸占比太小，请上传更近的正脸照片。"
            )
        }

        val workAcneResult = acneResult?.let {
            AcneDetectionResult(
                boxes = it.boxes,
                mask = resizeMaskNearest(it.mask, work.width, work.height),
                metric = it.metric
            )
        }

        val acne = workAcneResult?.metric ?: analyzeAcne(work, workMask)
        val spots = analyzeSpots(work, workMask)
        val redness = analyzeRedness(work, workMask)
        val darkCircle = analyzeDarkCircle(work, workMask)
        val oil = analyzeOil(work, workMask)
        val texture = analyzeTexture(work, workMask)
        val wrinkle = analyzeWrinkle(work, workMask)

        val score = computeScore(quality, acne, spots, redness, darkCircle, oil, texture, wrinkle)

        val level = when {
            score >= 90 -> "肤质较好"
            score >= 75 -> "肤质良好"
            score >= 60 -> "肤质一般"
            else -> "问题较明显"
        }

        return SkinReport(
            success = true,
            message = "分析完成",
            score = score,
            level = level,
            quality = quality,
            acne = acne,
            spots = spots,
            redness = redness,
            darkCircle = darkCircle,
            oil = oil,
            texture = texture,
            wrinkle = wrinkle,
            suggestions = buildSuggestions(acne, spots, redness, darkCircle, oil, texture, wrinkle),
            faceBitmap = work,
            overlayBitmap = makeOverlay(
                bmp = work,
                skinMask = workMask,
                acneMask = workAcneResult?.mask
            )
        )
    }

    // ============================================================
    // 有效区域判断
    // ============================================================

    private fun isInnerFaceArea(x: Int, y: Int, w: Int, h: Int): Boolean {
        val nx = (x + 0.5) / w.toDouble()
        val ny = (y + 0.5) / h.toDouble()

        val cx = 0.50
        val cy = 0.52
        val rx = 0.43
        val ry = 0.48

        val dx = (nx - cx) / rx
        val dy = (ny - cy) / ry
        return dx * dx + dy * dy <= 1.0
    }

    private fun isMouthArea(x: Int, y: Int, w: Int, h: Int): Boolean {
        val nx = (x + 0.5) / w.toDouble()
        val ny = (y + 0.5) / h.toDouble()

        val cx = 0.50
        val cy = 0.64
        val rx = 0.25
        val ry = 0.12
        val dx = (nx - cx) / rx
        val dy = (ny - cy) / ry

        val inEllipse = dx * dx + dy * dy <= 1.0
        val inRect = nx in 0.26..0.74 && ny in 0.53..0.78

        return inEllipse || inRect
    }

    private fun isEyebrowArea(x: Int, y: Int, w: Int, h: Int): Boolean {
        val nx = (x + 0.5) / w.toDouble()
        val ny = (y + 0.5) / h.toDouble()

        val leftBrow = nx in 0.10..0.46 && ny in 0.17..0.35
        val rightBrow = nx in 0.54..0.90 && ny in 0.17..0.35

        return leftBrow || rightBrow
    }

    private fun isEyeArea(x: Int, y: Int, w: Int, h: Int): Boolean {
        val nx = (x + 0.5) / w.toDouble()
        val ny = (y + 0.5) / h.toDouble()

        val leftEye = nx in 0.14..0.44 && ny in 0.28..0.44
        val rightEye = nx in 0.56..0.86 && ny in 0.28..0.44

        return leftEye || rightEye
    }

    private fun isMaskTrue(mask: Array<BooleanArray>?, x: Int, y: Int): Boolean {
        if (mask == null) return false
        if (y !in mask.indices) return false
        if (x !in mask[y].indices) return false
        return mask[y][x]
    }
    private fun isStableSkinPixel(
        mask: Array<BooleanArray>,
        x: Int,
        y: Int,
        radius: Int = 4,
        minRatio: Double = 0.72
    ): Boolean {
        if (y !in mask.indices || x !in mask[y].indices || !mask[y][x]) return false

        var total = 0
        var count = 0

        val y1 = max(0, y - radius)
        val y2 = min(mask.size - 1, y + radius)

        for (yy in y1..y2) {
            val row = mask[yy]
            val x1 = max(0, x - radius)
            val x2 = min(row.size - 1, x + radius)

            for (xx in x1..x2) {
                total++
                if (row[xx]) count++
            }
        }

        return count.toDouble() / max(total, 1) >= minRatio
    }

    /**
     * 核心：
     * - 有 BiSeNet skinMask 时，优先使用模型 mask；
     * - 没有 mask 或模型失败时，回退到规则版；
     * - 即使有 BiSeNet，也保留嘴唇/眉眼排除，避免类别映射或边缘误差。
     */
    private fun isValidSkinPixel(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        skinMask: Array<BooleanArray>?
    ): Boolean {
        if (skinMask != null) {
            if (!isStableSkinPixel(skinMask, x, y)) return false
//            if (!isMaskTrue(skinMask, x, y)) return false

            // 保底排除。BiSeNet 正常情况下已经排除，但保留更稳。
            if (isMouthArea(x, y, w, h)) return false
            if (isEyebrowArea(x, y, w, h)) return false
            if (isEyeArea(x, y, w, h)) return false

            return true
        }

        // fallback：没有模型时用原来的规则区域
        if (!regions.isMainSkinArea(x, y, w, h)) return false
        if (!isInnerFaceArea(x, y, w, h)) return false
        if (isMouthArea(x, y, w, h)) return false
        if (isEyebrowArea(x, y, w, h)) return false
        if (isEyeArea(x, y, w, h)) return false

        return true
    }

    private fun isValidWrinklePixel(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        skinMask: Array<BooleanArray>?
    ): Boolean {
        if (!regions.isWrinkleArea(x, y, w, h)) return false

        if (skinMask != null) {
            if (!isMaskTrue(skinMask, x, y)) return false
        } else {
            if (!isInnerFaceArea(x, y, w, h)) return false
        }

        if (isMouthArea(x, y, w, h)) return false
        if (isEyebrowArea(x, y, w, h)) return false
        if (isEyeArea(x, y, w, h)) return false

        return true
    }

    // ============================================================
    // 质量检测
    // ============================================================

    private fun analyzeQuality(bmp: Bitmap, faceAreaRatio: Double): QualityInfo {
        val w = bmp.width
        val h = bmp.height
        val gray = Array(h) { DoubleArray(w) }
        val vals = ArrayList<Double>(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                val g = ImageUtils.rgbToGray(Color.red(c), Color.green(c), Color.blue(c))
                gray[y][x] = g
                vals.add(g)
            }
        }

        val brightness = ImageUtils.mean(vals)
        val lap = ArrayList<Double>()

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                lap.add(
                    -4 * gray[y][x] +
                            gray[y - 1][x] +
                            gray[y + 1][x] +
                            gray[y][x - 1] +
                            gray[y][x + 1]
                )
            }
        }

        val lm = ImageUtils.mean(lap)
        var varLap = 0.0
        for (v in lap) {
            val d = v - lm
            varLap += d * d
        }
        varLap /= max(lap.size, 1)

        val warnings = mutableListOf<String>()
        if (varLap < 45) warnings.add("图片偏模糊")
        if (brightness < 60) warnings.add("光线偏暗")
        if (brightness > 210) warnings.add("疑似过曝")
        if (faceAreaRatio < 0.08) warnings.add("人脸占比偏小")
        if (warnings.isEmpty()) warnings.add("图片质量基本可用")

        return QualityInfo(r2(varLap), r2(brightness), r4(faceAreaRatio), warnings)
    }

    // ============================================================
    // 分项分析
    // ============================================================

    private fun analyzeSpots(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val ls = ArrayList<Double>()

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    val c = bmp.getPixel(x, y)
                    ls.add(ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))[0])
                }
            }
        }

        if (ls.size < 50) {
            return SkinMetric("无法判断", 60, "有效皮肤区域过少", "skinMask 过小或模型解析失败")
        }

        val med = ImageUtils.median(ls.toMutableList())
        val mean = ImageUtils.mean(ls)
        val std = ImageUtils.std(ls, mean)
        val thr = med - max(12.0, std * 1.15)

        var cnt = 0
        var total = 0

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    total++
                    val c = bmp.getPixel(x, y)
                    val lab = ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))
                    val hsv = ImageUtils.rgbToHsv(Color.red(c), Color.green(c), Color.blue(c))

                    if (lab[0] < thr && hsv[1] < 0.55f) {
                        cnt++
                    }
                }
            }
        }

        val ratio = cnt.toDouble() / max(total, 1)
        val level = ImageUtils.levelByRatio(ratio, 0.05, 0.14, 0.28)

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "面积占比 ${pct(ratio)}",
            "基于 BiSeNet/规则皮肤区域内暗斑估计"
        )
    }

    private fun analyzeRedness(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val asv = ArrayList<Double>()

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    val c = bmp.getPixel(x, y)
                    asv.add(ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))[1])
                }
            }
        }

        if (asv.size < 50) {
            return SkinMetric("无法判断", 60, "有效皮肤区域过少", "skinMask 过小或模型解析失败")
        }

        val mean = ImageUtils.mean(asv)
        val std = ImageUtils.std(asv, mean)
        val thr = mean + std * 1.35

        var cnt = 0
        var total = 0

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    total++
                    val c = bmp.getPixel(x, y)
                    val lab = ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))
                    val hsv = ImageUtils.rgbToHsv(Color.red(c), Color.green(c), Color.blue(c))

                    if (lab[1] > thr && hsv[1] > 0.14f) {
                        cnt++
                    }
                }
            }
        }

        val ratio = cnt.toDouble() / max(total, 1)
        val level = ImageUtils.levelByRatio(ratio, 0.08, 0.2, 0.34)

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "面积占比 ${pct(ratio)}",
            "基于 BiSeNet/规则皮肤区域内 Lab a* 偏红估计"
        )
    }

    private fun analyzeDarkCircle(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val under = ArrayList<Double>()
        val cheek = ArrayList<Double>()

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                val l = ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))[0]

                if (
                    regions.isUnderEye(x, y, w, h) &&
                    isValidSkinPixel(x, y, w, h, skinMask)
                ) {
                    under.add(l)
                }

                if (regions.isCheek(x, y, w, h) && isValidSkinPixel(x, y, w, h, skinMask)) {
                    cheek.add(l)
                }
            }
        }

        if (under.size < 20 || cheek.size < 20) {
            return SkinMetric("无法判断", 60, "有效区域过少", "眼下或脸颊参考区域不足")
        }

        val delta = ImageUtils.mean(cheek) - ImageUtils.mean(under)
        val level = when {
            delta < 4 -> "无明显"
            delta < 10 -> "轻度"
            delta < 18 -> "中度"
            else -> "明显"
        }

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "亮度差 ${r2(delta)}",
            "眼下区域相对脸颊亮度差估计"
        )
    }

    private fun analyzeOil(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val vs = ArrayList<Double>()

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (regions.isTZone(x, y, w, h) && isValidSkinPixel(x, y, w, h, skinMask)) {
                    val c = bmp.getPixel(x, y)
                    vs.add(ImageUtils.rgbToHsv(Color.red(c), Color.green(c), Color.blue(c))[2].toDouble())
                }
            }
        }

        if (vs.size < 30) {
            return SkinMetric("无法判断", 60, "有效 T 区过少", "skinMask 过小或 T 区不足")
        }

        val mean = ImageUtils.mean(vs)
        val std = ImageUtils.std(vs, mean)
        val thr = min(1.0, mean + std * 0.8)

        var shine = 0
        var total = 0

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (regions.isTZone(x, y, w, h) && isValidSkinPixel(x, y, w, h, skinMask)) {
                    total++
                    val c = bmp.getPixel(x, y)
                    val hsv = ImageUtils.rgbToHsv(Color.red(c), Color.green(c), Color.blue(c))
                    if (hsv[2] > thr && hsv[1] < 0.28f) {
                        shine++
                    }
                }
            }
        }

        val ratio = shine.toDouble() / max(total, 1)
        val level = ImageUtils.levelByRatio(ratio, 0.035, 0.09, 0.18)

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "高光占比 ${pct(ratio)}",
            "基于 T 区皮肤内高亮低饱和区域估计"
        )
    }

    private fun analyzeTexture(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val gray = Array(h) { DoubleArray(w) }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                gray[y][x] = ImageUtils.rgbToGray(Color.red(c), Color.green(c), Color.blue(c))
            }
        }

        var sum = 0.0
        var cnt = 0

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val inTextureArea = regions.isCheek(x, y, w, h) || regions.nose.contains(x, y, w, h)

                if (inTextureArea && isValidSkinPixel(x, y, w, h, skinMask)) {
                    val v = abs(
                        -4 * gray[y][x] +
                                gray[y - 1][x] +
                                gray[y + 1][x] +
                                gray[y][x - 1] +
                                gray[y][x + 1]
                    )
                    sum += v
                    cnt++
                }
            }
        }

        val value = sum / max(cnt, 1)
        val level = when {
            value < 4.5 -> "较细腻"
            value < 8.0 -> "一般"
            value < 13.0 -> "偏粗糙"
            else -> "明显粗糙"
        }

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "纹理值 ${r2(value)}",
            "基于鼻子/脸颊皮肤高频纹理估计"
        )
    }

    private fun analyzeWrinkle(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val gray = Array(h) { DoubleArray(w) }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                gray[y][x] = ImageUtils.rgbToGray(Color.red(c), Color.green(c), Color.blue(c))
            }
        }

        var edge = 0
        var total = 0

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                if (isValidWrinklePixel(x, y, w, h, skinMask)) {
                    total++

                    val gx =
                        -gray[y - 1][x - 1] -
                                2 * gray[y][x - 1] -
                                gray[y + 1][x - 1] +
                                gray[y - 1][x + 1] +
                                2 * gray[y][x + 1] +
                                gray[y + 1][x + 1]

                    val gy =
                        -gray[y - 1][x - 1] -
                                2 * gray[y - 1][x] -
                                gray[y - 1][x + 1] +
                                gray[y + 1][x - 1] +
                                2 * gray[y + 1][x] +
                                gray[y + 1][x + 1]

                    if (sqrt(gx * gx + gy * gy) > 120.0) {
                        edge++
                    }
                }
            }
        }

        val ratio = edge.toDouble() / max(total, 1)
        val level = ImageUtils.levelByRatio(ratio, 0.10, 0.18, 0.30)

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "线状纹理占比 ${pct(ratio)}",
            "基于皮肤 mask 内额头/眼周边缘纹理估计"
        )
    }

    private fun analyzeAcne(bmp: Bitmap, skinMask: Array<BooleanArray>?): SkinMetric {
        val w = bmp.width
        val h = bmp.height
        val asv = ArrayList<Double>()

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    val c = bmp.getPixel(x, y)
                    asv.add(ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))[1])
                }
            }
        }

        if (asv.size < 50) {
            return SkinMetric("无法判断", 60, "有效皮肤区域过少", "skinMask 过小或模型解析失败")
        }

        val mean = ImageUtils.mean(asv)
        val std = ImageUtils.std(asv, mean)
        val thr = mean + std * 1.45

        var red = 0
        var total = 0

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    total++

                    val c = bmp.getPixel(x, y)
                    val lab = ImageUtils.rgbToLab(Color.red(c), Color.green(c), Color.blue(c))
                    val hsv = ImageUtils.rgbToHsv(Color.red(c), Color.green(c), Color.blue(c))

                    if (lab[1] > thr && hsv[1] > 0.25f) {
                        red++
                    }
                }
            }
        }

        val ratio = red.toDouble() / max(total, 1)
        val level = ImageUtils.levelByRatio(ratio, 0.022, 0.045, 0.09)

        return SkinMetric(
            level,
            ImageUtils.metricScore(level),
            "红斑占比 ${pct(ratio)}",
            "基于皮肤 mask 内红色小斑/痘痘倾向估计"
        )
    }

    // ============================================================
    // 评分与建议
    // ============================================================

    private fun computeScore(
        q: QualityInfo,
        a: SkinMetric,
        s: SkinMetric,
        r: SkinMetric,
        d: SkinMetric,
        o: SkinMetric,
        t: SkinMetric,
        w: SkinMetric
    ): Int {
        var score = 100

        fun de(m: SkinMetric, mi: Int, md: Int, se: Int) {
            score -= when (m.level) {
                "轻度", "一般" -> mi
                "中度", "偏粗糙" -> md
                "明显", "明显粗糙" -> se
                else -> 0
            }
        }

//        de(a, 5, 10, 20)   // 痘痘/红斑
//        de(s, 5, 10, 20)   // 色斑/色沉
//        de(t, 5, 10, 20)   // 毛孔/纹理
//        de(r, 5, 10, 20)    // 泛红
//        de(w, 5, 10, 20)    // 细纹
//        de(d, 5, 10, 20)    // 黑眼圈
//        de(o, 5, 10, 20)     // 油光

        de(a, 6, 14, 26)   // 痘痘/红斑
        de(s, 5, 12, 23)   // 色斑/色沉
        de(t, 4, 10, 20)   // 毛孔/纹理
        de(r, 3, 9, 17)    // 泛红
        de(w, 3, 7, 14)    // 细纹
        de(d, 2, 6, 11)    // 黑眼圈
        de(o, 1, 4, 8)     // 油光

        if (q.warnings.any { it != "图片质量基本可用" }) {
            score -= min(8, q.warnings.size * 3)
        }

        return score.coerceIn(0, 100)
    }

    private fun buildSuggestions(
        a: SkinMetric,
        s: SkinMetric,
        r: SkinMetric,
        d: SkinMetric,
        o: SkinMetric,
        t: SkinMetric,
        w: SkinMetric
    ): List<String> {
        val list = mutableListOf<String>()

        if (a.level != "无明显") {
            list.add("痘痘/红斑较明显时，建议保持温和清洁，避免频繁刺激皮肤。")
        }

        if (s.level == "中度" || s.level == "明显") {
            list.add("色斑/色沉较明显，建议加强防晒，减少炎症后色沉。")
        }

        if (r.level == "中度" || r.level == "明显") {
            list.add("泛红较明显，建议减少去角质和刺激性成分，优先修护屏障。")
        }

        if (d.level == "中度" || d.level == "明显") {
            list.add("眼周暗沉较明显，建议注意休息、眼周防晒和保湿。")
        }

        if (o.level == "中度" || o.level == "明显") {
            list.add("T 区油光较明显，建议保持清洁但避免过度清洁。")
        }

        if (t.level == "偏粗糙" || t.level == "明显粗糙") {
            list.add("皮肤纹理偏粗糙，建议加强保湿，避免过度清洁。")
        }

        if (w.level == "中度" || w.level == "明显") {
            list.add("细纹趋势较明显，建议加强防晒和保湿。")
        }

        if (list.isEmpty()) {
            list.add("整体肤质状态较稳定，建议继续保持温和清洁、保湿和防晒。")
        }

        list.add("本结果仅基于普通照片的可见肤质分析，不构成医学诊断。")
        return list
    }

    // ============================================================
    // 可视化叠加图
    // ============================================================

    private fun makeOverlay(
        bmp: Bitmap,
        skinMask: Array<BooleanArray>?,
        acneMask: Array<BooleanArray>? = null
    ): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true)

        val lValues = ArrayList<Double>()
        val aValues = ArrayList<Double>()
        val tZoneV = ArrayList<Double>()
        val gray = Array(h) { DoubleArray(w) }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)

                gray[y][x] = ImageUtils.rgbToGray(r, g, b)

                if (isValidSkinPixel(x, y, w, h, skinMask)) {
                    val lab = ImageUtils.rgbToLab(r, g, b)
                    lValues.add(lab[0])
                    aValues.add(lab[1])
                }

                if (regions.isTZone(x, y, w, h) && isValidSkinPixel(x, y, w, h, skinMask)) {
                    val hsv = ImageUtils.rgbToHsv(r, g, b)
                    tZoneV.add(hsv[2].toDouble())
                }
            }
        }

        val medianL = ImageUtils.median(lValues.toMutableList())
        val meanL = ImageUtils.mean(lValues)
        val stdL = ImageUtils.std(lValues, meanL)
        val spotThreshold = medianL - max(12.0, stdL * 1.15)

        val meanA = ImageUtils.mean(aValues)
        val stdA = ImageUtils.std(aValues, meanA)
        val rednessThreshold = meanA + stdA * 1.35
        val acneThreshold = meanA + stdA * 1.45

        val meanV = ImageUtils.mean(tZoneV)
        val stdV = ImageUtils.std(tZoneV, meanV)
        val oilThreshold = min(1.0, meanV + stdV * 0.8)

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val original = bmp.getPixel(x, y)
                val r = Color.red(original)
                val g = Color.green(original)
                val b = Color.blue(original)

                var result = original

                val isSkin = isValidSkinPixel(x, y, w, h, skinMask)

                if (isSkin) {
                    result = blendColor(result, Color.rgb(40, 190, 90), 0.16)
                }

                if (!isSkin) {
                    out.setPixel(x, y, result)
                    continue
                }

                val lab = ImageUtils.rgbToLab(r, g, b)
                val hsv = ImageUtils.rgbToHsv(r, g, b)

                val isSpot = lab[0] < spotThreshold && hsv[1] < 0.55f
                val isRedness = lab[1] > rednessThreshold && hsv[1] > 0.14f
                val isAcne = if (acneMask != null) {
                    y in acneMask.indices &&
                            x in acneMask[y].indices &&
                            acneMask[y][x]
                } else {
                    lab[1] > acneThreshold && hsv[1] > 0.25f
                }
                val isOil = regions.isTZone(x, y, w, h) &&
                        hsv[2] > oilThreshold &&
                        hsv[1] < 0.28f

                var isWrinkle = false

                if (isValidWrinklePixel(x, y, w, h, skinMask)) {
                    val gx =
                        -gray[y - 1][x - 1] -
                                2 * gray[y][x - 1] -
                                gray[y + 1][x - 1] +
                                gray[y - 1][x + 1] +
                                2 * gray[y][x + 1] +
                                gray[y + 1][x + 1]

                    val gy =
                        -gray[y - 1][x - 1] -
                                2 * gray[y - 1][x] -
                                gray[y - 1][x + 1] +
                                gray[y + 1][x - 1] +
                                2 * gray[y + 1][x] +
                                gray[y + 1][x + 1]

                    isWrinkle = sqrt(gx * gx + gy * gy) > 120.0
                }

                if (isSpot) {
                    result = blendColor(result, Color.rgb(150, 85, 35), 0.48)
                }

                if (isRedness) {
                    result = blendColor(result, Color.rgb(255, 90, 150), 0.42)
                }

                if (isOil) {
                    result = blendColor(result, Color.rgb(255, 220, 50), 0.52)
                }

                if (isWrinkle) {
                    result = blendColor(result, Color.rgb(60, 145, 255), 0.50)
                }

                if (isAcne) {
                    result = blendColor(result, Color.rgb(255, 35, 35), 0.58)
                }

                out.setPixel(x, y, result)
            }
        }

        drawLegend(out)
        return out
    }

    private fun blendColor(base: Int, overlay: Int, alpha: Double): Int {
        val a = alpha.coerceIn(0.0, 1.0)

        val br = Color.red(base)
        val bg = Color.green(base)
        val bb = Color.blue(base)

        val or = Color.red(overlay)
        val og = Color.green(overlay)
        val ob = Color.blue(overlay)

        val r = (br * (1.0 - a) + or * a).toInt().coerceIn(0, 255)
        val g = (bg * (1.0 - a) + og * a).toInt().coerceIn(0, 255)
        val b = (bb * (1.0 - a) + ob * a).toInt().coerceIn(0, 255)

        return Color.rgb(r, g, b)
    }

    private fun drawLegend(bmp: Bitmap) {
        val canvas = Canvas(bmp)

        val paint = Paint().apply {
            isAntiAlias = true
            textSize = max(22f, bmp.width / 28f)
            style = Paint.Style.FILL
        }

        val items = listOf(
            Pair(Color.rgb(40, 190, 90), "有效区域"),
            Pair(Color.rgb(255, 35, 35), "痘痘/红斑"),
            Pair(Color.rgb(150, 85, 35), "色斑/色沉"),
            Pair(Color.rgb(255, 90, 150), "泛红"),
            Pair(Color.rgb(255, 220, 50), "油光"),
            Pair(Color.rgb(60, 145, 255), "细纹")
        )

        val pad = max(8f, bmp.width / 90f)
        val box = max(18f, bmp.width / 42f)
        val rowH = box + pad

        val x = pad
        var y = pad + box

        val bgPaint = Paint().apply {
            color = Color.argb(130, 0, 0, 0)
            style = Paint.Style.FILL
        }

        val bgW = bmp.width * 0.58f
        val bgH = rowH * items.size + pad

        canvas.drawRoundRect(
            x - pad / 2,
            pad / 2,
            x + bgW,
            pad / 2 + bgH,
            12f,
            12f,
            bgPaint
        )

        for ((color, label) in items) {
            paint.color = color
            canvas.drawRect(x, y - box, x + box, y, paint)

            paint.color = Color.WHITE
            canvas.drawText(label, x + box + pad, y - 3f, paint)

            y += rowH
        }
    }

    // ============================================================
    // mask 工具
    // ============================================================

    private fun resizeMaskNearest(
        src: Array<BooleanArray>,
        outW: Int,
        outH: Int
    ): Array<BooleanArray> {
        val inH = src.size
        val inW = if (inH > 0) src[0].size else 0

        val out = Array(outH) { BooleanArray(outW) }

        if (inW <= 0 || inH <= 0) {
            return out
        }

        for (y in 0 until outH) {
            val sy = (y * inH / max(outH, 1)).coerceIn(0, inH - 1)

            for (x in 0 until outW) {
                val sx = (x * inW / max(outW, 1)).coerceIn(0, inW - 1)
                out[y][x] = src[sy][sx]
            }
        }

        return out
    }

    private fun r2(v: Double) = round(v * 100.0) / 100.0
    private fun r4(v: Double) = round(v * 10000.0) / 10000.0
    private fun pct(v: Double) = "${r2(v * 100.0)}%"
}
