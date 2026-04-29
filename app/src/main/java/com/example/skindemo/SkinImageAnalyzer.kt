package com.example.skindemo

import android.graphics.*
import kotlin.math.*

object SkinImageAnalyzer {
    private val regions = FaceRegions()
    fun analyzeFace(face: Bitmap, faceAreaRatio: Double): SkinReport {
        val work = ImageUtils.resizeMax(face, 720)
        val quality = analyzeQuality(work, faceAreaRatio)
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
        val ratio=cnt.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.025,0.065,0.12)
        return SkinMetric(level, ImageUtils.metricScore(level), "面积占比 ${pct(ratio)}", "基于皮肤区域暗斑/色沉估计")
    }
    private fun analyzeRedness(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val asv=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ val c=bmp.getPixel(x,y); asv.add(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]) }
        val mean=ImageUtils.mean(asv); val std=ImageUtils.std(asv,mean); val thr=mean+std*0.75; var cnt=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); if(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]>thr) cnt++ }
        val ratio=cnt.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.04,0.10,0.18)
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
        val ratio=shine.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.025,0.08,0.16)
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
        val ratio=edge.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.035,0.07,0.12)
        return SkinMetric(level, ImageUtils.metricScore(level), "线状纹理占比 ${pct(ratio)}", "基于额头/眼周边缘纹理估计细纹趋势")
    }
    private fun analyzeAcne(bmp: Bitmap): SkinMetric {
        val w=bmp.width; val h=bmp.height; val asv=ArrayList<Double>()
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ val c=bmp.getPixel(x,y); asv.add(ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c))[1]) }
        val mean=ImageUtils.mean(asv); val std=ImageUtils.std(asv,mean); val thr=mean+std*1.15; var red=0; var total=0
        for(y in 0 until h) for(x in 0 until w) if(regions.isMainSkinArea(x,y,w,h)){ total++; val c=bmp.getPixel(x,y); val lab=ImageUtils.rgbToLab(Color.red(c),Color.green(c),Color.blue(c)); val hsv=ImageUtils.rgbToHsv(Color.red(c),Color.green(c),Color.blue(c)); if(lab[1]>thr && hsv[1]>0.18f) red++ }
        val ratio=red.toDouble()/max(total,1); val level=ImageUtils.levelByRatio(ratio,0.012,0.035,0.08)
        return SkinMetric(level, ImageUtils.metricScore(level), "红斑占比 ${pct(ratio)}", "基于皮肤区域红色小斑/痘痘倾向估计")
    }
    private fun computeScore(q:QualityInfo,a:SkinMetric,s:SkinMetric,r:SkinMetric,d:SkinMetric,o:SkinMetric,t:SkinMetric,w:SkinMetric): Int { var score=100; fun de(m:SkinMetric,mi:Int,md:Int,se:Int){score-=when(m.level){"轻度","一般"->mi;"中度","偏粗糙"->md;"明显","明显粗糙"->se;else->0}}; de(a,5,13,24); de(s,5,12,20); de(r,4,10,15); de(d,3,7,10); de(o,2,5,8); de(t,4,9,14); de(w,3,7,10); if(q.warnings.any{it!="图片质量基本可用"}) score-=min(8,q.warnings.size*3); return score.coerceIn(0,100) }
    private fun buildSuggestions(a:SkinMetric,s:SkinMetric,r:SkinMetric,d:SkinMetric,o:SkinMetric,t:SkinMetric,w:SkinMetric):List<String>{ val list= mutableListOf<String>(); if(a.level!="无明显") list.add("痘痘/红斑较明显时，建议保持温和清洁，避免频繁刺激皮肤。"); if(s.level=="中度"||s.level=="明显") list.add("色斑/色沉较明显，建议加强防晒，减少炎症后色沉。"); if(r.level=="中度"||r.level=="明显") list.add("泛红较明显，建议减少去角质和刺激性成分，优先修护屏障。"); if(d.level=="中度"||d.level=="明显") list.add("眼周暗沉较明显，建议注意休息、眼周防晒和保湿。"); if(o.level=="中度"||o.level=="明显") list.add("T 区油光较明显，建议保持清洁但避免过度清洁。"); if(t.level=="偏粗糙"||t.level=="明显粗糙") list.add("皮肤纹理偏粗糙，建议加强保湿，避免过度清洁。"); if(w.level=="中度"||w.level=="明显") list.add("细纹趋势较明显，建议加强防晒和保湿。"); if(list.isEmpty()) list.add("整体肤质状态较稳定，建议继续保持温和清洁、保湿和防晒。"); list.add("本结果仅基于普通照片的可见肤质分析，不构成医学诊断。"); return list }
    private fun makeOverlay(bmp:Bitmap):Bitmap{ val out=bmp.copy(Bitmap.Config.ARGB_8888,true); val canvas=Canvas(out); val p=Paint().apply{style=Paint.Style.STROKE; strokeWidth=max(2f,out.width/180f); textSize=max(22f,out.width/24f); isAntiAlias=true}; fun draw(r:RectRegion,c:Int,label:String){ val l=(out.width*r.x1).toFloat(); val t=(out.height*r.y1).toFloat(); val rr=(out.width*r.x2).toFloat(); val b=(out.height*r.y2).toFloat(); p.color=c; canvas.drawRect(l,t,rr,b,p); canvas.drawText(label,l,(t-6f).coerceAtLeast(24f),p)}; draw(regions.forehead,Color.argb(220,60,150,255),"细纹/额头"); draw(regions.nose,Color.argb(220,255,210,60),"油光/毛孔"); draw(regions.leftCheek,Color.argb(220,255,90,90),"色斑/泛红"); draw(regions.rightCheek,Color.argb(220,255,90,90),"色斑/泛红"); draw(regions.chin,Color.argb(220,80,200,120),"下巴"); return out }
    private fun r2(v:Double)=round(v*100.0)/100.0; private fun r4(v:Double)=round(v*10000.0)/10000.0; private fun pct(v:Double)="${r2(v*100.0)}%"
}
