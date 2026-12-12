# 架构

本文记录现有实现。下一阶段的[音视频与语音基座设计](media-foundation.md)按原子能力定义接口、依赖和迁移顺序。[关键问题解决方案](media-reliability.md)列出了数据恢复、单次录音范围和文稿一致性等问题的责任边界与验收用例。

一次会话把原音、现实时间和可重新生成的文字联系起来。录音、交付、转写、发言人分析和文字检索各有独立的完成条件。用户可以在任一步失败后回听已保存的原音。

- `recording:domain`：会话状态、配置约束与停止保护规则，不依赖 Android。
- `recording:application`：开始、暂停、结束、恢复和设置用例；定义持久化、控制及播放端口，只依赖 domain。
- `app`：presentation 呈现状态；infrastructure 实现 Android 音频、文件、偏好和服务；bootstrap 组装依赖。

会话允许暂停后继续；结束会清除当前会话引用，不删除文件。Android 服务负责线程、唤醒锁和前台通知，用例负责会话及持久化状态。原组件类保留为兼容入口。录音日志格式、应用 ID 与偏好键保持兼容。

手机伴侣位于 `apps/phone/android`，音频传输协议位于 `foundation/contracts/audio`，双端 Android 统计实现在 `foundation/android/telemetry`。桌面端保留扩展位置。

## 源码分层

先按业务找目录，再按职责找实现。以手机录音库为例，`sessions/domain/AudioSession.kt` 计算可回听时长及缺口，`sessions/infrastructure/AudioSessionFiles.kt` 读取时间轴并校验文件，`sessions/presentation/RecordingLibraryActivity.kt` 展示结果。回听进度换算也可以独立验证，Android 解码器与播放器控件分别放在回听功能的基础设施层和界面层。

| 层 | 代码入口 | 放在这里的内容 |
| --- | --- | --- |
| 领域 `domain` | [共享录音规则](https://github.com/Bardielz/FieldSignalKit/tree/master/recording/domain) · [手机录音事实](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/domain) · [文字段落](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/domain) | 录音状态、音频覆盖区间和分段规则。只使用 Kotlin/JVM 与项目数据类型。 |
| 用例 `application` | [录音用例与端口](https://github.com/Bardielz/FieldSignalKit/tree/master/recording/application) · [字幕与推理能力选择](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/application) | 编排录音与实时字幕，定义可替换的服务接口。 |
| 基础设施 `infrastructure` | [手机文件读取](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/infrastructure) · [手机推理实现](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure) · [手表平台实现](../apps/watch/wearos/app/src/main/java/dev/watchmemory/recording/infrastructure) | Android 系统服务、音频解码、模型、文件读写和厂商 SDK 适配。 |
| 界面 `presentation` | [手机录音库](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/presentation) · [手机文字稿](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/presentation) · [手表录音界面](../apps/watch/wearos/app/src/main/java/dev/watchmemory/recording/presentation) | 页面、控件、输入手势，以及面向用户的显示格式。 |
| 装配 `bootstrap` | [手机装配](../apps/phone/android/src/main/java/dev/koememo/phone/bootstrap) · [手表装配](../apps/watch/wearos/app/src/main/java/dev/watchmemory/bootstrap) | 按运行设备注册可用实现。 |

共享的两层录音代码各有独立 Gradle 模块及 `src/test`。手机各业务层是同一 `:phone` 模块内的 Kotlin 包，纯逻辑回归放在 [src/test](../apps/phone/android/src/test)，需要 Android 框架的回归放在 [src/androidTest](../apps/phone/android/src/androidTest)。独立的硬件实验位于 [tools/probes](../tools/probes)。

## 各功能代码入口

| 要修改的功能 | 从哪里进入 |
| --- | --- |
| 手表录音启停、恢复或停止保护 | [录音用例](https://github.com/Bardielz/FieldSignalKit/tree/master/recording/application)和[领域规则](https://github.com/Bardielz/FieldSignalKit/tree/master/recording/domain) 位于双端共享 JVM 模块。[AppGraph](../apps/watch/wearos/app/src/main/java/dev/watchmemory/bootstrap/AppGraph.kt) 装配手表的 Android 实现。 |
| 手机和手表共同的 PCM 采集与编码 | [共享采集代码](https://github.com/Bardielz/FieldSignalKit/tree/master/android/capture)。手机麦克风及通话耳机的输入路由单独在[手机 recording](../apps/phone/android/src/main/java/dev/koememo/phone/recording)。 |
| 手机找录音、跨端对齐和回听 | [sessions](../apps/phone/android/src/main/java/dev/koememo/phone/sessions) 读取会话、构建录音列表并匹配两端时间。[playback](../apps/phone/android/src/main/java/dev/koememo/phone/playback) 处理播放队列、解码和进度。 |
| 手表到手机的同步 | [共享协议](https://github.com/Bardielz/FieldSignalKit/blob/master/contracts/README.md) 定义字段、校验和回执。[手表 transfer](../apps/watch/wearos/transfer) 管理通道；[手机 sync](../apps/phone/android/src/main/java/dev/koememo/phone/sync) 管理已知清单和待接收文件。 |
| 实时字幕、离线转写和发言人 | 转写的 [infrastructure/offline](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure/offline) 管理离线模型和进度，[infrastructure/lab](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure/lab) 提供纪要和检索后端。自然分段规则在领域层，段落导航在 [presentation/reading](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/presentation/reading)。[speakers](../apps/phone/android/src/main/java/dev/koememo/phone/speakers) 下的领域层匹配发言人身份，基础设施层对接引擎并保存结果，界面层支持回听与命名。 |
| 新设备能力 | [手机推理装配](../apps/phone/android/src/main/java/dev/koememo/phone/bootstrap/PhoneInference.kt) 注册任务后端，[高通适配器](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/infrastructure/qualcomm) 管理专用配置。手表的[三星适配器](../apps/watch/wearos/app/src/main/java/dev/watchmemory/recording/infrastructure/samsung) 通过应用层接口提供探测与传感器能力，[SDK 模块](../apps/watch/wearos/vendor/samsung-performance) 隔离可选分发依赖。 |

手机 [AndroidComponents.kt](../apps/phone/android/src/main/java/dev/koememo/phone/AndroidComponents.kt) 保留 [AndroidManifest.xml](../apps/phone/android/src/main/AndroidManifest.xml) 登记的类名。系统通过这些类打开页面、派发通知和恢复已调度的转写任务，具体实现位于各功能的界面层或基础设施层。手机通过 [ASR 扩展模块](https://github.com/Bardielz/FieldSignalKit/tree/c6b6a78/android/asr-extensions) 使用 Fun VAD，JNI 绑定和工作进程由[基座原生构建](https://github.com/Bardielz/FieldSignalKit/tree/c6b6a78/engines)统一维护。

手表 Tile 和表盘复杂功能的界面在 [recording/presentation/surfaces](../apps/watch/wearos/app/src/main/java/dev/watchmemory/recording/presentation/surfaces)。Wear OS 通过 [SurfaceComponents.kt](../apps/watch/wearos/app/src/main/java/dev/watchmemory/surfaces/SurfaceComponents.kt) 中已有的组件名找到用户固定的入口。传输接口定义在 [transfer/contract](../apps/watch/wearos/transfer/contract)，实际读取并发送手表文件的代码位于 [transfer/infrastructure](../apps/watch/wearos/app/src/main/java/dev/watchmemory/transfer/infrastructure)。

## 会话与派生结果

| 职责 | 持久化事实 | 谁决定完成 |
| --- | --- | --- |
| 采集与时间线 | 设备、会话、采集轮次、文件、采样帧和省略区间。传感器使用采样时刻，回调可批量到达。 | 录音端关闭文件并记录时间映射。 |
| 手机交付 | 文件身份、长度、摘要和回执。 | 手机完成持久化和校验，断连可续传。 |
| 实时字幕 | 临时文字仅供显示。定句和识别缺口以 16 kHz 帧偏移追加到会话日志。 | 流式解码器提供定句，录音保存独立进行。 |
| 离线文字与发言人 | 按原音身份和模型保存转写检查点、说话区间与当前会话内的名字。 | 任务保存进度，阅读页按来源时间组合文字、人名和原音。 |
| 纪要与检索 | 来源文字指纹、模型、后端和引用位置。 | 索引事务完整提交。修改原文后重新计算过期向量。 |

手机的 `transcription/domain` 定义字幕和帧区间，`application/LiveCaptionSession` 负责接收采样、定句、缺口与关闭。`StreamingDecoder` 隔离具体模型，`infrastructure` 接入 sherpa-onnx、设备信息和已有 JSONL。采集服务只把同一份 PCM 交给录音器与有界字幕队列。队列满时保存实际错过的帧区间。回听与 UI 使用同一个时间基准。

后端按用途选择。实时路径考察冷启动到首字和持续出字期限。离线任务可分窗持久化，由系统按用户选择的供电条件调度。检索只在发现缺少或过期的向量时启动模型进程。界面语言影响操作文案，原话、校订与说话人名称保留原语言。

### 新增机型或加速器

手机基础设施层通过 `InferenceCapabilities` 查询当前任务可用的选项。用例只按任务类型申请执行资源。实时编码、离线 ASR 解码、生成纪要和计算文字向量分别声明能力。设置页只显示该任务的候选项。录音、回听、转写检查点和历史数据的身份均独立于设备型号。

要为另一款芯片添加实现，在手机的 `transcription/infrastructure` 实现 `InferenceProvider`，只为实际支持的任务提供启动参数。在 `bootstrap/PhoneInference` 注册候选适配器，通用 ARM64 CPU 实现排在最后。库路径、驱动名和设备检查留在适配器及其装配处。通用离线 ASR 单独链接可移植 CPU 运行库，在没有高通 OpenCL 的环境中也能启动。同一个任务可以用替身适配器测试能力独立性、执行失败和取消。

机型匹配只意味着可以尝试，原生工作进程还会核对所选加速器的实际层分配。显式选择的离线处理器失败时，用户可改选 CPU。自动选择的实时编码器在初始化失败时可以换回原版，纪要和索引可在提交结果前重试。各自保留来源位置和结果身份。

CPU 适配器在离线 GGUF 任务启动时按模型权重大小与当前可用内存再做一次预检，并预留系统低内存阈值。瞬时资源不足只影响这次启动，用户仍可查看历史结果、回听或换小模型。其他加速器可以采用与其内存布局相符的检查。

手表的实验设置通过 `PerformanceProbe` 展示已注册的诊断操作。`AppGraph` 为三星设备注册适配器，初始化和 SDK 错误转换在 `infrastructure/samsung` 中完成。运行结果区分可用、缺少运行库、初始化被拒和其他失败。基础录音可在没有厂商探测器的装配下运行。

佩戴信号也通过 `WearSignalSource` 装配。订阅结果区分成功、传感器缺失和注册被拒。每个来源独立记录时间戳和原始值，只有明确声明了摘下与戴上语义的来源才产生启动候选。三星私有传感器以原始值参加对照，离开实验页面释放监听。

## 多品牌 Android 手表适配方案

目标是让满足录音条件的 Android 手表独立完成录音、分段保存和恢复，包括缺少 Google Play 服务的设备。当前手表 APK 的最低版本是 API 30，清单要求手表设备类型和麦克风。厂商系统能否安装 APK、能否在熄屏后持续录音，仍需按设备和固件验证。以下边界用于后续开发。

| 能力 | 实现位置与依赖 | 能力缺失或运行失败时 |
|---|---|---|
| 录音与本地保存 | 沿用 Android 音频、前台服务和存储实现。开始前检查权限、音源和编码配置，实际初始化结果决定能否开始。 | 实验配置不可用时提示可用配置；记录中断时保存已有分段并记录原因。 |
| 手机同步 | 传输用例只处理片段、校验、回执和重试。当前 Google Data Layer 客户端及监听服务属于 Wear OS 传输适配器。未来其他传输方式复用音频协议。 | 缺少服务时显示当前设备不支持此传输方式；暂时断连时保留待同步片段，重连后按回执续传。 |
| 性能诊断 | 双端共享电池和 UID 统计，API 35+ 可按需枚举 PowerMonitor。每条观测标明范围（整机、UID 或线程）、单位和来源。 | 缺失字段省略；空列表表示该接口未暴露计数器。采样失败不得中断录音或传输。 |
| 厂商扩展 | 三星等厂商的 SDK、权限、回调及服务版本检查封装在各自适配器中。将公开且获准分发的接口作为 APK 的依赖；ADB 可见的系统服务如三星 `sdhms` 留在开发诊断工具中。 | 缺少 SDK、服务版本不符、授权被拒或服务退出时，仅停用受影响能力。 |

### 依赖与装配

业务规则留在 `domain`。用例需要跨平台能力时，在对应功能的应用层定义小接口，例如传输或诊断采样；接口只使用项目自己的数据类型。Android、Google 和厂商实现依赖这些接口，SDK 类型及异常在适配器内转换。手机与手表之间仅传协议字段。设置页通过用例读取可用选项，避免散落型号判断。

由 `app` 的 bootstrap 显式注册随包发布的实现，按功能延迟初始化。先检查系统 API 级别、服务和 SDK 版本，再查询能力与授权。厂商名只可用于筛选候选实现。对外区分可用、设备不支持、需要授权和暂时不可用；授权、连接或服务变化时重查。实验开关控制用户是否启用，能力检查决定设备能否执行。避免启动录音时顺带连接手机或健康服务。

优先在现有模块按功能拆包。有独立 SDK、Manifest 组件或分发约束时，再抽为可选 Android Library，由构建配置决定是否包含。通用构建应能在没有三星 AAR 的环境中编译。已有应用 ID、设置和片段格式在迁移中保持兼容。

### 迁移与验收

1. 先隔离现有 Data Layer 调用与服务入口，保留现有传输协议；验证无 Google 服务时可冷启动、录音、暂停和恢复，有 Google 服务时双端校验和回执仍通过。
2. 再整理音频能力和诊断结果。用替身覆盖权限拒绝、空计数器和服务中途失联；在真机验证记录的实际编码配置及分段可解码。
3. 有明确产品需求时接入首个厂商适配器。验证通用构建可独立编译，且使用同一套用例测试。兼容性记录按型号、固件和能力分别标注。设备矩阵至少覆盖现有 Watch5、另一品牌 Wear OS 和可安装 APK 的无 Google 服务 Android 手表；模拟器补充异常路径，长时录音与离电续航以真机为准。

## 参考与取舍

- [Now in Android](https://github.com/android/nowinandroid)：参考模块边界和平台依赖隔离，并非直接照搬其结构。
- [Android Showcase](https://github.com/igorwojda/android-showcase)：参考按功能组织和依赖方向。
- [Kotlin DDD 示例](https://github.com/ttulka/ddd-example-ecommerce-kotlin)：参考聚合及应用用例的职责分离，不引入服务端框架。

当前没有跨域事务、消息总线和云端同步需求，因此不引入相关抽象。编码器与 Android 生命周期仍需实机验收，模块测试不能代替录音质量及耗电测量。
## 从声音到可核对的文字

每项处理依赖一种不同的证据。一段本地音频用文件身份、内容指纹和文件内时间定位。墙上时钟用来找哪天的录音，静音省略和数据缺口通过时间轴换算，回听使用实际保留的声音。后台作业能从已提交的边界恢复。

| 用户要知道什么 | 需要的输入 | 下游怎样使用 |
| --- | --- | --- |
| 说了什么 | 同一采集流的 PCM，或已保存的原音 | 实时识别先显示可变化的草稿，停顿后定稿。离线识别复用文件检查点，补充有时间范围的文字。 |
| 谁在何时发言 | 原音、语音活动区间、声纹聚类和会话内手动名称 | 这一步可和 ASR 并行。按时间交集给词或句附上发言人；混合、未识别或缺时标的区间保留不确定性。 |
| 哪版文字适合阅读 | 实时定稿、离线覆盖范围、可逆校订、人工编辑 | 在同一时间轴上合成文字稿。缺口只由覆盖它的识别结果补上。点原话能定位声音，点图例和侧栏只改变阅读范围。 |
| 怎样找回这次讨论 | 已保存的有效文字、录音范围和用户命名 | Gemma E2B 提炼短标题、关键词和摘要；人工命名优先。关键词搜索直接匹配文字。EmbeddingGemma 为文档和查询分别编码，语义命中仍回到原话核对。 |

转写和声纹识别各自声明硬件能力。可用加速器由设备适配器和实际模型初始化决定；记录解码器的卸载层数与回退情况。Gemma 在文字定稿后工作，标题生成和检索都无需占用麦克风。生成记录保存来源指纹，检索还核对音频及文字指纹，修改展示内容时保留原始录音及识别稿。
