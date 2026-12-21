# Android 英语沉浸式学习助手

## 技术架构设计文档 V1.0

**项目类型：** Android 原生应用  
**开发语言：** Kotlin  
**UI 框架：** Jetpack Compose  
**目标平台：** Android 10 及以上（初期）  
**开发方式：** AI 辅助开发  
**开发原则：** 本地优先、低成本、模块化、先验证技术再扩展。

---

# 一、项目目标

开发一款 Android 英语沉浸式学习助手。

用户在使用其他应用观看英语视频或收听英语音频时，可以通过悬浮球手动启动学习模式，不需要退出原来的应用，也不需要导入视频。

第一版支持：

- YouTube

- Telegram

- 抖音

- X

- 手机本地视频和音频

核心功能：

1. 英语语音识别。

2. 英文字幕与中文字幕。

3. 逐句切分。

4. 逐句自动暂停。

5. 单句重复播放。

6. 调整播放速度。

7. 点击单词查看解释。

8. 收藏生词。

9. 本地学习记录。

注意：第三方应用的音频捕获和播放控制存在 Android 系统及应用自身限制。不能保证所有应用均能实现完整功能。必须通过真机测试确定兼容性。

# 二、产品设计原则

1. 不改变用户原本的观看习惯。

2. 不要求用户复制视频链接或导入视频。

3. 用户主动点击悬浮球才启动学习。

4. 不学习时不持续监听其他应用音频。

5. 学习界面保持简洁，不堆叠功能。

6. 优先使用免费、开源、本地运行的技术。

7. 学习引擎与不同平台的接入模块分离。

8. 不为了追求功能数量牺牲使用体验。

# 三、整体技术架构

采用分层架构。

## 3.1 Presentation Layer

负责用户界面。

技术：

- Kotlin

- Jetpack Compose

- Android WindowManager

功能：

- 主界面

- 悬浮球

- 悬浮字幕面板

- 逐句控制面板

- 单词详情

- 生词本

- 设置页面

## 3.2 Audio Layer

负责音频输入。

技术：

- MediaProjection

- AudioPlaybackCapture

- AudioRecord

- Media3 ExoPlayer

功能：

- 系统播放音频捕获

- 本地音频读取

- 音频缓冲

- 音频格式转换

- 音频输入管理

外部音频捕获需要用户授权，并遵守 Android AudioPlaybackCapture 的限制。

## 3.3 Speech Engine

负责英语语音识别。

首选技术：

- whisper.cpp

- Sherpa-ONNX

- Silero VAD

第一阶段只实现一种识别引擎，优先评估 whisper.cpp。

功能：

- 英语语音转文字

- 语音活动检测

- 识别结果分段

- 时间戳生成

- 识别结果缓存

## 3.4 Sentence Engine

负责句子处理。

功能：

- 识别完整句子

- 句子边界判断

- 句子时间轴计算

- 句子播放控制

- 单句循环

- 上一句和下一句

不能单纯依赖固定时间长度切分句子。

应综合：

- 语音停顿

- ASR 标点

- 识别结果时间戳

- VAD 检测结果

## 3.5 Translation Engine

负责翻译和词汇解释。

第一阶段：

- Google ML Kit Translation 或其他可用翻译方案。

- 英文原文保留。

- 中文翻译。

- 单词词性及释义。

- 常用搭配和例句。

翻译应异步执行，不得阻塞音频播放和字幕展示。

## 3.6 Learning Engine

负责学习逻辑。

功能：

- 句子学习状态

- 生词收藏

- 词汇复习

- 学习历史

- 用户学习设置

## 3.7 Storage Layer

技术：

- Room

- DataStore

本地保存：

- 生词

- 句子

- 翻译

- 学习记录

- 用户设置

第一版不要求账号系统和云端服务器。

# 四、技术选型

| 模块         | 技术                                     |
| ---------- | -------------------------------------- |
| 编程语言       | Kotlin                                 |
| UI         | Jetpack Compose                        |
| Android 架构 | MVVM                                   |
| 依赖注入       | Hilt                                   |
| 异步任务       | Kotlin Coroutines                      |
| 音频捕获       | MediaProjection / AudioPlaybackCapture |
| 音频处理       | AudioRecord                            |
| 本地播放器      | AndroidX Media3                        |
| 语音识别       | whisper.cpp                            |
| 实时识别备选     | Sherpa-ONNX                            |
| 语音检测       | Silero VAD                             |
| 翻译         | ML Kit / 可替换翻译服务                       |
| 数据库        | Room                                   |
| 设置         | DataStore                              |
| 后台任务       | Foreground Service / WorkManager       |
| 播放控制       | MediaSession / AccessibilityService    |

# 五、模块划分

建议采用以下项目结构：

app/

- 主应用入口

- 权限管理

- 页面导航

core/

- 公共数据模型

- 公共接口

- 工具类

audio/

- AudioCaptureManager

- AudioBuffer

- AudioFormatConverter

speech/

- SpeechRecognizer

- WhisperEngine

- VadEngine

sentence/

- SentenceSegmenter

- SentenceTimeline

- SentenceController

translation/

- TranslationService

- DictionaryService

floating/

- FloatingBallService

- FloatingSubtitleView

- FloatingControlPanel

learning/

- LearningSession

- VocabularyManager

- ReviewManager

integration/

- MediaSessionController

- AccessibilityController

- ExternalAppAdapter

player/

- LocalMediaPlayer

- LocalPlaybackController

data/

- Room Database

- Repository

- DataStore

注意：第一阶段不必一次建立所有文件。按照开发任务逐步创建。

# 六、核心数据结构

## 6.1 Sentence

每个句子需要包含：

- id

- originalText

- translatedText

- startTime

- endTime

- confidence

- sourceId

时间单位统一使用毫秒。

## 6.2 Vocabulary

每个单词包含：

- id

- word

- phonetic

- partOfSpeech

- definition

- example

- translation

- sourceSentence

- createdAt

- reviewStatus

## 6.3 LearningSession

每次学习包含：

- sessionId

- sourceType

- startTime

- endTime

- totalSentences

- completedSentences

- savedWords

# 七、核心工作流程

## 7.1 本地视频流程

用户选择视频。

→ Media3 播放视频。

→ 提取音频。

→ VAD 检测语音。

→ ASR 识别英语。

→ Sentence Engine 切分句子。

→ Translation Engine 翻译。

→ 显示双语字幕。

→ 播放到句子结束时自动暂停。

→ 用户重复、继续或查看单词。

这是第一阶段的主要实现目标。

## 7.2 外部应用流程

用户打开 YouTube、Telegram、抖音或 X。

→ 点击悬浮球。

→ 用户授权系统音频捕获。

→ AudioPlaybackCapture 尝试捕获播放音频。

→ ASR 实时识别。

→ Sentence Engine 生成句子和时间轴。

→ 悬浮窗显示双语字幕。

→ 尝试通过 MediaSession 控制播放。

如果目标应用不允许音频捕获或不响应播放控制，应显示明确的兼容性提示。

不能将无法暂停的视频伪装成已经支持自动暂停。

# 八、逐句精听逻辑

定义学习模式：

1. Normal Mode：正常播放。

2. Listening Mode：逐句精听。

3. Repeat Mode：重复当前句子。

逐句精听状态：

WAITING  
→ PLAYING_SENTENCE  
→ SENTENCE_FINISHED  
→ PAUSED  
→ REPEAT 或 NEXT_SENTENCE

用户操作：

- 重复：重新播放当前句子。

- 上一句：返回上一句。

- 下一句：进入下一句。

- 显示翻译：显示中文。

- 查看单词：打开词汇解释。

本地播放器应通过精确时间轴实现暂停和跳转。

外部播放器仅在支持媒体控制时执行相应操作。

# 九、Android 权限与限制

需要研究和申请：

1. 悬浮窗权限。

2. MediaProjection 音频捕获授权。

3. Foreground Service 相关权限。

4. 通知权限。

5. 本地文件读取权限。

6. 必要时使用 AccessibilityService。

重要限制：

- Android 10 及以上支持 AudioPlaybackCapture，但不是所有音频源都允许捕获。

- MediaProjection 必须遵守系统授权与会话生命周期。

- 第三方 App 可以拒绝音频捕获。

- MediaSession 控制能力取决于第三方播放器实现。

- AccessibilityService 不应作为绕过应用安全限制的工具。

- 不得未经用户明确授权持续监听音频。

# 十、开发阶段

## Phase 1：本地视频 MVP

目标：证明英语学习引擎可运行。

任务：

1. 创建 Android 项目。

2. 集成 Media3。

3. 实现本地视频播放。

4. 集成 Whisper。

5. 输出英文识别文本。

6. 获取句子时间轴。

7. 实现逐句暂停。

8. 实现单句重复。

9. 实现基本字幕界面。

验收：

- 可以正常播放本地视频。

- 能识别英语。

- 可以展示英文字幕。

- 可以按句暂停。

- 可以重复当前句子。

## Phase 2：翻译与词汇系统

任务：

1. 接入翻译引擎。

2. 双语字幕。

3. 点击单词查词。

4. 生词收藏。

5. Room 数据库。

6. 基本复习功能。

验收：

- 英文与中文同步显示。

- 可以保存生词。

- 重启应用后数据仍然存在。

## Phase 3：悬浮窗

任务：

1. 实现悬浮球。

2. 实现悬浮字幕。

3. 实现控制面板。

4. 实现启动和关闭。

5. 实现悬浮窗状态管理。

验收：

- 可以在其他应用上显示悬浮窗。

- 可以正常拖动。

- 可以手动启动和停止学习。

## Phase 4：外部应用音频捕获

依次测试：

1. YouTube

2. Telegram

3. 抖音

4. X

任务：

- 音频捕获。

- 实时识别。

- 字幕展示。

- MediaSession 控制。

- 兼容性检测。

验收：  
每个应用分别记录音频捕获、字幕延迟、暂停控制和重复播放结果。

## Phase 5：性能优化

- 降低识别延迟。

- 优化内存使用。

- 降低电池消耗。

- 优化句子切分。

- 提升字幕准确率。

# 十一、第一阶段不做的事情

为了控制开发难度，暂时不做：

- 用户注册和登录。

- 云端同步。

- 社交功能。

- 复杂的学习统计。

- 自训练 AI 模型。

- 大型词汇课程。

- 自动推荐视频。

- 复杂的个性化学习算法。

先把核心体验做出来。

# 十二、第一版验收标准

第一版必须满足：

1. Android 手机可以安装和运行。

2. 可以选择本地英语视频。

3. 可以识别英语语音。

4. 可以生成英文字幕。

5. 可以生成中文翻译。

6. 可以按句暂停。

7. 可以重复播放当前句子。

8. 可以查看单词解释。

9. 可以收藏生词。

10. 不需要账号即可使用。

外部应用兼容性作为后续独立验收项目，不得与本地 MVP 的完成标准混为一谈。

# 十三、开发原则

1. 每次只开发一个可测试的功能。

2. 每个模块完成后先运行测试。

3. 不允许 AI 一次性生成整个项目。

4. 不随意增加未经讨论的功能。

5. 不要为了追求架构复杂度而过度设计。

6. 优先使用成熟开源项目。

7. 所有外部依赖必须记录来源、许可证和版本。

8. 每个阶段都保留可运行版本。

9. 所有关键操作都必须有错误提示。

10. 保证核心学习引擎与平台接入层独立。

---

**最终目标：用户打开任何支持的内容，点击悬浮球，就可以进入英语学习状态。**

[ ] 安装 Android Studio，配置 Android SDK
[ ] 创建 Kotlin + Jetpack Compose 项目
[ ] 连接 Android 手机，打开 USB 调试
[ ] 成功安装并运行第一个 APK
[ ] 集成 AndroidX Media3
[ ] 实现本地视频选择与播放
[ ] 在视频播放界面展示当前播放时间
