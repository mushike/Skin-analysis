package com.example.skindemo

import android.graphics.*
import kotlin.math.*

object SkinImageAnalyzer {
    private val regions = FaceRegions()
    fun analyzeFace(
        face: Bitmap,
        faceAreaRatio: Double,
        skinMask: Array<BooleanArray>? = null
    ): SkinReport {
        val work = ImageUtils.resizeMax(face, 720)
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
        val acne = analyzeAcne(work); val spots = analyzeSpots(work); val redness = analyzeRedness(work)
        val darkCircle = analyzeDarkCircle(work); val oil = analyzeOil(work); val texture = analyzeTexture(work); val wrinkle = analyzeWrinkle(work)
        val score = computeScore(quality, acne, spots, redness, darkCircle, oil, texture, wrinkle)
        val level = when { score >= 90 -> "肤质较好"; score >= 75 -> "肤质良好"; score >= 60 -> "肤质一般"; else -> "问题较明显" }
        return SkinReport(true, "分析完成", score, level, quality, acne, spots, redness, darkCircle, oil, texture, wrinkle, buildSuggestions(acne, spots, redness, darkCircle, oil, texture, wrinkle), work, makeOverlay(work))
    }
    private fun analyzeQuality(bmp: Bitmap, faceAreaRatio: Double): QualityInfo {
        val w = bmp.width; val h = bmp.height; val gray = Array(h) { DoubleArray(w) }; val vals = ArrayList<Double>(w*h)
        for (y in 0 until h) for (x in 0 until w) { val c = bmp.getPixel(x,y); val g = ImageUtils.rgbToGray(Color.red(c),Color.green(c),Color.blue(c)); gray[y][x]=g; vals.add(g) }
        val brightness = ImageUtils.mean(vals); val lap = ArrayList<Double>()
        for (y in 1 until h-1) for (x in 1 until w-1) lap.add(-4*gray[y][x]+gray[y-1][x]+gray[y+1][x]+gray[y][x-1]+gray[y][x+1])
        val lm = ImageUtils.mean(lap); var varLap=0.0; for(v in lap){ val d=v-lm; varLap+=d*d}; varLap/=max(lap.size,1)
        val warnings= mutableListOf<String>(); if(varLap<45) warnings.add("图片偏模糊"); if(brightness<60) warnings.add("光线偏暗"); if(brightness>210) warnings.add("疑似过曝"); if(faceAreaRatio<0.08) warnings.add("人脸占比偏小"); if(warnings.isEmpty()) warnings.add("图片质量基本可用")
        return QualityInfo(r2(varLap), r2(brightness), r4(faceAreaRatio), warnings)
    }
    private fun analyzeSpots(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val ls=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ val c=bmp.getPixel(x,y); ls.add(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[0]) }
        val med=ImageUtils.median(ls.toMutableList()); val mean=ImageUtils.mean(ls); val std=ImageUtils.std(ls,mean); val thr=med-max(5.0,std*0.55)
        var cnt=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); if(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[0]<thr) cnt++ }
        val ratio=cnt.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.035,0.085,0.15)
        return SkinMetric(level, ImageUtils.metricScore(level), "面积占比 ${pct(ratio)}", "基于皮肤区域暗斑/色沉估计")
    }
    private fun analyzeRedness(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val asv=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ val c=bmp.getPixel(x,y); asv.add(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]) }
        val mean=ImageUtils.mean(asv); val std=ImageUtils.std(asv,mean); val thr=mean+std*0.75; var cnt=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); if(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]>thr) cnt++ }
        val ratio=cnt.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.06,0.15,0.20)
        return SkinMetric(level, ImageUtils.metricScore(level), "面积占比 ${pct(ratio)}", "基于 Lab a* 偏红程度估计")
    }
    private fun analyzeDarkCircle(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val under=ArrayList<Double>(); val cheek=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w){ val c=bmp.getPixel(x,y); val l=ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[0]; if(regions.isUnderEye(x,y,w,h)) under.add(l); if(regions.isCheek(x,y,w,h)) cheek.add(l) }
        val delta=ImageUtils.mean(cheek)-ImageUtils.mean(under); val level=when{delta<4->"无明显"; delta<10->"轻度"; delta<18->"中度"; else->"明显"}
        return SkinMetric(level, ImageUtils.metricScore(level), "亮度差 ${r2(delta)}", "眼下区域相对脸颊亮度差估计")
    }
    private fun analyzeOil(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val vs=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isTZone(x,y,w,h)){ val c=bmp.getPixel(x,y); vs.add(ImageUtils.rgbToHsv(Color.red(c),Color.green(c),Color.blue(c))[2].toDouble()) }
        val mean=ImageUtils.mean(vs); val std=ImageUtils.std(vs,mean); val thr=min(1.0,mean+std*0.8); var shine=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isTZone(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); val hsv=ImageUtils.rgbToHsv(Color.red(c),Color.green(c),Color.blue(c)); if(hsv[2]>thr && hsv[1]<0.38f) shine++ }
        val ratio=shine.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.035,0.09,0.18)
        return SkinMetric(level, ImageUtils.metricScore(level), "高光占比 ${pct(ratio)}", "基于 T 区高亮低饱和区域估计油光")
    }
    private fun analyzeTexture(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val gray=Array(h){DoubleArray(w)}
        for(y in 0 until h) for(x in 0 until w){ val c=bmp.getPixel(x,y); gray[y][x]=ImageUtils.rgbToGray(Color.red(c),Color.green(c),Color.blue(c)) }
        var sum=0.0; var cnt=0
        for(y in 1 until h-1) for(x in 1 until w-1) if(regions.isCheek(x,y,w,h)||regions.nose.contains(x,y,w,h)){ val v=abs(-4*gray[y][x]+gray[y-1][x]+gray[y+1][x]+gray[y][x-1]+gray[y][x+1]); sum+=v; cnt++ }
        val value=sum/max(cnt,1); val level=when{value<4.5->"较细腻"; value<8.0->"一般"; value<13.0->"偏粗糙"; else->"明显粗糙"}
        return SkinMetric(level, ImageUtils.metricScore(level), "纹理值 ${r2(value)}", "基于鼻子/脸颊高频纹理估计")
    }
    private fun analyzeWrinkle(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val gray=Array(h){DoubleArray(w)}
        for(y in 0 until h) for(x in 0 until w){ val c=bmp.getPixel(x,y); gray[y][x]=ImageUtils.rgbToGray(Color.red(c),Color.green(c),Color.blue(c)) }
        var edge=0; var total=0
        for(y in 1 until h-1) for(x in 1 until w-1) if(regions.isWrinkleArea(x,y,w,h)){ total++; val gx=-gray[y-1][x-1]-2*gray[y][x-1]-gray[y+1][x-1]+gray[y-1][x+1]+2*gray[y][x+1]+gray[y+1][x+1]; val gy=-gray[y-1][x-1]-2*gray[y-1][x]-gray[y-1][x+1]+gray[y+1][x-1]+2*gray[y+1][x]+gray[y+1][x+1]; if(sqrt(gx*gx+gy*gy)>62.0) edge++ }
        val ratio=edge.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.045,0.08,0.13)
        return SkinMetric(level, ImageUtils.metricScore(level), "线状纹理占比 ${pct(ratio)}", "基于额头/眼周边缘纹理估计细纹趋势")
    }
    private fun analyzeAcne(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val asv=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ val c=bmp.getPixel(x,y); asv.add(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]) }
        val mean=ImageUtils.mean(asv); val std=ImageUtils.std(asv,mean); val thr=mean+std*1.15; var red=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); val lab=ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c)); val hsv=ImageUtils.rgbToHsv(Color.red(c),Color.green(c),Color.blue(c)); if(lab[1]>thr && hsv[1]>0.18f) red++ }
        val ratio=red.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.022,0.045,0.09)
        return SkinMetric(level, ImageUtils.metricScore(level), "红斑占比 ${pct(ratio)}", "基于皮肤区域红色小斑/痘痘倾向估计")
    }
    private fun computeScore(q:QualityInfo,a:SkinMetric,s:SkinMetric,r:SkinMetric,d:SkinMetric,o:SkinMetric,t:SkinMetric,w:SkinMetric): Int { var score=100; fun de(m:SkinMetric,mi:Int,md:Int,se:Int){score-=when(m.level){"轻度","一般"->mi;"中度","偏粗糙"->md;"明显","明显粗糙"->se;else->0}}; de(a,5,13,24); de(s,5,12,20); de(r,4,10,15); de(d,3,7,10); de(o,2,5,8); de(t,4,9,14); de(w,3,7,10); if(q.warnings.any{it!="图片质量基本可用"}) score-=min(8,q.warnings.size*3); return score.coerceIn(0,100) }
    private fun buildSuggestions(a:SkinMetric,s:SkinMetric,r:SkinMetric,d:SkinMetric,o:SkinMetric,t:SkinMetric,w:SkinMetric):List<String>{ val list= mutableListOf<String>(); if(a.level!="无明显") list.add("痘痘/红斑较明显时，建议保持温和清洁，避免频繁刺激皮肤。"); if(s.level=="中度"||s.level=="明显") list.add("色斑/色沉较明显，建议加强防晒，减少炎症后色沉。"); if(r.level=="中度"||r.level=="明显") list.add("泛红较明显，建议减少去角质和刺激性成分，优先修护屏障。"); if(d.level=="中度"||d.level=="明显") list.add("眼周暗沉较明显，建议注意休息、眼周防晒和保湿。"); if(o.level=="中度"||o.level=="明显") list.add("T 区油光较明显，建议保持清洁但避免过度清洁。"); if(t.level=="偏粗糙"||t.level=="明显粗糙") list.add("皮肤纹理偏粗糙，建议加强保湿，避免过度清洁。"); if(w.level=="中度"||w.level=="明显") list.add("细纹趋势较明显，建议加强防晒和保湿。"); if(list.isEmpty()) list.add("整体肤质状态较稳定，建议继续保持温和清洁、保湿和防晒。"); list.add("本结果仅基于普通照片的可见肤质分析，不构成医学诊断。"); return list }
    private fun makeOverlay(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true)

        // 收集基础统计：L 用于色斑，a* 用于泛红/痘痘，V 用于油光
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

                if (regions.isMainSkinArea(x, y, w, h)) {
                    val lab = ImageUtils.rgbToLab(r, g, b)
                    lValues.add(lab[0])
                    aValues.add(lab[1])
                }

                if (regions.isTZone(x, y, w, h)) {
                    val hsv = ImageUtils.rgbToHsv(r, g, b)
                    tZoneV.add(hsv[2].toDouble())
                }
            }
        }

        val medianL = ImageUtils.median(lValues.toMutableList())
        val meanL = ImageUtils.mean(lValues)
        val stdL = ImageUtils.std(lValues, meanL)

        val meanA = ImageUtils.mean(aValues)
        val stdA = ImageUtils.std(aValues, meanA)

        val meanV = ImageUtils.mean(tZoneV)
        val stdV = ImageUtils.std(tZoneV, meanV)

        // 和你当前分项逻辑保持一致，只是这里用于可视化染色
        val spotThreshold = medianL - max(5.0, stdL * 0.55)
        val rednessThreshold = meanA + stdA * 0.75
        val acneThreshold = meanA + stdA * 1.15
        val oilThreshold = min(1.0, meanV + stdV * 0.8)

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val original = bmp.getPixel(x, y)
                val r = Color.red(original)
                val g = Color.green(original)
                val b = Color.blue(original)

                var result = original

                val isSkin = regions.isMainSkinArea(x, y, w, h)

                // 绿色：有效分析区域
                if (isSkin) {
                    result = blendColor(result, Color.rgb(40, 190, 90), 0.16)
                } else {
                    out.setPixel(x, y, result)
                    continue
                }

                val lab = ImageUtils.rgbToLab(r, g, b)
                val hsv = ImageUtils.rgbToHsv(r, g, b)

                // 棕色：色斑 / 色沉
                val isSpot = lab[0] < spotThreshold

                // 粉色：泛红
                val isRedness = lab[1] > rednessThreshold

                // 红色：痘痘 / 红斑倾向，比泛红更严格
                val isAcne = lab[1] > acneThreshold && hsv[1] > 0.18f

                // 黄色：油光，只在 T 区
                val isOil = regions.isTZone(x, y, w, h) &&
                        hsv[2] > oilThreshold &&
                        hsv[1] < 0.38f

                // 蓝色：细纹，额头 / 眼周强边缘
                var isWrinkle = false
                if (regions.isWrinkleArea(x, y, w, h)) {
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

                    val mag = sqrt(gx * gx + gy * gy)
                    isWrinkle = mag > 62.0
                }

                // 覆盖顺序：绿色底色 -> 棕/粉/黄/蓝 -> 红色最后覆盖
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

    private fun r2(v:Double)=round(v*100.0)/100.0; private fun r4(v:Double)=round(v*10000.0)/10000.0; private fun pct(v:Double)="${r2(v*100.0)}%"
}
