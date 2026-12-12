# FieldSignalKit 音视频与语音基座设计

2026-12-12 · 第一轮实现 · 基线 [KoeMemo ab96292](https://github.com/Bardielz/koememo/tree/ab96292) / [FieldSignalKit a738681](https://github.com/Bardielz/FieldSignalKit/tree/a738681)

**基座以原子能力为边界。** 一个调用方只想从 MP4 读取第二条音轨时，只需引入容器解析和字节读取。想把已有 PCM 送给模型时，无需申请麦克风权限。需要声音活动区间时，无需加载识别模型。每条路径都应在独立测试中成立。

下文保留最初设计和迁移顺序。当前实现见[现有架构](architecture.md)和[流式 ASR SDK](../packages/android/streaming-asr/README.md)。故障复现和整改计划见[关键问题解决方案](media-reliability.md)。

## 上层业务能看到什么

业务只提交操作、输入范围、模型版本和服务要求，接收进度、结果与可恢复的失败。录音轮次、原音定位、文字修订属于应用。操作系统、ABI、动态库、芯片、加速器和子进程归平台适配器。实验设置可指定候选实现，执行回执供诊断读取，业务无需据此选择分支。

| 层次 | 负责 | 接入其他平台时 |
| --- | --- | --- |
| 产品和用例 | 定义要处理的原音与产出，管理用户修改和授权 | 各应用按需组合原子能力 |
| 可移植模块 | PCM 和时间换算、推理请求与回执、资源预算、任务覆盖判断、证据分块 | 共享 Kotlin commonMain 代码 |
| 平台适配器 | 录音权限、设备选择、进程生命周期、文件、持久调度与遥测 | 提供本平台 IO、时钟与模型执行实现 |
| 装配入口 | 枚举实现、校验支持范围、提供回退顺序 | 在启动处装配。单个模型失败不影响其余能力 |

[独立构建](https://github.com/Bardielz/FieldSignalKit/tree/fad8181/portable)可脱离 Android SDK。Windows x64、macOS arm64/x64、iOS arm64 和模拟器目标产出 Kotlin 库。Android 通过 JVM 接入。当前已验证共享模块编译，原生录音、模型运行、Swift 封装和 Windows 应用仍需各自适配。视频画面处理尚未实现。

## 设备和媒体各自可独立接入

[设备目录](https://github.com/Bardielz/FieldSignalKit/tree/fad8181/devices)与媒体、推理模块并列。设备模块可以独立构建。跨模块的组合留在宿主。手机先选输入端，再用该端的格式能力打开 PCM。手表按用户设置额外订阅传感器，将采样时间与音频的启动时钟对齐。

| 使用场景 | 按需引入 | 无需引入 |
| --- | --- | --- |
| 枚举麦克风、蓝牙通信路由 | `:devices:audio-routing` | 编解码、ASR、传感器 |
| PCM 采集和采样率候选 | `:android:audio-input`、`:media:signal` | 蓝牙路由、三星 SDK |
| 运动、心率、佩戴状态 | `:devices:wear-sensors` | 音频采集、推理、三星性能探测 |
| 三星 SDK 手动初始化探测 | `:devices:samsung-performance` | 传感器、音频、模型 |
| 已有文件转写 | `:android:media-io` 配合所选语音后端 | 麦克风、蓝牙、运动或心率权限 |

`:devices:device-contracts` 提供可移植的佩戴信号与探测结果类型和传感器批处理策略。基座 CI 的 `verifyDeviceIsolation` 检查实际解析出的 Android 依赖图。KoeMemo CI 用 [源码检查](../tools/build/check-boundaries.py)阻止业务层导入 Android 或具体适配器，检查应用源码中的原生加载和设备 SDK 引用。

## 已接入的模块

[本轮基座](https://github.com/Bardielz/FieldSignalKit/tree/fad8181)保留流式 SDK 的 Kotlin 包名和独立 AAR 入口。应用直接依赖所需模块。下表描述实际边界，后文目标目录用于跟踪剩余迁移。

| 输入和输出 | 模块 | 调用方责任 |
| --- | --- | --- |
| 推理请求 → 资源准入、候选选择、任务覆盖与执行回执 | `:inference:runtime` | 装配候选并驱动实际任务，串行保护预算，持久化用户意图 |
| PCM → 声道、能量、增强结果或带帧位置的队列 | `:media:signal`、`:media:audio-core` | 决定处理分支、容量和丢帧策略 |
| AAC / Opus → 可信前缀或新文件 | `:media:audio-core`、`:media:segments` | 命名、恢复授权、发布和日志在 KoeMemo |
| 麦克风 → PCM | `:android:audio-input` | 权限、服务和蓝牙路由切换 |
| 文件描述符 → 轨道与带 PTS 的 PCM，PCM → 编码包 | `:android:media-io` | 选择音轨，管理描述符与编码器生命周期 |
| 识别流 → 草稿、修订与定稿 | `:speech:processing` | 控制识别资源、写入文字稿、展示字幕 |
| 声纹向量 → 匿名标签和聚类中心 | `:speech:clustering` | 分配应用内人物编号、命名与存储 |
| 回听、实时识别、离线识别、发言人特征、VAD | `:android:media-playback`、`:android:sherpa-speech`、`:android:voice-onnx` | 选择片段和模型，保留人物命名与身份策略 |
| 推理设备筛选、模型校验、GGUF 和文本进程 | `:android:inference-android` | 传入模型、任务类型和取消条件，消费运行回执 |
| 独立 PCM 重采样、CPU 推理、可选原生扩展 | `:android:pcm-frontend`、`:android:streaming-asr`、`:android:asr-extensions` | 选择模型和设备，提供权重，记录实际使用的后端 |

当前加速、文本工作进程和 Fun VAD 共享扩展包。CPU AAR 排除这些库，构建时仍共用部分上游依赖。音轨读取覆盖容器中的音频，独立硬件能耗仍需厂商支持。运行回执只记录加载时可验证的分配信息。

## 1. 能力怎样拆

能单独说明输入和输出、独立验证结果、单独替换实现，并有明确资源生命周期，就可以作为一个原子能力。**原子能力是 API 和测试边界，多个能力可以共用一个 Gradle 模块、进程或硬件实现。** 有状态的重采样、编解码、聚类同样可以是原子能力。

| 边界 | 负责 | 示例 |
| --- | --- | --- |
| 基座契约 | 规定数据、时间、内存所有权、操作和错误 | 读取一个轨道的压缩包、按目标格式变采样、按时段求交 |
| 能力实现 | 用可替换的算法或系统设施履行单项契约 | Android 解复用、软件重采样、硬件编码、声纹提取 |
| 可选组合 | 显式选择和连接若干能力，可被调用方整体替换或绕开 | 从文件读取指定音轨并推送 PCM、合并流式修订 |
| 宿主业务 | 决定目的、执行顺序、授权、策略、存储和展示 | 是否保存原音、何时重试、是否合并人物、是否提交文字 |

### 原子能力清单

下表每个反引号名称代表一个可单独调用和测试的操作或有状态实例。同一行的操作共享数据类型，调用方可以只选其中一项。操作名是建议名称，实际抽取顺序见第 6 节。

| 能力域 | 独立操作 | 主要输入与输出 | 边界与验证 |
| --- | --- | --- | --- |
| 数据访问 | `readAt`、`write`、`flush`、`sync`、`commit` | 字节源、位置、范围 → 字节或持久化回执 | 明确是否可寻址。清空缓冲、持久化、发布是不同操作 |
| 完整性与恢复 | `digest`、`verify`、`scanFrames`、`scanPages` | 字节范围 → 摘要、匹配结果、有效边界与异常 | 只读扫描不修复原件。由宿主选择副本和入库方式 |
| 设备输入 | `enumerateInputs`、`negotiateFormat`、`openInput`、`readFrames`、`readClock` | 设备与约束 → 实际路由、实际格式、带时钟的帧 | 不隐式切换来源，不要求写文件或启动推理 |
| 容器与轨道 | `probe`、`listTracks`、`readPacket`、`seek`、`mux` | 字节源 ↔ 轨道描述、带 PTS / DTS 的压缩包 | 可只读元数据，可不解码直接重新封装。音轨、视频轨、字幕轨分开选择 |
| 编解码 | `decodeAudio`、`encodeAudio`、`decodeVideo`、`encodeVideo` | 压缩包 ↔ 原始音频帧或视频帧 | 可有延迟和多帧输出。音频使用帧数，视频保留展示时序与关键帧信息 |
| 音频变换 | `convertSampleType`、`selectChannel`、`mix`、`resample`、`gain`、`filter`、`suppressNoise` | PCM → PCM 和时间映射 | 每一步可跳过。原始多声道只在调用方明确要求时缩混 |
| 视频变换 | `crop`、`scale`、`rotate`、`convertColor` | 帧及格式 → 帧及新格式 | 预留像素布局、色彩空间、方向和硬件缓冲句柄。没有真实调用方前不构建空模块 |
| 时间与测量 | `mapTime`、`intersect`、`detectGap`、`peak`、`rms` | 时钟锚点、区间、样本 → 映射、交集、缺口或数值 | 不把低音量推断为无人说话，不把未知时间写成零 |
| 语音分析 | `voiceProbability`、`detectBoundary`、`recognize`、`alignWords` | 帧或文字与音频 → 概率、边界、假设、词级位置 | 识别可以直接接受外部帧。分句和强制对齐按需使用，缺失词级时间时保留未知 |
| 发言人与分离 | `separateSources`、`speakerEmbedding`、`cluster`、`assignTurns` | 混音 → 独立音轨，或语音区间 → 向量、匿名簇、轮次 | 分离声源、判断谁在说和实名匹配分开。姓名与跨会话身份由宿主管理 |
| 字幕与文字 | `applyRevision`、`mergeOverlap`、`splitCues`、`encodeVtt`、`encodeSrt` | 有时标的候选结果 → 有序文字或字幕数据 | 不向输入框提交、不绘制 UI。人工改写优先级由宿主决定 |
| 推理与资源 | `probeBackend`、`loadModel`、`infer`、`cancel`、`release` | 任务描述、模型引用、预算 → 句柄、输出、实际执行信息 | 模型安装、选择、任务优先级独立。底层支持回报实际后端和拒绝原因 |
| 传输与观测 | `discover`、`connect`、`send`、`receive`、`sampleMetrics` | 对端、字节或计数器 → 连接、字节、观察值 | 不理解录音文件、同步优先级和业务确认。统计默认不包含内容 |

视频编解码、图像变换、声源分离、强制对齐和字幕导出均为候选扩展。先验证公共数据类型和真实需求，再选实现。以后涉及通用文本生成或向量推理，可复用推理资源接口；提示词、知识库、人物和归档语义留在上层。

## 2. 重构前的依赖与拆分依据

| 已有实现 | 真实依赖 | 建议处置 |
| --- | --- | --- |
| [现有组合构建](../apps/watch/wearos/settings.gradle)和 [FieldSignalKit 模块](https://github.com/Bardielz/FieldSignalKit/blob/a738681/settings.gradle) | 共享录音领域与用例、Android 采集、音频协议、遥测和两种对等传输模块。采集模块对外暴露录音用例 | 保留现有消费者。把可独立读 PCM 的输入端下移，原录音模块调用它。输入法无需携带归档协议 |
| [流式 SDK 构建](../packages/android/streaming-asr/build.gradle)、[原生构建脚本](https://github.com/Bardielz/FieldSignalKit/tree/fad8181/engines/build_android.py)、[手机构建](../apps/phone/android/build.gradle) | SDK 读取手机 C++ 源码；手机又直接从 SDK 构建目录取额外 JNI 库。现有 CPU AAR 可独立使用，源码构建仍依赖两个目录 | 先把纯 Kotlin 流协议与分句逻辑分离，再归拢原生源码、补丁、许可与构建脚本。CPU、加速器和文本推理分别出产物 |
| [手机输入路由](../apps/phone/android/src/main/java/dev/koememo/phone/recording/infrastructure/PhoneMicrophone.kt)、[手表 Opus](https://github.com/Bardielz/FieldSignalKit/tree/fad8181/media/segments/src/main/kotlin/OpusSegmentWriter.kt) | 系统路由、编码器与 App 文案、文件回调相邻 | 路由协商和编码器移入 Android 适配层。授权、路由替换确认、保存位置和事件日志归宿主 |
| [手机解码](../apps/phone/android/src/main/java/dev/koememo/phone/playback/infrastructure/RecordingDecoder.kt)、[离线续传](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure/offline/FileTranscriptionStream.kt) | 当前面向已校验的 KoeMemo 文件，默认选择轨道 0，含裸 AAC / Opus 特例和 16 kHz 断点 | 分出容器探测、轨道选择、解码和模型前处理。保留同一文件描述符校验与读取，裸流时间推算不能用于视频容器 |
| [实时字幕](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/application/LiveCaptionSession.kt)、[转写作业](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure/offline/OfflineTranscriptionJob.kt) | 队列、草稿、字幕日志、录音范围和系统调度分别散落在应用中 | 提取有界队列、时间换算、推理和事件。保存、重试、任务优先级、编辑、通知由 App 决定 |
| [发言人引擎](../apps/phone/android/src/main/java/dev/koememo/phone/speakers/application/SpeakerEngine.kt)、[高通适配](https://github.com/Bardielz/FieldSignalKit/tree/fad8181/android/inference-android/src/main/kotlin/io/github/bardielz/fieldsignalkit/android/inference/qualcomm/SnapdragonInference.kt) | 聚类、命名、硬件环境与模型部署有不同生命周期 | 提取语音区间、匿名聚类与后端探测。姓名、跨录音关联、是否保存声纹由宿主明确决定 |

## 3. 目标依赖与目录

箭头表示编译依赖。装配入口可以直接使用一个原子能力，也可以选用一组现成组合。Android、JNI、厂商 SDK 和模型是实现依赖。契约只描述数据与行为。

```mermaid
flowchart TB
    H["调用方装配入口"] --> P["可选组合"]
    H --> S["speech:api"]
    H --> A["media:audio-core"]
    H --> V["media:video"]
    H --> C["media:container"]
    P --> S
    P --> A
    S --> A
    A --> M["media:core"]
    V --> M
    C --> M
    D["Android 输入与音频编解码"] --> A
    T["Android 容器适配器"] --> C
    E["可选语音引擎"] --> S
    E --> B["inference:api"]
    Q["CPU / GPU / NPU 实现"] --> B
    H -.-> D
    H -.-> T
    H -.-> E
    H -.-> Q
```

```text
FieldSignalKit/
  media/
    core/             时间基、帧和包的公共元数据、缓冲区所有权、错误
    audio-core/       音频格式、采集端口、变换、编解码端口和测量
    container/        轨道描述、提取、定位、封装端口
    video/            视频格式、帧引用与编解码端口，按真实需求加入
  speech/
    api/              识别、语音区间、说话人向量和匿名轮次的独立端口
    processing/       可单测的切句、修订、重叠消除和对齐算法
  inference/
    api/              模型描述、推理资源、能力探测与运行反馈
  android/
    audio-input/      麦克风、蓝牙通信路由和设备时钟
    media-io/         MediaExtractor、MediaCodec 等实现，按依赖成本再拆分
    capture/          现有录音兼容入口，改为调用底层输入和编码能力
    telemetry/        现有统计
    peer-transport/   现有双端字节通道
    wear-peer/        现有 Wear 发现和连接
  engines/            按需接入 X-ASR、SenseVoice、GGUF、发言人和设备后端
  recording/          已有录音状态和用例，作为可选上层组合
  contracts/audio/    已部署的文件传输与时间线兼容协议
  samples/            无业务依赖的最小调用和组合测试
```

这是一张目标目录图。第一批只新增实际复用的核心包。**仅在运行环境、依赖体积、原生 ABI、许可或交付版本不同的情况下拆独立产物。** 小型算法共用一个库。录音状态、传输协议和现有 `dev.watchmemory`、`dev.koememo` 命名空间用桥接层保留，新核心不导入旧业务包。核心无需 Wear、Android、JSON、模型库和文件系统。

现有组合构建以组名和项目名替换依赖。`contracts:audio` 已占用 `io.github.bardielz.fieldsignalkit:audio`，新音频核心使用 `audio-core`。目录中的 `speech/api` 与 `inference/api` 若成为独立项目，分别命名为 `speech-api`、`inference-api`，避免出现两个同名的 `api` 产物。

每个能力域内部先放纯数据与算法，需要生命周期时再加端口。跨能力编排属于可选用例。应用用例持有录音身份、任务与用户意图。设备实现只能依赖端口。无需引入通用流程引擎、全局服务注册表或跨应用常驻服务。

## 4. 原子 API 需要规定的行为

以下是 Kotlin 接口草图，省略类型定义。可直接调用的纯函数与需要持有资源的操作分开。没有统一的 `process(Any): Any`。

```kotlin
fun rms(input: PcmView): Double

interface Resampler : AutoCloseable {
    fun push(input: PcmView, output: (PcmView) -> Unit)
    fun drain(output: (PcmView) -> Unit)
    fun reset()
}

interface TrackReader : AutoCloseable {
    fun tracks(): List<TrackInfo>
    fun read(track: TrackId): PacketResult
    fun seek(track: TrackId, target: MediaTime): SeekResult
}

interface StreamingRecognizer : AutoCloseable {
    fun accept(input: PcmView, emit: (RecognitionEvent) -> Unit)
    fun finish(emit: (RecognitionEvent) -> Unit)
    fun cancel()
}
```

- **数据格式**。PCM 描述实际采样率、声道布局、交错方式、类型、有效帧数和起点。压缩包保留轨道 ID、时间基、PTS、可选 DTS、时长与关键帧标记。视频帧可以只持有引用，不强制复制到 CPU。设备和轨道的首选格式与实际格式分开返回。
- **时钟**。内部保留整数源位置与有理数时间基，跨能力对齐使用半开区间 `[startUs, endUs)`。重采样按累计输入帧换算，保留滤波延迟和末尾排空结果。缺失锚点时返回未知。不同设备的启动时钟不能直接相减。
- **所有权**。回调中的帧视图仅在当次调用有效，跨线程必须复制或显式取得可释放引用。采集线程不等待推理、网络和界面。零拷贝路径和普通路径跑同一组生命周期测试。
- **状态**。无状态函数可并发；有状态实例默认单写者。`finish` 排空，`cancel` 要求尽快停止，`close` 幂等释放。取消必须能从控制线程发出。输入结束、暂时无数据、定位失败、设备断开和解码错误分别表达。不能把空包当结束或把失败伪装成静音。
- **流式事件**。`streamId + epoch + utteranceId + revision` 标识修订。`Draft` 替换同句草稿，`Final` 可按键去重，`Gap` 给出区间和原因。换路、跳转、重新开始时递增 epoch。旧结果不再进入新会话。应用端决定是否提交及怎样覆盖。
- **组合与背压**。各消费者独立队列，按时长和内存设限。实时输出可合并草稿，若丢帧须报告缺口。离线消费者可暂停读取。可靠存储失败应尽力封存并上报。语音概率不控制写盘，除非调用方显式配置省略策略。
- **硬件插件**。分别声明支持格式、任务、模型、ABI 和资源约束。区分候选可用、初始化成功、实际执行和降级。自动模式只从未提交边界重试，固定后端不得静默切换。硬件能合并采集和编码时可提供组合实现，仍要满足逐项契约。
- **数据最小化**。默认无持久化、无网络、无内容日志。模型、存储目标、权限、前台服务和重试策略由调用方显式提供。多个应用共享代码，运行时各自隔离。

例如 48 kHz 双声道的 480 帧是 10 毫秒，包含 960 个交错样本。若某识别器需要 16 kHz 单声道，对应 160 帧。视频音轨从 2.4 秒开始，第一段字幕要映射到容器时间，不能重置为视频第 0 秒。模型内部格式不应变成所有输入的限制。

## 5. 用组合验证独立性

| 最小组合 | 允许依赖 | 反向验收 |
| --- | --- | --- |
| 对外部 PCM 计算音量 | 音频数据类型与 RMS | 不打开音频设备，不初始化编码器或模型 |
| 枚举视频中的音轨 | 字节源、容器识别、轨道枚举 | 不解码画面，不启动识别 |
| 麦克风 → 识别 → 输入法 | 输入、按需格式转换、任一流式识别器 | 不生成录音文件。编辑器切换后迟到结果无法提交。敏感输入限制由宿主处理 |
| 文件或播放音频 → 字幕 | 宿主授权的音频流或指定音轨、识别、时间映射与字幕切分 | 不强制开启麦克风。跳转后上一位置的字幕失效 |
| 多声道录音，同时识别一路 | 单次采集分别送编码器和选声道处理，再进入识别 | 停止识别不影响原音。原音实际采样率和声道保持不变 |
| 原音 → 发言人区间 | 活动检测、说话人向量、聚类、时间区间 | 不要求先有文字。与文字按时间求交是后续组合 |

KoeMemo 继续负责设备配对流程、按天归档、轮次、静音策略、系统任务调度、手动命名和校订、标题与摘要、语义搜索库和 UI。输入法、字幕、录音只是验证样例，后续新应用可以按任意合理顺序组合上表的基础操作。

## 6. 迁移顺序

| 阶段 | 先交付什么 | 如何验收 |
| --- | --- | --- |
| 0 保护已保存数据 | KoeMemo 先处理[尾段恢复和停录等待](media-reliability.md)，固定旧音频、时间线和文稿兼容样例。基座并行定义格式和时钟 | 强杀后能发现尾段，重复恢复不重复入库。识别阻塞时可结束采集。旧数据可回读 |
| 1 抽纯函数与数据 | FieldSignalKit 新增媒体核心与音频类型。先抽 RMS、声道选择、格式转换、帧时间换算及区间运算 | JVM 独立测试。不同分块、非整数变采样和断点映射无累计漂移。核心依赖图无 Android 和原生库 |
| 2 分开输入、编码和存储 | 拆出麦克风输入与路由，兼容原采集入口。提取 AAC / Opus 编码、封装、完整性校验与边界扫描 | 可只采集、只编码、只校验。单开麦克风，取消任一旁路不影响可靠写入 |
| 3 提取语音原子能力 | 将流事件、切句和修订从 SDK 解开。先用假引擎和 X-ASR 验证，再迁 GGUF CPU 原生构建与可选加速产物 | 基座独立检出即可编译，不读取 KoeMemo 手机目录。仅 X-ASR 的样例不打包 GGUF / HTP。旧 AAR 示例仍可用 |
| 4 文件与视频音轨 | 提取容器枚举、指定轨道读取、定位和解码，保持原始媒体时间。按需求加入视频帧处理 | AAC、Opus、首轨为画面、多语言音轨、无音轨、非零 PTS、跳转、格式变化、断点续转均有测试 |
| 5 按需增加算法与插件 | 迁 VAD、增强、匿名分人、资源测量和厂商实现。完整视频处理在出现独立需求时再做 | 任一能力可单测、可替换，可只引入所需实现。对照时延、质量、能耗、峰值内存、包体积 |

阶段 3 和 4 都只依赖已定义的数据、时钟和输入契约，可并行。KoeMemo 的轮次范围、队列和文稿一致性独立修复，无需等待模型或视频代码迁移。

**交付与回滚。** 先在 FieldSignalKit 增加向后兼容的能力及测试。基座 CI 通过后，在 KoeMemo 单独更新子模块指针并切换一个调用点，保留旧接口适配。现阶段继续用 Git 子模块和 Gradle 组合构建。待独立消费者验证后再按依赖成本发布带元数据的 Maven 产物。保留旧 CPU AAR 兼容期，检查原生符号冲突、ABI、第三方许可与权重分发边界。发生回归时回切旧适配器和固定版本，不执行双重采集、双重提交或覆盖式数据迁移。

## 7. 进入基座的验收标准

1. 在不检出 KoeMemo 的环境，直接传入合成帧或测试文件即可验证能力。无应用 ID、资源字符串、偏好键、录音目录或业务生命周期依赖。
2. 可单独调用、替换实现、取消和释放。声明支持的格式、资源成本、失败类型和降级行为。没有使用的能力不会被初始化。
3. 组合测试覆盖慢消费者、设备断开、跳转、时间缺口和资源不足。对照原生快捷路径与普通路径的时间和覆盖范围。
4. 分别记录首个有效输出、末帧到定稿、停止到释放、缺口时长、峰值内存、每分钟媒体处理耗时和耗电。固定设备、输入、模型与热状态后比较。进程 CPU 时间不代表整机耗电。
