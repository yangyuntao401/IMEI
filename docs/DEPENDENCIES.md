# 依赖来源与许可证

版本固定在构建文件和 `scripts/setup.ps1` 中。下载包 SHA-256 记录在安装脚本。Maven 构建与运行依赖的具体坐标、许可证和 POM 来源见 [dependencies.tsv](dependencies.tsv)。

| 组件 | 版本 | 来源 | 许可证 |
| --- | --- | --- | --- |
| Microsoft Build of OpenJDK | 17.0.21.1 | [Microsoft OpenJDK](https://learn.microsoft.com/java/openjdk/download) | GPLv2 with Classpath Exception |
| Android Studio | Rabbit 3 Patch 1 / 2026.2.3.7 | [Android Studio](https://developer.android.com/studio) | Android SDK License 及随包许可证 |
| Gradle | 8.11.1 | [Gradle](https://gradle.org/releases/) | Apache 2.0 |
| Android SDK Platform | 35 r02 | [Android SDK](https://developer.android.com/studio) | Android SDK License |
| Android Build Tools | 35.0.0 | [Android SDK](https://developer.android.com/tools/releases/build-tools) | Android SDK License |
| Android Platform Tools | 37.0.4 | [Platform Tools](https://developer.android.com/tools/releases/platform-tools) | Android SDK License 及随包许可证 |
| Android Gradle Plugin | 8.9.2 | [Android Gradle Plugin](https://developer.android.com/build/releases/gradle-plugin) | Apache 2.0 |
| Kotlin / Compose 编译插件 | 2.1.20 | [Kotlin](https://github.com/JetBrains/kotlin) | Apache 2.0 |
| Compose BOM | 2025.04.01 | [AndroidX](https://developer.android.com/develop/ui/compose) | Apache 2.0 |
| Activity Compose | 1.10.1 | [AndroidX](https://developer.android.com/jetpack/androidx/releases/activity) | Apache 2.0 |
| Lifecycle | 2.8.7 | [AndroidX](https://developer.android.com/jetpack/androidx/releases/lifecycle) | Apache 2.0 |
| Media3 | 1.6.1 | [Media3](https://developer.android.com/media/media3) | Apache 2.0 |
| Coroutines | 1.10.1 | [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Apache 2.0 |
| Room | 2.7.1 | [Android Room](https://developer.android.com/training/data-storage/room) | Apache 2.0 |
| KSP | 2.1.20-1.0.32 | [Kotlin Symbol Processing](https://github.com/google/ksp) | Apache 2.0 |
| ML Kit Translation | 17.0.3 | [Google ML Kit](https://developers.google.com/ml-kit/language/translation/android) | [Google ML Kit 条款](https://developers.google.com/ml-kit/terms) |
| ECDICT 精简词典 | commit 39cfb9672c0906b63569e0453c2e6abfb9ab182a | [上游 CSV](https://github.com/skywind3000/ECDICT/blob/39cfb9672c0906b63569e0453c2e6abfb9ab182a/ecdict.csv) | MIT |
| JUnit | 4.13.2 | [JUnit](https://github.com/junit-team/junit4) | EPL 1.0 |
| Sherpa-ONNX Android AAR | 2.0.4 | [发布包](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) | Apache 2.0 及随包第三方许可证 |
| ONNX Runtime | 随 Sherpa-ONNX 2.0.4 AAR | [ONNX Runtime](https://github.com/microsoft/onnxruntime) | MIT 及随包第三方许可证 |
| Zipformer 英语流式模型 | 2023-06-21，int8 | [模型发布](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models)、[训练来源](https://huggingface.co/marcoyang/icefall-libri-giga-pruned-transducer-stateless7-streaming-2023-04-04) | Apache 2.0 |
| Edge-Punct 英语标点模型 | 2024-08-06，int8 | [Sherpa 发布](https://github.com/k2-fsa/sherpa-onnx/releases/tag/punctuation-models)、[模型许可](https://huggingface.co/frankyoujian/Edge-Punct-Casing) | Apache 2.0 |
| 3D-Speaker CAM++ 英语说话人特征模型 | VoxCeleb，16 kHz | [Sherpa 发布](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models)、[3D-Speaker](https://github.com/modelscope/3D-Speaker) | Apache 2.0 |

说话人模型 SHA-256 为 `98DAF9BCF1C8ABF3DB374FEC4C27A5EDA7C58705BB3F180D057B085A72A88BB5`。模型仅在设备本地运行。窗口比较测试可使用 [公开样例](https://github.com/csukuangfj/sr-data/tree/v1.0.0/test/3d-speaker) 和 `scripts/evaluate-speakers.py`，需要上述测试用 Sherpa 和 NumPy。

Debug 测试视频由 Sherpa-ONNX 项目开发期间使用的 whisper.cpp JFK 音频样例生成，音频来源见 [上游样例](https://github.com/ggml-org/whisper.cpp/blob/v1.7.6/samples/jfk.wav)。视频仅用于设备测试。

词典来源文件 SHA-256 为 `D1ECBDF9EE2B920AFB6F430CA6B6BB9F559588CF0DFF86E04BD255F9390843CC`。将 CSV 保存到 `.tools/ecdict.csv` 后，可运行 `python scripts/build-dictionary.py` 重建精简词典。MIT 许可文本随 APK 的 assets 分发。

悬浮窗使用 Android SDK 的 WindowManager、系统授权设置和前台服务，无新增第三方依赖。系统行为见 [悬浮窗权限](https://developer.android.com/reference/android/Manifest.permission#SYSTEM_ALERT_WINDOW) 与 [前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)。

连续语音回归测试的识别轨迹使用桌面版 [sherpa-onnx](https://pypi.org/project/sherpa-onnx/2.0.4/) 和 [sherpa-onnx-core](https://pypi.org/project/sherpa-onnx-core/2.0.4/) 2.0.4（Apache 2.0）、[NumPy](https://pypi.org/project/numpy/2.5.5/) 2.5.5（BSD 3-Clause）生成。它们仅用于本机生成测试数据，未加入 Android 运行依赖。轨迹使用上述 JFK 样例并关闭识别端点检测，保存在 `app/src/test/resources/continuous-speech.tsv`。
