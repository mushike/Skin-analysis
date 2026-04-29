package com.example.skindemo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var analyzer: OfflineSkinAnalyzer
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        analyzer = OfflineSkinAnalyzer(this)
        setContent { MaterialTheme { SkinDemoScreen(analyzer) } }
    }
    override fun onDestroy() { super.onDestroy(); analyzer.close() }
}

@Composable
fun SkinDemoScreen(analyzer: OfflineSkinAnalyzer) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var inputBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var report by remember { mutableStateOf<SkinReport?>(null) }
    var loading by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val stream = context.contentResolver.openInputStream(uri)
            val bmp = BitmapFactory.decodeStream(stream)
            stream?.close()
            inputBitmap = bmp
            report = null
            loading = true
            scope.launch { report = analyzer.analyze(bmp); loading = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("离线肤质分析 Demo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("基于 ML Kit 人脸检测 + 本地图像算法，不上传服务器。结果仅供护肤参考。")
        Spacer(Modifier.height(16.dp))
        Button(onClick = { picker.launch("image/*") }) { Text("选择照片") }
        Spacer(Modifier.height(16.dp))
        if (loading) { CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text("正在本地分析...") }
        inputBitmap?.let { Text("原图", fontWeight = FontWeight.Bold); Image(it.asImageBitmap(), "input", Modifier.fillMaxWidth().heightIn(max = 360.dp)) }
        report?.let { r ->
            Spacer(Modifier.height(20.dp))
            if (!r.success) { Text(r.message, color = MaterialTheme.colorScheme.error); return@let }
            Text("综合评分：${r.score} / 100", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(r.level, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            r.overlayBitmap?.let { Text("分析区域示意图", fontWeight = FontWeight.Bold); Image(it.asImageBitmap(), "overlay", Modifier.fillMaxWidth().heightIn(max = 360.dp)) }
            r.quality?.let { q -> InfoCard("图片质量") { Text("模糊度: ${q.blurValue}"); Text("亮度: ${q.brightness}"); Text("人脸占比: ${q.faceAreaRatio}"); Text("提示: ${q.warnings.joinToString("；")}") } }
            MetricCard("痘痘/红斑", r.acne); MetricCard("色斑/色沉", r.spots); MetricCard("泛红", r.redness); MetricCard("黑眼圈/眼周暗沉", r.darkCircle); MetricCard("油光倾向", r.oil); MetricCard("毛孔/纹理粗糙度", r.texture); MetricCard("细纹趋势", r.wrinkle)
            InfoCard("建议") { r.suggestions.forEach { Text("• $it"); Spacer(Modifier.height(4.dp)) } }
        }
    }
}

@Composable fun MetricCard(title: String, metric: SkinMetric?) { if (metric == null) return; InfoCard(title) { Text("等级: ${metric.level}"); Text("分项分: ${metric.score}"); if (metric.valueText.isNotBlank()) Text(metric.valueText); if (metric.description.isNotBlank()) Text(metric.description) } }
@Composable fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) { Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) { Column(Modifier.padding(12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Spacer(Modifier.height(6.dp)); content() } } }
