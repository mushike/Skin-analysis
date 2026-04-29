# Android 离线肤质分析 Demo

这是一套完全离线的 Android MVP：

- 不上传服务器
- 不依赖 PyTorch / HuggingFace
- 不需要运行 Python
- 使用 ML Kit bundled Face Detection 检测人脸
- 使用 Kotlin 本地图像算法分析：痘痘/红斑、色斑、泛红、黑眼圈、油光、纹理、细纹、综合评分

## 运行

1. 用 Android Studio 打开本工程
2. 等待 Gradle 同步完成
3. 连接安卓手机
4. Run

## 注意

这版是 Demo 级规则算法，没有移植 Python 版的 HuggingFace face-parsing，也没有移植 YOLO acne.pt。

优点：离线、快速、工程简单、便于手机本地演示。
缺点：没有精确皮肤分割；痘痘只是红斑倾向估计；毛孔/细纹只是纹理趋势；强光、美颜、化妆会影响结果。

## 后续增强

1. 把 acne.pt 转成 TFLite，加入真正的痘痘检测。
2. 训练轻量 face parsing 模型并转 TFLite，替代规则区域。
3. 用真实拍摄数据微调阈值。
