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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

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
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            inputBitmap = bmp
            report = null
            loading = true
            scope.launch {
                report = analyzer.analyze(bmp)
                loading = false
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraLauncher.launch(null)
        }
    }

    fun startCamera() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            cameraLauncher.launch(null)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF7F7FA))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(18.dp))

        // 顶部应用信息卡片
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = Color.White
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 圆形 Logo
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE8DFFF)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "肤",
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF6E56CF)
                    )
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    text = "离线肤质分析",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111111)
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "开发者：Mushike",
                    fontSize = 16.sp,
                    color = Color(0xFF666666)
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "版本：1.1.1",
                    fontSize = 15.sp,
                    color = Color(0xFF888888)
                )

                Spacer(Modifier.height(18.dp))

                Text(
                    text = "基于本地人脸检测、肤质分割与图像分析，照片无需上传服务器，结果仅供护肤参考。",
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = Color(0xFF555555),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )

                Spacer(Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { picker.launch("image/*") },
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF6E56CF)
                        )
                    ) {
                        Text(
                            text = "选择照片",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = { startCamera() },
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text(
                            text = "拍照体验",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF6E56CF)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        Text(
            text = "提示：拍照模式为缩略图，可能影响肤色和色斑判断，建议使用高清照片。",
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = Color(0xFFB45309),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .background(
                    color = Color(0xFFFFF7ED),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )

        Spacer(Modifier.height(16.dp))

        // 隐私说明
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = Color(0xFFF0ECFA)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Text(
                    text = "隐私说明",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF333333)
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "• 全部分析在本地完成\n• 不上传服务器\n• 结果仅供护肤参考，不构成医学诊断",
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    color = Color(0xFF666666)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        if (loading) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = Color(0xFF6E56CF)
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "正在本地分析...",
                        fontSize = 16.sp,
                        color = Color(0xFF555555)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }

        inputBitmap?.let {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "原图",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF222222)
                    )

                    Spacer(Modifier.height(12.dp))

                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = "input",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
        }

        report?.let { r ->
            if (!r.success) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFFFF1F1)
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                ) {
                    Text(
                        text = r.message,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(18.dp)
                    )
                }

                return@let
            }

            // 综合评分卡片
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(
                    containerColor = Color.White
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "综合评分",
                        fontSize = 18.sp,
                        color = Color(0xFF666666)
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = "${r.score}",
                        fontSize = 54.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            r.score >= 85 -> Color(0xFF2E9D5B)
                            r.score >= 70 -> Color(0xFF6E56CF)
                            r.score >= 60 -> Color(0xFFE09A2D)
                            else -> Color(0xFFD84A4A)
                        }
                    )

                    Text(
                        text = "/ 100",
                        fontSize = 18.sp,
                        color = Color(0xFF888888)
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = r.level,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF222222)
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            r.overlayBitmap?.let {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "分析区域示意图",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF222222)
                        )

                        Spacer(Modifier.height(12.dp))

                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "overlay",
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 380.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
            }

            r.quality?.let { q ->
                InfoCard("图片质量") {
                    Text("模糊度：${q.blurValue}")
                    Text("亮度：${q.brightness}")
                    Text("人脸占比：${q.faceAreaRatio}")
                    Text("提示：${q.warnings.joinToString("；")}")
                }
            }

            MetricCard("痘痘/红斑", r.acne)
            MetricCard("色斑/色沉", r.spots)
            MetricCard("泛红", r.redness)
            MetricCard("黑眼圈/眼周暗沉", r.darkCircle)
            MetricCard("油光倾向", r.oil)
            MetricCard("毛孔/纹理粗糙度", r.texture)
            MetricCard("细纹趋势", r.wrinkle)

            InfoCard("建议") {
                r.suggestions.forEach {
                    Text(
                        text = "• $it",
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable fun MetricCard(title: String, metric: SkinMetric?) { if (metric == null) return; InfoCard(title) { Text("等级: ${metric.level}"); Text("分项分: ${metric.score}"); if (metric.valueText.isNotBlank()) Text(metric.valueText); if (metric.description.isNotBlank()) Text(metric.description) } }
@Composable fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) { Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) { Column(Modifier.padding(12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Spacer(Modifier.height(6.dp)); content() } } }
