# KoeMemo

KoeMemo 用于在手表上记录一天的对话，随后在安卓手机上按会话查找文字、回听原音。手表和手机均可独立录音，手机负责同步、离线转写和校订。两端使用 Kotlin，Galaxy Watch5 是目前的主要验证手表。

首个正式里程碑版本为 **0.0.1**（Android 版本代码 2026112901）。手机和手表 APK 均使用 KoeMemo 专用正式签名。[下载正式版](https://github.com/Bardielz/koememo/releases/tag/v0.0.1)。该版本使用旧应用 ID `dev.watchmemory`。

**安装注意**  当前源码的手机和手表应用统一使用 `dev.koememo`。与旧版并存安装，无法覆盖升级或自动继承录音、转写和模型。请保留旧版并先备份数据，手机与手表须使用相同应用 ID 和签名才能通过 Wear Data Layer 同步。导出旧调试版手表录音时，给 `tools/audio/export.py` 加上 `--package dev.watchmemory`。

[项目目录](#项目目录) · [构建](#构建) · [手机端使用说明](apps/phone/README.md)

手机同步大批录音时，会在兼容设备上协商同一局域网内的加密 Wi-Fi 直连，包括手表连接手机热点的场景；手表正在录音、小任务或局域网不可达时使用 Wear 系统通道。两种方式共用断点、文件校验和回执。[手机同步说明](apps/phone/README.md)

两端都支持增量清单时，重连优先交换变更。手表在私有缓存中保留分段索引，跨天重连可复用未变的历史记录。日志变化未被跟踪或缓存失效时单独重建，另按会话错开 4 至 7 天复核。已传文件仍会进行本地完整性校验，清单丢失或损坏时会自动重新对账。手表在同步过程中结束录音时，手机可再取一次新封段。旧版设备继续使用原协议。

## 功能

手机录音库 → 更多 → 外观与交互，可在同一 APK 中选择跟随系统、KoeMemo 或 ColorOS 风格。自动模式按品牌选择，支持深浅色与减少动效。会话详情可通过系统分享面板将摘要发到笔记。界面风格独立于厂商服务授权。[OPPO 开发者登记与能力接入指南](docs/oppo-integration.md)

- 手动启动麦克风前台服务，支持暂停、继续、结束、时间点标记和最新片段试听。
- 录音时可从系统持续活动入口返回。也可在手表添加「KoeMemo 录音」卡片，或在兼容表盘的短文本、单色图标槽位选择 KoeMemo。两种快捷入口均打开录音主页，点「开始记录」后才启动麦克风。
- 连续采集和编码，约每 5 分钟切一个文件，不因切段重启麦克风。
- 手表设置中的「系统降噪」默认开启，使用当前录音会话的 Android 降噪引擎。设备不支持或启用失败时继续录音；选择 UNPROCESSED 时跳过降噪。
- AAC-LC / ADTS (`.aac`) 与 Opus / Ogg (`.ogg`)。
- 文件关闭后记录 SHA-256；每 30 秒 flush + fsync，停止和切段时同步。
- 记录电量、音量、系统静音、可用空间、温度状态及实际音频配置。
- 电量低于 9%、空间不足 256 MiB 或超过 30 秒无编码数据时停止并保存。
- 本地存储。配对安卓手机可通过 [手机端](apps/phone/README.md) 同步已保存片段并播放。重连优先续传未接收完整的分段，手机校验本地文件后可复用手表回执。手动暂停会清除待恢复任务。

手表收到首帧音频后，主页显示本轮录音的经过时间和收音电平（dBFS）。计时与标记共用本机时钟，包含静音省略时段，单独使用手表也可计时。「暂停」和「标记」并排显示。低于或等于 −60 dBFS 时仅显示底轨。

手表主页、设置页和同步统计页支持旋转输入。可用 Galaxy Watch5 的触控表圈上下滚动，也可滑动屏幕。

在 Galaxy Watch 的「设置 → 辅助功能 → 互动和敏捷度 → 通用手势」启用并完成手势教学。打开 KoeMemo 后，按系统配置移动焦点并选中按钮。默认可捏合前移、双捏合后移、握拳选择；录音中选中「标记」即可记录时间点。系统菜单名称和手势映射依固件及用户设置而异。

## 实验设置

主界面下滑进入 **设置 → 实验功能**。总开关默认关闭；只能在暂停后修改，下次开始或继续录音时生效。

| 配置 | 选项 | 总开关关闭时 |
| --- | --- | --- |
| 音源 | MIC / VOICE_RECOGNITION / UNPROCESSED | MIC |
| 采样率 | 16 / 24 / 48 kHz | 16 kHz |
| 编码 | AAC-LC / Opus | AAC-LC |
| 目标码率 | AAC 32 / 48 kbps；Opus 24 / 32 kbps | 48 kbps |

`UNPROCESSED` 仅在系统明确声明支持时可选。不支持的采集或编码配置在启动时明确报错，不静默换成另一种编码。采样率是应用请求值，设备内部仍可能重采样，不能据此断言麦克风 ADC 的原生采样率。

**录音后端**默认自动选择，也可在实验设置中指定已注册的后端，对照测试采集行为。

**三星性能 SDK 探测**在三星设备的实验设置中提供，可在录音空闲时手动运行。默认 APK 不包含三星 SDK，本地验证构建方式见[手表能力适配](docs/watch-backends.md)。

**佩戴触发对照**在页面可见期间监听可用的佩戴传感器。摘下再戴上会在标准传感器产生有效状态变化时记为一次候选事件，麦克风仍由用户手动启动。事件写入 `files/diagnostics/wear-signals.jsonl`。详见[手表能力适配](docs/watch-backends.md)。

每次只启用一种配置，不做三路同时录音。实验功能关闭后仍保留选择，便于再次开启。

手表端「设置 → 实验功能 → 静音时暂停写入」默认关闭。开启后，录音期间连续约 10 秒低于 −55 dBFS 会暂停向编码器送入音频，麦克风继续监听。短时音量达到约 −50 dBFS 时恢复，并补回最近 1 秒。轻声也可能被省略，需要完整留存时可关闭。播放时间会跳过被省略的静音，事件日志中的 `quiet_gate` 记录每次切换时的采集样本位置及补回样本数。点「暂停」会结束监听，须手动继续录音。

「用人声概率判断静音」可在实验设置开启静音暂停后选择，默认关闭。手表使用 Silero VAD v5.1 单线程 CPU 推理。检测支路把单声道输入按组平均到 8 kHz，以连续 32 ms 帧推理并跨读取批次保留上下文，保存的音频仍使用所选采样率。每个读取批次取最高人声分数，达到 0.35 时继续写入，连续约 10 秒低于此值后暂停；达到 0.60 时恢复并补回最近最多一秒。模型不可用时继续完整录音。阈值为实验初值，音乐、远讲和轻声可能被省略。
模型来自 [Silero VAD v5.1](https://github.com/snakers4/silero-vad/tree/v5.1)，MIT 许可随模型打包。ONNX 文件 SHA-256 为 `2623a2953f6ff3d2c1e61740c6cdb7168133479b267dfef114a4a3cc5bdd788f`。

### 随录音记录运动和心率

在手表「设置 → 实验功能」开启「录音时记录运动和心率」，下次开始或继续录音时生效。手表通过 Android 标准传感器请求约 5 Hz 的三轴加速度（m/s²）和设备报告的心率。没有心率硬件或权限时，仍可录音并记录可用的运动数据。手动暂停、结束或服务销毁时注销监听。静音暂停写入期间仍记录传感器数据。

采样时间与音频帧共享 BOOTTIME 时钟。原始传感器数据保存在手表会话的 `events.jsonl`，可随手表日志导出。新版两端同步时，手表按已保存音频的 15 秒窗口计算摘要，并与播放时间轴一起发送给配对手机。导出后运行 `python3 tools/audio/align-sensors.py /path/to/events.jsonl` 可获取对应的文件名和片段内毫秒数。离腕或不可靠的心率保留质量状态，输出的 `bpm` 为空。旧录音缺少分段时间范围时只输出可确定的时间信息。[三星健康 SDK 接入说明](docs/samsung-sdk.md)

手机从录音库打开单次手表录音，点「运动与心率」即可浏览本轮已核验音频的测量窗口，按时间或腕部活动强度排列，点选后回听原音。播放器、可回听的标记和转写窗口共用同一摘要。活动强度为加速度矢量模长超出标准重力的部分取均值（ENMO，m/s²）。心率显示有效 BPM 范围、有效/收到的样本数，以及没有有效读数的播放秒格数。静音省略的样本不计入已保存音频，最后一窗按实际片段长度计算。

Android 14 及以上手机可在录音阅读页的「Health Connect 健康记录」按需授权，补充本场录音期间的运动、步数与实测心率。概览显示在文稿上方，点句子回听时显示可对齐的测量值。详见[手机端说明](apps/phone/README.md)。

### 手机端模型与文稿复用

离线 Qwen、Fun-ASR、有道和 Gemma 系列任务共用一个空闲模型槽，最长保留 15 秒。只有权重文件、推理模式和后端配置相符时才复用。切换模型、启动实时字幕或收到内存回收通知会释放空闲实例。实时流保有独立状态，SenseVoice 沿用单独的缓存。

开启自动校订并安装模型后，修改离线文稿会等待 8 秒再检查最新版本。手改句保留原样，上下文校订只重算输入发生变化的句子（每侧最多 3 句）。术语表或模型变化可能影响整篇。摘要按实际提示词复用结果，语义索引仅在同一会话、转写引擎、向量模型和后端内复用相同文本的向量，回听位置以新文稿为准。

## 性能诊断

手表设置 → 实验功能 → 性能与耗电统计，默认关闭。暂停录音后可修改，下次录音或同步尝试生效。设置页可查看最近同步统计。
开启后每分钟汇总采集、编码交互、复制、封装写盘和同步的调用次数、耗时及当前线程 CPU 时间，并在停止时输出最终累计值。高频编解码调用采用抽样计时。录音 CPU 唤醒锁覆盖启动和保存阶段，操作可通过 `KoeMemoWakeLock` 日志追踪。正式续航测试应关闭诊断。
所有录音均以低频记录充电状态、电压、温度和电荷计数；电流保留系统原始值，不直接换算功率。详见 [诊断与对照测试](docs/performance-diagnostics.md)。

RNNoise 的 GPU 对照实验使用独立的文件探针，构建与复现步骤见 [探针说明](tools/probes/rnnoise-gpu/README.md)。

从全天腕录、断点同步到可回听文字稿的优先级和验收条件，见[产品重整方案](docs/product-roadmap.md)。

## 构建

需要 **完整 JDK 17 或 21**、Android SDK Platform 35、Build Tools 35.0.0，以及用于安装的 Platform Tools。Android Studio 可选；不需要 Rust、NDK 或三星专用 SDK。

| 构建配置 | 版本 |
| --- | --- |
| Gradle Wrapper | 8.11.1（已配置分发包 SHA-256） |
| Android Gradle Plugin | 8.9.2 |
| Kotlin | 2.1.20 |
| minSdk / targetSdk | 30 / 35 |

```sh
git clone --recurse-submodules https://github.com/Bardielz/koememo.git
cd koememo
# 设置 JAVA_HOME 与 ANDROID_HOME，或用 Android Studio 配置 SDK。
apps/watch/wearos/gradlew -p apps/watch/wearos assembleDebug :streaming-asr:assembleRelease testDebugUnitTest \
  :recording-recovery:test :field-signal-kit:media:audio-core:test :field-signal-kit:media:segments:test \
  :field-signal-kit:speech:clustering:test :field-signal-kit:android:media-io:testDebugUnitTest \
  :field-signal-kit:recording:domain:test :field-signal-kit:recording:application:test \
  :field-signal-kit:contracts:audio:test :field-signal-kit:android:capture:testDebugUnitTest lintDebug
python3 -m unittest discover -s tools/audio -p 'test_*.py' -v
```

APK 输出：`apps/watch/wearos/app/build/outputs/apk/debug/app-debug.apk`。Python 工具仅使用标准库，建议 Python 3.10 或更新版本。首次构建需要访问 Google Maven、Maven Central 和 Gradle 分发服务。

`tools/build/build-local.sh` 是原开发工作区的可选构建辅助脚本，使用邻近的 `work/toolchain` 目录和 IntelliJ JBR，通过仅监听回环地址的 curl 缓存下载依赖。普通克隆环境请优先使用 Gradle Wrapper，不依赖这套本地目录布局。

## 安装与使用

1. 在手表开发者选项开启 ADB 调试和无线调试，电脑与手表连接同一 Wi-Fi。
2. 打开「配对新设备」，用当前 IP、配对端口及临时配对码配对；随后使用无线调试主页面的连接端口连接。
3. 暂停并保存当前录音，再安装 APK。

```sh
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:CONNECTION_PORT
adb -s WATCH_IP:CONNECTION_PORT install -r apps/watch/wearos/app/build/outputs/apk/debug/app-debug.apk
```

配对端口与连接端口通常不同，且可能变化。打开 KoeMemo，允许麦克风与通知权限，点击开始。正式续航对比时关闭无线调试。

暂停会保存当前片段；继续会在同一会话中建立新一轮采集；结束关闭会话但保留文件。计时显示本轮连续运行时长，暂停后归零。

**更新必须使用相同签名。** 不同电脑生成的 debug 签名可能不同；如果提示签名冲突，不要直接卸载，先导出录音。仓库不包含签名密钥。卸载或清除应用数据会删除录音。

## 导出与校验

先暂停或结束，等待保存完成，再通过已授权的 ADB 导出到一个尚不存在的目录：

```sh
python3 tools/audio/export.py /path/to/new-export --serial WATCH_IP:CONNECTION_PORT
# adb 不在 PATH 时加 --adb /path/to/platform-tools/adb
python3 tools/audio/audit.py /path/to/new-export/files/recordings
```

导出使用 debug 应用的 `run-as` 权限，保留手表原件。输出包含音频、`events.jsonl`、原始归档和 `audit.json`。退出码 0 表示结构与已保存哈希检查无异常，2 表示存在错误或警告。

校验覆盖 ADTS、Ogg 页 CRC/序号/结束标记和 SHA-256；**结构校验不等于音质或录音连续性验证**，还需解码和试听。音频文件未进行应用层加密；导出后自行管理。

## 实现说明

```text
手表手动开始 → 麦克风前台服务 → AudioRecord（可用时启用系统降噪）
    → 单声道 PCM → 可选静音判定 → MediaCodec → AAC/ADTS 或 Opus/Ogg 分段
    → 手机按需同步已关闭的文件 → 校验 SHA-256 → 播放或导出
```

手机录音库使用 Material 3 Expressive，跟随系统浅色或深色主题。首页按会话归集手表和本机录音，可按日期或音源查找。点按或横拖「全部、手机、手表」切换来源，横拖时松手生效。点底部圆点直接录音，开始收音后按钮显示已录时间，点方形停止并保存。旁边的「录音来源」可选手机、手表或两者；手机可使用内置麦克风或通话蓝牙耳机。未连接对端时，两端均可直接在本机录音。选了手表后需在表上确认，手机随录制接收手表已写出的 AAC 或 Ogg 数据，每个文件收齐并通过 SHA-256 校验后可回听。中途断连仍可从手表同步原件。首次点旁边的 CC 字幕按钮会自动下载、校验并启用中英流式模型。准备好后，录音时会跟随显示最新字幕，上拉底部半透明录音条可展开阅读，空闲时收起展开入口，停止后可在「文字稿」点句回听。点会话内的「双端时间线」可在有时间戳的重合原音间按同一时刻切换回听。打开录音，点「播放这次录音」连续回听手机已收到的原音，点播放器下方的预览查找并回听原话。已知总时长时，可在同一根进度条上跨文件定位。会话菜单中的「录制详情」显示上次手表清单的收取进度、已匹配音频时长、静音省略和采集轮次内的缺口。旧录音仍可回听，缺少证据的指标显示未知。

手表可在同一归档内多次开始录音。手机收到时间轴后，首页按每次录音的实际开始时间展示，标出该次已收到的音频段数，点开可单独连续回听。同步期间，每个音频文件校验并保存后，首页会自动更新。同步栏显示所有日期的总体进度。可从同步栏直接打开最近一条可听的手表录音，入口带有录制日期与时间；列表分别标出等待同步、部分可听和已收齐。打开「查看当日归档」可查看同一只手表当天的录音，默认选中当前这次。连续跨午夜录音归开始日。在午夜前后各两小时内，若有多个轮次，取至少 30 分钟的最长实际停录间隔分开两天。没有明确分界时按本地开始日期展示。仍可进入「原始归档与文字稿」查看历史全文。

归档同步期间，手表用系统任务和传输通知发送已保存的音频。手机离开录音库后保留任务，短重试耗尽后交由系统调度。部分系统会冻结有前台通知的进程，此时可返回录音库继续收取。从录音库或通知暂停时，界面先显示“正在暂停同步”，传输连接在后台关闭。暂停会取消后台重试；再次开始时复用已保存的文件和续传进度。

手机打开单次手表录音，点「转写这次录音」即可处理本次已同步的音频。后续片段同步到达后，再点一次即可接着转写。录音库右上角「批量转写」可多选录音。「转写队列」可查看或调整顺序。最多两路后台识别，使用实时字幕时为前台预留一路，后台让位和恢复都沿用已保存进度。[手机端操作](apps/phone/README.md)

每次录音只有一个「文字稿」入口。录制时的字幕先进入这份文字稿；点「完善文字稿」后，离线结果按原音时间逐段更新，后面的字幕仍可阅读、搜索和回听。长按可校订，点有原音的识别缺口可「只补这一处」。模型可在文字稿菜单中选择。导入 SenseVoice INT8 后可一键转写整场已同步录音。离开页面后由安卓系统调度，可选择新任务仅在充电时运行。新任务按 16 kHz 采样位置保存定稿，暂停后接着转写；旧任务保留原有断点。实时与离线 GGUF 共用短句识别器，连续讲话时保留重叠音频对齐文字。搜索文字可跨分段回听，长按校订会保留识别原文。需要单独转写或导出时，打开录音右上角的「音频文件」，点对应文件的更多按钮。SM8650 手机可在实验设置导入单路 X-ASR CPU 编码器，缩短实时字幕的冷启动等待。[手机端说明](apps/phone/README.md)

录音库按日分组，右侧播放键可直接回听。手机播放器收边后仍显示已播放时间；手表首屏集中显示状态、计时、暂停与标记。暂停后可继续或结束，结束需要确认。上下滑动或转动表圈可查看其他操作和设备信息。进入会话可连续回听 AAC 和 Ogg/Opus。可在文字稿菜单选择网易有道 Confucius4-R2T2，导入官方 Q8_0 编码器和解码器后也可用于实时字幕。离线 GGUF 转写可选「自动选择」，按设备提供的 NPU、GPU、CPU 顺序启动同一模型，也可固定处理器。SenseVoice 在任务结束后最多保留一个空闲实例一分钟。只有采样全为零的识别窗口才直接跳过推理，极轻的人声仍交给模型。16 kHz AAC-LC 原始录音支持从已保存位置前预读并恢复；需要精确的跨窗重叠样本或远处人声增强滤波状态时，按顺序解码重建。

手机录音通知从首批音频开始计时。Android 16 及以上会申请状态栏实时通知，展示由系统决定。一加 12 的流体云展开后在标题行显示当前字幕，标准通知的长正文可读最近定稿和当前草稿，点「查看全文」打开本场文字稿；锁屏字幕可在实验设置单独开启。点停止后，录音浮层立即收起。音频保存完就可打开这次会话，最后的实时字幕会继续写入。「文字稿」按时间列出原话，点句子回听对应录音。实时字幕默认使用 X-ASR，导入 GGUF 权重后，可在「实验功能 → 下次实时转写的模型」选用 Qwen3-ASR 或 Fun-ASR-Nano。手机以协商的采样率和声道保存 AAC，字幕支路按需混音和连续重采样。两者边收音边修订当前短句，停顿后定稿。 手机实验设置可为实时字幕和离线转写开启「转写时增强远处人声」，压低低频轰鸣并提升偏轻的讲话。回听使用原录音。通用 ARM64 后端使用 CPU，已适配的芯片可提供加速选项。[Android 流式 SDK](packages/android/streaming-asr/README.md) · [设备适配架构](docs/architecture.md)

录音库按日期分组，默认名称取自开始时间。首页可直接切换「全部」「手机」「手表」，也可点放大镜按名称或日期搜索。点标题查看详情，点右侧播放键进入详情并回听已收到的原音。等待音频的条目不显示播放键。查不到时点「显示全部录音」可清除查询和来源筛选。打开录音，右上菜单的「重命名录音」可将名称改成「周一项目讨论」等容易记住的文字。录音卡片显示来源、同步状态和已有摘要，可按摘要内容搜索。返回录音库后保留原先的查询、来源和浏览位置。

展开实时字幕后可向上回读。收到新识别结果时，回读位置会保留；点「回到实时字幕」即可跟进最新内容。文字稿中点原话回听时，下划线跟随音频位置。已对齐的词按词标记，只有时间范围的识别结果按整个可定位的文字单元标记。手动翻阅或拖动段落导航会暂停跟随，点「回到播放位置」即可继续。

打开录音先看整场摘要和原音播放器。播放器底纹只排列本场关键词和已有译词，无关键词时保留纯色背景。拖动进度条可预览时间，松手后定位。播放器下方最多显示两行转写预览，点「查看完整文稿」展开全文，点原话回听。展开和收起文稿会保留播放位置。没有文字稿时，已收到的音频也可播放。侧边长刻度表示当前段。拖动或双指缩放刻度时，预览时间显示到分钟。轻点固定后显示到秒、发言人及该段摘录，可点书签收藏，再从菜单的收藏列表回到原段。刻度可换到右侧。点发言人图例可筛选，再点一次恢复全部，长按可重命名。

有文稿时，播放器默认收在底边，位于段落刻度的另一侧。小条可以直接播放或暂停，点展开键或上滑可使用前后 15 秒等控制，下滑即可收起。纯音频录音默认显示可拖动的进度条。

手机文字稿支持 SenseVoice、Fun-ASR-Nano、Qwen3-ASR-0.6B、Qwen3-ASR-1.7B 和网易有道 Confucius4-R2T2。每次录音记住已保存的文稿版本。同一模型的新稿在 CPU、GPU、NPU 和自动选择之间共用进度和校订。批量选择手表录音时只处理勾选的录制轮次。[手机模型与处理器](apps/phone/README.md#选择端侧转写模型)

已结束且音频齐全的会话开启自动分人后，分人与离线转写可在推理预算内并行。两者从头同时读取同一文件时可共用增强前的音频，最多缓冲 60 秒，取消或积压超限时恢复独立解码。自动校订完成后再检查摘要是否需要生成。

文字稿按会话共用发言人时间线。点「发言人」可分析、启用本场自动分人或切换分析方法，点人物标签可回听和命名。更换转写模型会保留当前时间线和名字。若后端返回可与原文逐项匹配的时间信息，文字可按发言轮次拆开；时间证据不足的多人窗口会列出所有重叠的声音。[模型导入与使用](apps/phone/README.md#区分发言人)

开启手机实验功能并导入原版 Gemma 4 E2B 后，离线转写完成会自动校订。模型读取前后文，两次独立生成一致且通过读音检查的中文局部替换会显示在阅读稿并标明「已自动校订」。长按可撤销、手改或回听原音。术语表可留空，现有文字稿也可从菜单运行。[手机校订说明](apps/phone/README.md#上下文校订)

在整场文字稿的菜单打开「会话待办」，可从中英文的明确承诺中查看候选，回听来源，修改事项、负责人和约定时间，确认后可交给系统日历设置提醒。

文字稿在正文中按词或句标出发言人底色，重叠或无法可靠归属的文字保持中性。段落结合句末与可测停顿划分，可点原文回听，拖动刻度快速定位，并在文字稿菜单中选择导航放在左侧或右侧。开启手机实验功能后，可用同一段文字比较 Meeting Agent 和原版 Gemma 4 E2B 的纪要，也可分别用两代 EmbeddingGemma 构建离线文字索引。一加 12 的纪要与索引实验默认优先 Hexagon NPU，支持 CPU 对照及回退。[文字稿实验与模型导入](apps/phone/README.md#文字稿实验)


手表端另有独立运行的 [Watch5 卸载探针](tools/probes/watch-offload/README.md)和 [RNNoise CPU/GPU 对照](tools/probes/rnnoise-gpu/README.md)。

两端升级后，在手机打开会话，点「本次录音的标记」即可跨分段回听。落在已省略静音中的标记单独标出。能匹配音频哈希及时间轴时，文字稿显示录制时刻。旧录音仍可按片段播放和转写。

- PCM 按约 128 ms 批量读取；编码器输入较小时拆分批次，停止时先送完已读数据，再送 EOS。
- AudioRecord 缓冲取一秒音频与系统最小缓冲两倍中的较大者；文件写入使用 32 KiB 缓冲。
- 实验设置中的「PCM 直读编码器」允许支持直接读取的采集后端将 PCM 写入 MediaCodec 输入缓冲区。单次读取受编码器容量限制，可在录音日志中查看实际启用或回退情况。
- 同时开启「静音时暂停写入」和「PCM 直读编码器」时，录音使用普通 PCM 缓冲，以便在编码前判定音量并保留恢复时的前一秒。日志记录 `direct_pcm_fallback_reason=quiet_gate`。Ogg 缓冲复用仍可独立使用。
- 「复用 Ogg 缓冲（Opus）」会复用已写出的音频包和 Ogg 页缓冲，分段预热所需的包保留到使用结束。两个开关默认关闭，可分别启用，下次开始录音时生效。
- Opus 将约一秒音频包合为一页；分段复制至少 80 ms 历史包供解码器预热，通过 pre-skip 排除重复播放。
- 兼容 Android 包装的 Opus 配置头，将编码延迟换算为 Ogg 的 48 kHz 时间基准。
- Opus 试听使用连续包时间戳，避免提取器重复时间戳导致重复跳过预热音频；AAC 试听使用 MediaPlayer。
- 音量每约 500 ms 抽查一批 PCM；静音与无帧监测每 5 秒，电量与空间每 30 秒，遥测日志每 60 秒。

## 项目目录

```text
apps/
  watch/wearos/             # 手机与手表共用的 Gradle 构建入口
    app/                    # 手表界面、服务、设备装配与平台适配
    transfer/               # 手表传输接口和可选的 Wear Data Layer 实现
    vendor/                 # 可选厂商 SDK，目前为三星性能 SDK
  phone/android/            # 手机录音、会话回听、同步、转写和发言人分析
  desktop/                  # 桌面客户端预留
packages/android/streaming-asr/ # 兼容原 SDK 的构建命令与 AAR 路径
packages/recording-recovery/ # 按手机和手表的目录、轮次与时间线核对中断尾段
foundation/                 # FieldSignalKit，固定提交的 Git 子模块
  recording/domain/         # 双端录音领域模型和停止规则，纯 Kotlin/JVM
  recording/application/    # 录音用例以及采集、存储、诊断接口
  contracts/audio/          # 两端交换的音频元数据、校验和时间映射
  media/                    # PCM、时钟、有效边界扫描、AAC 和 Opus 文件写入
  speech/                   # 流式识别事件、识别窗口、匿名声纹聚类
  engines/                  # 原生源码、依赖摘要和构建脚本
  android/audio-input/      # 麦克风、输入设备和实际路由校验
  android/media-io/         # 音轨选择、解码、编码器和压缩包读取
  android/capture/          # 两端共用的录音流程
  android/pcm-frontend/     # 重采样
  android/streaming-asr/    # GGUF CPU 后端
  android/asr-extensions/   # 加速后端、文本推理和 Fun VAD
  android/telemetry/        # 两端共用的电池与同步统计
tools/
  asr/                      # 手机 ASR 模型准备
  audio/                    # 录音导出、完整性检查和传感器对齐
  build/                    # 构建与打包辅助脚本
  probes/                   # 独立设备实验
  sync/                     # 同步回归与性能分析
docs/                       # 设计、验证方案和变更记录
.github/workflows/          # CI 与发布工作流
```

同时开发手机和手表时，在 Android Studio 中打开 `apps/watch/wearos`。`:app` 构建手表 APK，`:phone` 构建手机 APK。两端通过 Gradle 组合构建引用独立的 [FieldSignalKit](https://github.com/Bardielz/FieldSignalKit)。已有工作区切换到此版本后，先运行 `git submodule update --init foundation` 获取锁定的源码。[Gradle 模块清单](apps/watch/wearos/settings.gradle)

手机源码按业务和层次组织。例如 `sessions/domain` 定义录音时长与缺口，`sessions/infrastructure` 读取手机文件，`sessions/presentation` 展示录音库。[源码分层](docs/architecture.md#源码分层) · [各功能代码入口](docs/architecture.md#各功能代码入口) · [手表能力适配](docs/watch-backends.md)

[媒体原子能力与迁移进度](docs/media-foundation.md) · [录音中断与任务边界](docs/media-reliability.md) · [流式识别 SDK](packages/android/streaming-asr/README.md)

手机打开录音库、手表打开应用或生成同步清单时，会在空闲状态检查中断的录音。只登记能确认轮次、连续段号和结构的音频，保留暂存原件或损坏的尾段副本。恢复时间按完整帧数估算。未落盘的音频无法恢复。停止手机录音时先释放麦克风并保存原音，字幕在原会话内收尾，超过 5 秒的未定稿部分记为缺口。

[设备适配](docs/media-foundation.md#设备和媒体各自可独立接入)与媒体模块独立。手机按需组合蓝牙路由、音频输入和推理后端。手表单独接入运动、心率、佩戴和三星性能探测。单独使用音频或语音模块不会带入上述设备模块。

手机转写、分人、校订和检索按录音轮次隔离。缺少音频或模型时任务等待对应输入，用户暂停的任务保持暂停。手动生成摘要会分块处理现有文稿，自动概览可采样。未转写的音频不在文稿摘要范围内。

[跨平台共享层](docs/media-foundation.md#上层业务能看到什么)提供信号处理、推理调度策略和结果覆盖判断。业务层按任务使用能力，设备与加速后端由适配器选择。Windows、macOS、iOS 目前验证到共享库编译，手机和手表应用仍运行于 Android 和 Wear OS。

## 验证状态与限制

重构前的 0.1.4 已完成构建、Lint、14 项 Kotlin 单元测试及 8 项 Python 测试。Galaxy Watch5（Wear OS 6 / One UI 8 Watch）上，使用合成正弦波验证了 AAC 与 Opus 共 12 组采样率/码率配置，包含一秒切段和解码；24 个 Opus 片段通过结构及 CRC 检查。测试工具为 `tools/probes/CodecProbe.java`，不打开麦克风。

这些测试不代表所有设备可用，也不证明新版麦克风录音、扬声器试听或全天续航均已验收。早期版本的长时运行包含充电时段，不能作为单次充电 24 小时续航证据。尚未完成当前各配置的耗电对照，不承诺 Opus 或更低码率一定更省电。

- 进程被终止或手表重启后需手动重新开始，不自动在后台启动麦克风。
- 异常退出可能损失最近同步周期内的尾部音频；发生调度阻塞时窗口可能更长。未正常结束的 Ogg 会被校验标记。
- 编码可能包含少量尾部填充，文件时长不等于精确采集时长。
- 电量和空间保护存在约 30 秒检查延迟；低音量提示不保证识别所有丢音。
- 正式版通过 GitHub Releases 侧载安装，应用保留本机录音。

建议先做 12 分钟切段与暂停测试，再做熄屏长录及同条件电量对比。请仅在具备录音授权的场景使用。

## 自动构建与发布

[GitHub Actions](https://github.com/Bardielz/koememo/actions) 在推送 master、提交 PR、推送 `v*` 标签或手动触发时执行：Python 测试 → APK 构建 → Kotlin 单元测试 → Android Lint。需要同时安装手表端与手机端时，下载同一次构建的 `koememo-paired-debug`。单独的手表测试包和校验文件在 `koememo-ci-debug` 中，测试报告在 `verification-reports` 中。

合并或推送到 `master` 后，构建与检查通过会在 [Releases](https://github.com/Bardielz/koememo/releases) 自动发布该提交的预览版，标签为 `master-<12 位提交哈希>`。每个预览版都有同次构建的手机 APK、Wear OS APK 和 `SHA256SUMS.txt`。两个 APK 共用本次 CI 的临时调试签名，适合成对测试。预览版标为 **Pre-release**，**Latest** 仍指向正式版。重跑同一提交会补全未发布的草稿，已发布的文件保持原样。

带预发布后缀且与 `versionName` 一致的版本标签（例如 `v0.0.2-beta.1`）沿用标签测试版发布流程。正式版本标签运行构建检查，维护者核验正式签名后发布手机、手表 APK 和 SHA-256 校验文件。PR 与手动构建的产物在该次 Actions 运行页下载。

手机和手表使用同一签名才能通过 Wear Data Layer 配对通信。正式签名证书 SHA-256 为 `96beac733ff40b11c16ebfe131992d420f01b53e9017786ba8071b5d09b8ab2e`。从开发签名切到正式签名前，请先备份录音、文字稿和设置。

**签名区别：** `ci-debug.apk` 使用本次运行生成的临时 debug 密钥，可能无法覆盖本机安装的版本，也不保证不同 CI 构建之间能直接更新。标为 `local-debug.apk` 的附件使用原开发机 debug 签名。遇到签名冲突先导出录音，不要直接卸载。密钥不进入仓库或工作流附件。

## 开发记录

见 [变更记录](docs/CHANGELOG.md)。Git 历史从当前 0.1.4 源码快照开始，按应用、工具、文档拆分导入；之前的版本演进以变更记录描述，不伪造历史提交。

参考：[AudioRecord](https://developer.android.com/reference/android/media/AudioRecord)、[Android 编码格式](https://developer.android.com/media/platform/supported-formats)、[麦克风前台服务](https://developer.android.com/develop/background-work/services/fgs/service-types)。

## 开发工作流

所有后续特性从最新 `origin/master` 创建 `feature/<name>` 分支；修复使用 `fix/<name>`，维护使用 `chore/<name>`。通过 Git 提交、推送分支和 PR 合并到 `master`，不直接在主分支开发。具体步骤见 [贡献指南](CONTRIBUTING.md)。

## 致谢

手机端自动标题、关键词和摘要借鉴 Google AI Edge Gallery 的任务提示模式。生成使用 Gemma 4 E2B，语义查询使用独立的 EmbeddingGemma 模型。手动命名和校订优先于自动输出，回听从原音的定位信息进入。[AI Edge Gallery](https://github.com/google-ai-edge/gallery) · [Gemma 4 格式](https://gemma.ai/get-started/prompt-formatting/) · [EmbeddingGemma](https://huggingface.co/google/embeddinggemma-300m) · [手机端操作](apps/phone/README.md)

手机录音库的浏览、进入详情和返回交互参考了 [Android Reply](https://github.com/android/compose-samples/tree/main/Reply) 和 [Material Components 的列表与详情示例](https://github.com/material-components/material-components-android/blob/master/docs/adaptive/CanonicalLayouts.md)。

手机端的任务动效参考 [corner-dots](https://github.com/sentacraft/corner-dots)。同步、转写和摘要用随主题变化的圆点提示当前状态，暂停、中断和完成后图形静止。

感谢以下项目的作者、模型训练与移植团队，以及公开设备文档和测试资料的维护者。下表标明了各项工作在 KoeMemo 中的用途。随代码、模型和构建产物分发的许可及版权声明仍以各上游和仓库内的 notices 为准。

| 用途 | 项目与贡献 |
| --- | --- |
| 手机端语音识别与模型运行 | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 的 Android 绑定、[X-ASR 流式模型](https://k2-fsa.github.io/sherpa/onnx/x-asr/index.html)及  csukuangfj 的模型转换；[SenseVoice](https://github.com/FunAudioLLM/SenseVoice)、[Fun-ASR / Fun-ASR-Nano](https://github.com/QwenAudio/Fun-ASR)、[FunASR / Paraformer](https://github.com/modelscope/FunASR)、[Qwen3-ASR 与 ForcedAligner](https://github.com/QwenLM/Qwen3-ASR) 的转写及对齐工作；[llama.cpp / ggml](https://github.com/ggml-org/llama.cpp) 的 GGUF 运行时、量化及移动后端；[ONNX Runtime](https://github.com/microsoft/onnxruntime) 的端侧推理。各模型的具体适配与权重来源见[手机说明](apps/phone/README.md)。 |
| 录音交互 | [Samsung One UI](https://design.samsung.com/global/contents/one-ui-7/) 的信息层级、[Galaxy 录音机](https://www.samsung.com/us/support/answer/ANS10000942/) 的边听边读与 [ColorOS](https://www.oppo.com/en/newsroom/stories/oppo-color-os-17-smooth/) 的触控反馈。手表参考 [三星圆屏信息布局](https://design.samsung.com/global/contents/view/one-ui-9-watch) 与 [Wear OS 圆屏适配](https://developer.android.com/training/wearables/views/layouts)。 |
| 播放器关键词底纹 | [Telegram 聊天壁纸](https://core.telegram.org/api/wallpapers) 的底色与底纹强度分离、[watermark-js-plus](https://github.com/zhensherlock/watermark-js-plus) 的网格排版、[Ant Design Watermark](https://github.com/ant-design/ant-design/blob/cc3be0d7677e19addfa0a5b50557160b35275adb/components/watermark/useClips.ts) 的交错平铺图块，以及 [Android WaterMarkDrawable](https://github.com/xinyuan4android/Watermark/blob/7e1e3544b4f25af9b60ff697423a0509a2058329/watermark/src/main/java/com/pcitc/watermark/WaterMarkDrawable.java) 的控件背景绘制。KoeMemo 使用原生 Canvas 和 BitmapShader。 |
| 实时字幕阅读 | [LrcView](https://github.com/wangchenyan/lrcview) 的当前行跟随和手动拖动阅读交互。 |
| 回听时的文字呈现 | [Apple Music 同步歌词](https://support.apple.com/en-us/105076)、[iPhone 语音备忘录文稿](https://support.apple.com/guide/iphone/iph00953a982/ios) 和 [减弱动态效果](https://support.apple.com/guide/iphone/iph0b691d3ed/ios) 的时间定位与阅读交互。 |
| 发言人、语音区间与音频实验 | [pyannote.audio](https://github.com/pyannote/pyannote-audio) 的发言区间模型，[3D-Speaker](https://github.com/modelscope/3D-Speaker) 的 CAM++、ERes2Net，[FunASR](https://github.com/modelscope/FunASR) 的 FSMN-VAD 与谱聚类，[Silero VAD](https://github.com/snakers4/silero-vad) 的语音概率模型。[RNNoise](https://github.com/xiph/rnnoise) 用于手表降噪对照；[SpeexDSP](https://github.com/xiph/speexdsp)、[WebRTC](https://webrtc.googlesource.com/src/)、[GTCRN](https://github.com/Xiaobin-Rong/gtcrn) 用于嵌入式降噪调研，[miniaudio](https://github.com/mackron/miniaudio) 用于移动音频前端开发。 |
| 文字理解、校订与检索 | Google 的 [DiarizationLM](https://huggingface.co/google/DiarizationLM-Gemma-4-E4B-v1) 为文本分人校订调研提供了对照。[Gemma](https://ai.google.dev/gemma) 和 [EmbeddingGemma](https://huggingface.co/google/embeddinggemma-300m)，Luigi 的[中文 Meeting Agent](https://huggingface.co/Luigi/gemma-4-E2B-meeting-agent-zh)，以及 ggml-org 发布的转换权重。感谢 Zhiyuan Tang、Dong Wang、Shen Huang、Shidong Shang 公开 [ChFT](https://huggingface.co/datasets/tzyll/ChFT) 和 [ChineseHP](https://github.com/tzyll/ChineseHP)，分别启发了带上下文的局部纠错对，以及从识别文本提取拼音提示的方法。 |
| 会话待办与原音回听 | [饭耳 FanEar](https://fanear.fandao.dev/faq/) 的待办卡可回听原话，为会话内确认承诺的交互提供了参考。 |
| 会话热词与文字后处理 | [haoone-app](https://github.com/minghe36/haoone-app) 的术语与常见错词配置、转录后校订和语义拆行流程为本场术语设计提供了参考。 |
| 文字稿组句和段落 | [stable-ts](https://github.com/jianfch/stable-ts) 将标点、停顿和长度作为可组合的分段条件。[WhisperX](https://github.com/m-bain/whisperX/blob/main/whisperx/SubtitlesProcessor.py) 使用词级时间与标点选择字幕断点。手机阅读页参考两者处理跨识别窗口的长句，并参考 [WhisperX 的逐词归属](https://github.com/m-bain/whisperX/blob/main/whisperx/diarize.py) 比较词时间和发言区间的交集。 |
| 转写、流式与对齐方案对照 | [Whisper](https://github.com/openai/whisper)、[whisper.cpp](https://github.com/ggml-org/whisper.cpp)、[Whisper-Streaming](https://github.com/ufal/whisper_streaming)、[WhisperX](https://github.com/m-bain/whisperX)、[Vosk Android](https://github.com/alphacep/vosk-android-demo) 和 [Kaldi](https://github.com/kaldi-asr/kaldi) 为离线识别、稳定前缀、时间对齐和轻量模型选型提供了参考。 |
| 随身录音与同步 | [Wrist Recorder](https://github.com/tberghuis/WristRecorder)、[memrii](https://github.com/simplee-labs/memrii)、[Recly](https://github.com/rokrokss/recly) 的独立采集、断点续传和本地转写实践。[Auday](https://auday.ai/faq)、钉钉 A1、Plaud Note / Note Pro、科大讯飞 AI 录音卡和 soundcore Work 提供了产品体验与软硬件分工的对照，原始资料收录于[录音卡调研](docs/recorder-card-architecture.md)。 |
| 阅读交互与工程组织 | [BBC React Transcript Editor](https://github.com/bbc/react-transcript-editor) 的文字与播放联动启发了按已验证的音频时间区间高亮和点字回听，[AndroidFastScroll](https://github.com/zhanghai/AndroidFastScroll) 的拖动位置预览与 Codex 对话刻度启发了可换边的段落滑轨、摘录浮窗，[Material Components for Android](https://github.com/material-components/material-components-android) 的界面组件。[Now in Android](https://github.com/android/nowinandroid)、[Android Showcase](https://github.com/igorwojda/android-showcase)、[Kotlin DDD 示例](https://github.com/ttulka/ddd-example-ecommerce-kotlin) 为功能分层和依赖方向提供了参考。另感谢从项目中抽取的 [FieldSignalKit](https://github.com/Bardielz/FieldSignalKit) 通用采集与遥测基座。 |
| 平台能力与协处理器调研 | [Android / Wear OS](https://developer.android.com/training/wearables)、[AndroidX](https://github.com/androidx/androidx)、三星 [Galaxy Performance SDK](https://developer.samsung.com/galaxy-performance/overview.html) 和 [Health Sensor SDK](https://developer.samsung.com/health/sensor/guide/getting-started.html) 的文档和示例。AOSP CHRE 的 [audio_world](https://android.googlesource.com/platform/system/chre/+/refs/heads/main/apps/audio_world/)、Exynos ABOX/VTS 驱动、[NXP MCUXpresso SDK 示例](https://github.com/nxp-mcuxpresso/mcuxsdk-examples) 的 DSP 录音方案，以及 [Qualcomm Hexagon / QNN](https://docs.qualcomm.com/bundle/publicresource/topics/80-63442-10/htp_backend.html) 的端侧加速资料用于判断设备能力边界。 |
