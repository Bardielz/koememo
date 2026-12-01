# 安卓手机端

首页按日期展示录音。未命名的录音以开始时间作为标题，已命名的录音另列开始时间。每行同时显示来源和本机音频状态。点放大镜可搜索并按手机或手表筛选；收起搜索后仍可看到已选来源，点「全部」恢复完整列表。

录音库的列表、搜索、同步状态和回听交互见[手机 Material UI 源码对照](../../docs/phone-material-ui.md)。

**手表同步路径。** 手机通过 FieldSignalKit 的 Wear Data Layer 适配器发现已配对设备和读取清单。首次连接时若估计尚缺至少 8 MiB、手表未录音且双方已有可用 IPv4 Wi-Fi 时，尝试带证书固定的一次性 HTTPS 隧道。两端均支持新版协商时，手机按手表报告的 Wi-Fi 网段选取监听地址，可以同时连接上游 Wi-Fi 并向手表共享热点。若传输中断，第一次自动重试走系统通道；再次中断后，新版设备在第二次重试时重新评估一次直连。界面显示「Wi-Fi 直连」或「Wear 系统通道」。Wear OS 选择系统通道的实际路由。小任务、未支持直连的旧手表和直连协商失败时使用系统通道。中断后从已有文件偏移续传，两条路径使用同一套 SHA-256 校验和回执。

在仓库根目录执行 `apps/watch/wearos/gradlew -p apps/watch/wearos :phone:assembleDebug :app:assembleDebug`。将同一次构建的 phone-debug.apk 安装到安卓手机、app-debug.apk 安装到配对手表。两端需要相同的 applicationId、签名和可用的 Google Play services。

手机点击“从手表同步”。已关闭片段保存在手机应用私有目录。点一次录音即可进入回听页。手机前台服务负责同步。返回桌面或重新打开页面可以继续当前任务。允许通知后也可从通知暂停。手表将发送交给系统调度任务，发送期间显示通知。临时断线后，手机先按 2、4、8 秒间隔重试；仍未连接时，系统会在后台退避重试，继续写入已有临时文件。点「暂停」会取消待执行的重试，之后需手动继续。手表保留源文件。在一加 12 的 ColorOS 上，切换应用后系统仍可能冻结传输进程，即使该应用已设为「完全允许后台行为」。若进度持续停住，回到录音库继续收取已校验文件之后的数据。第一版由用户在手机前台发起，支持一台可达手表。

**跨设备录音。** 在「录音来源」可分别勾选手机与手表。在手表页点「开始录音并传到手机」确认，手机接收表端逐批写出的编码数据。手表已在录音时，点「将本次录音传到手机」会从本轮开头接收。两路分别归档，实时字幕使用手机所选麦克风。手机的停止按钮会结束由它发起的录制；对于原先独立运行的手表录音，只结束接收。断连后手表仍保存原件，可用常规同步取回。

**手机独立录音。** 在录音库点底部圆点，首次授权后立即收音。点旁边的「录音来源」可选择内置麦克风或已连接的通话蓝牙耳机。首批音频到达后，按钮显示已录时间与方形停止图标。返回桌面或熄屏后由麦克风前台服务继续。点「停止录音」或使用系统录音通知即可停止并保存。按所选输入和 AAC 编码器的能力协商采样率；设备声明支持双声道时优先尝试立体声，否则使用单声道，约每五分钟关闭一个文件，停止时保存最后一段。系统更改输入时会结束本次采集。手机和耳机录音都在本机进入原有的回听、分人、转写和导出流程。开启实验功能后，会话日志同时保存实际编码器名、系统报告的硬件加速标志和系统降噪状态。

**会话待办。** 在整场文字稿右上角菜单选择「会话待办」。手机按本地中英文规则查找明确承诺，例如「我周五发你报价」或 “I will send the quote tomorrow.”。点开候选可回听、改事项、负责人和约定时间，或者忽略。缺少可靠发言人或明确日期时相应字段留空。音频定位使用已有的词、字幕或识别窗口时间，只有窗口时间时从该窗口起点回听。确认记录独立保存在该会话里，完善文字稿或切换模型后仍能查看。点已确认事项里的「去日历设置提醒」后，在系统日历选择日期、提醒时间并保存。

**状态栏实时录音。** Android 16 及以上通过标准 Live Updates 请求展示；ColorOS 可将这条通知呈现为流体云。系统控制胶囊和展开卡片的布局。通知使用系统计时器，单行字幕优先显示当前草稿，定稿后显示最新一句。一加 12 的流体云展开卡片在标题行显示这句字幕，其他使用标准布局的设备可在正文中显示字幕。支持展开长正文的系统还可同时显示上一句与草稿。「查看全文」打开该场文字稿，「停止并保存」结束录音。锁屏字幕默认关闭，可在实验设置更改。[Android Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update) · [ColorOS 流体云说明](https://www.coloros.com/article/A00000075/) · [FluidCapsule 的 ColorOS 实测记录](https://github.com/Venompool888/FluidCapsule/blob/main/docs/COLOROS.md)

**边录边转写。** 在录音库开启「边录边转写」。首次点击会下载约 128 MiB 的模型包。手机显示进度，校验压缩包和四个模型文件后自动启用。以后可离线切换，下载失败可点开关重试。选好手机或耳机麦克风后，AAC 保留采集端协商的采样率与声道。实时字幕从同一批音频取样，在推理线程合并声道并连续转换成模型使用的 16 kHz 单声道。首页录音条跟随显示最新两行字幕。上拉底部半透明录音条或点右侧展开箭头，可展开歌词式字幕浮层。当前句在阅读区中部高亮，换句时轻轻上移，已说过的句子以较浅的颜色保留。上翻可停留阅读，滚回底部后继续跟随。关闭「边录边转写」会隐藏箭头并禁用上拉。说话时显示可修订的临时字幕，停顿或停止录音后保存定稿。在会话里点「文字稿」可按句回听。录制时的字幕会标出识别缺口。点「完善文字稿」可随离线进度逐段更新；已标出的缺口也可点「只补这一处」，仅对该区间推理。长按字幕可校订或恢复；菜单里的「录制时原文」可回查未经修改的字幕。缺少可靠时间映射时保留原字幕，发言人分析和校订仍在同一份稿子里查看。[中英 X-ASR 160 ms INT8 模型下载](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-160ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.tar.bz2) 如果实时模型未能启动或中途出错，手机继续录音。正常停止并保存后，可对最后一句定稿之后的缺口单独补转。

录音和实时转写的操作文案支持简体中文和英文，默认跟随系统。Android 13 及以上也可以在系统的应用语言设置中选择。实时字幕、落盘文字和回听时显示的句子均保留 ASR 原文，中英混说也按原文保存。现有离线转写和发言人分析可在「文字稿」中使用。

录音停止并保存后，点首页的「打开刚保存的录音」。打开后即可上下滑动查看带时间的原话，点一句即可从对应位置回听。文件身份和时间轴决定可回听位置，时间映射缺失时会提示。返回录音库仍可从日期或来源找回更早的会话。

**双端时间线。** 分别在手机、手表开始录音，结束后把手表会话同步到手机。在任一会话定位到要核对的声音，点「双端时间线」选择另一个音源。按设备各自的音频帧、单调时钟和录制时的系统时间换算；手表省略静音时可跳至下一个已知重合点。两台设备应启用自动校时。系统时钟偏差与音频链路延迟都会影响对齐精度，缺少采集时间戳的旧会话仍可独立回听。

回听页将播放和暂停放在中央，左右按钮可后退或前进 15 秒。拖动进度条时显示预览时间，松手后定位。已知整场时长时可跨文件定位；缺少时长时按当前音频的可用范围定位。交互参考 [Apple 语音备忘录回放控件](https://support.apple.com/guide/iphone/play-it-back-iphebbd067ce/ios) 和 [Point-Free VoiceMemos 的播放状态与进度更新](https://github.com/pointfreeco/swift-composable-architecture/blob/bf66bd83f3165fe4f5fdb9a6c99249276505723e/Examples/VoiceMemos/VoiceMemos/VoiceMemo.swift)。

录音库按日期分组，同一天的录音显示开始时间。可选「全部」「手机」「手表」筛选来源，并输入日期（例如 `11-20`）或名称缩小范围。蓝牙耳机录制的会话归入「手机」。打开已同步的手表录音时，首个可用片段核验通过后即可回听，其余片段、整场时长和文字稿继续加载。点「播放这次录音」连续回听，离开回听页面时自动暂停；返回仍保留的页面可从原位置继续，手机录音与整份手表归档直接展示全文，点原话可回听，长按可校订。已生成的摘要和关键词在首段之前，向下滑动即可读正文。打开某次手表录音可直接阅读该轮原文、定位原音和收藏段落；名称、摘要和收藏按轮次保存。时间轴或音频尚未同步时显示等待。整份归档的校订与转写从「查看完整归档与文字稿」进入。总时长已知时可拖动整场进度条。返回录音库会保留筛选、搜索词和列表位置，较早会话缺少可靠日期时按原名列出。

播放进度只累计可回听的音频。旧录音缺少完整时间轴时，跨录制轮次的先后顺序可能无法还原。

列表中的一条录音对应一次记录。默认名称如「09:45 的录音」，时间表示开始录制的时刻。打开这条录音，点右上角菜单里的「重命名录音」，可改成自己的名称，例如「周一项目讨论」。名称保存在这台手机上，可用于搜索，清空后恢复默认显示。

需要导出或单独处理文件时，从右上菜单进入「音频文件」。可按编号、时间或文件名筛选；有可靠映射时显示录制时间，旧录音显示存入时间。点文件右侧的更多按钮导出或查看本段文字稿。录音页可查看标记和运动与心率，右上菜单提供录制详情。上次手表清单记录了获取时间和当时已关闭的文件；分子是手机已收到且与该清单哈希匹配的数量。时间轴可以稍后到达。已匹配音频的时长来自编码时间戳，静音省略扣除恢复时补回的音频。采集轮次内的未覆盖时长按最终采样数减去省略区间与本地可定位音频计算；两次采集之间的暂停单独于此计算。缺少时间轴或最终采样数时显示未知。

首次从[官方模型目录](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/main)取得 `model.int8.onnx` 和 `tokens.txt`，放入同一文件夹后在应用内选择该目录。应用校验两个文件的 SHA-256，此后在手机 CPU 离线识别。点「完善文字稿」处理任务执行时已经同步的片段，新到的片段可再次点按补齐。每路任务复用已加载的模型。返回桌面、切换页面后可继续；系统可能延后或中断任务，允许执行时从已保存的定稿位置继续。手动暂停后由用户继续。安卓强行停止应用后需重新打开并手动继续。

已保存的窗口可跨文件搜索，点文字从该窗口起点回听。长按文字可校订或恢复识别原文；校订绑定来源文件和内容哈希。后端返回可靠的词元时间和时长时，会保留这些证据；其余结果按窗口回听。模型缺失时可以查看已有结果和播放录音。音频和识别文字存放在手机应用私有目录。

## 远处人声增强

手机「实验功能 → 转写时增强远处人声」适合低频轰鸣中偏轻的讲话，首次使用需打开实验总开关和该选项。实时字幕在混音、重采样后处理，离线转写在音频解码后处理。两者均在识别前使用 90 Hz 高通滤波，按五个频带估计背景能量，衰减持续噪声，对高于背景的弱信号施加增益，再等量混入高通后的输入以保留辅音细节。混合后各频带的增益最高约 8 dB，输出端限制峰值。背景音乐、其他人讲话与目标人声频率重叠时，增强也可能放大干扰。

该选项作用于下次实时字幕和新开始识别的音频文件。离线文件在首个识别窗口保存时记住所用配置，之后续跑沿用原配置。回听使用原录音，已有文字和发言人分析独立保留。

## 连续转写与恢复

手机文件和手表同步文件约每 250 毫秒解码一批。文件 ASR 与实时 GGUF 共用 16 kHz 采样时钟、短句推理和定稿事件。离线只请求定稿，实时可修订草稿，X-ASR 继续使用其原生流式解码。远处人声增强只作用于 ASR；发言人分析复用文件解码与重采样代码，仍独立读原音。

通常在约 700 毫秒安静后提交。连续讲话接近 12 秒模型缓冲上限时，优先利用短停顿；达到上限时利用词时间或比较有无右侧上下文的两次识别，下一次推理最多带入前一秒的声音。文本衔接不确定时重新识别新增音频。长句边界仍可能有模型识别错误。保存的帧位置、文字、可用的词时间和重叠长度用于重建断点；翻页、暂停、进程重启后可复用已提交的文字。已有文字、手工校订和旧断点继续读取。

整场处理时，属于同一录制轮次且时间线首尾相接的文件可借用上一文件的声学上下文。缺文件、不同轮次及已知的静音省略处会断开上下文。点击文字仍定位到所属文件；阅读段落与模型窗口分开计算。

## 选择端侧转写模型

实时转写和离线转写分别选择后端。实时字幕默认采用原版 X-ASR CPU 编码器。已导入原版模型的 SM8650 安卓 ARM64 手机可在「实验功能」开启总开关，再点「下次实时转写的编码器」选择单路 CPU 版。可以随时切回原版。

导入下表中的一套 GGUF 权重后，在「实验功能」打开总开关并选择实时字幕模型，下次开始手机录音时生效。列表按已安装的模型及设备支持的处理器显示。Qwen 和 Fun-ASR 复用同一个本地推理进程，录音中反复修订当前短句，停顿后保存定稿。手机录音线程与推理线程分开，推理跟不上且队列已满时，文字稿会标记缺口，原音仍继续录制。[Android 流式 SDK 接入说明](../../packages/android/streaming-asr/README.md)

在电脑的 Python 3.11+ 虚拟环境安装 `onnx==1.23.2`、`onnxsim==0.8.1` 和其 ONNX Runtime 依赖，运行 `python tools/asr/prepare_streaming_encoder.py 模型目录`。将生成的 `encoder.single.int8.onnx` 放到手机可选的文件夹。脚本和手机均校验结果摘要。这个准备步骤只针对上方下载的特定模型版本。

录音库右上角「批量转写」可多选当前列表中已同步的录音，沿用最近选择的转写模型和处理器。「转写队列」显示运行、等待调度和排队状态，可优先处理某份录音或将其移出队列。相同录音和模型重复加入会去重。普通后台任务最多两路；从文字稿优先启动任务时，排队中的录音可占用其中一路。开启边录边转写会为实时字幕预留一路，后台在当前识别窗口保存后释放模型，字幕结束后从检查点继续。只打开页面或回听不会抢占。两路计数针对 ASR，模型和设备决定实际吞吐。

整场或单段离线转写可以在文字稿菜单「新转写任务的运行条件」选择「仅充电时运行」。设置在下一次开始或继续任务时生效。系统撤回运行条件时保存已有进度，并在条件满足后继续。已缓存的文字向量可直接复用，同一模型和后端有过期条目时才启动推理。

打开一场录音的「文字稿」，点当前模型名，选择模型和处理器。首次使用时，点「导入模型」选择含下表两个文件的目录。应用核对 SHA-256 后将权重保存到私有目录。同一模型的三种处理器共享权重。

| 模型 | 本地文件 | 手机后端 |
| --- | --- | --- |
| SenseVoice | `model.int8.onnx`、`tokens.txt` | CPU |
| [Fun-ASR-Nano-2512](https://huggingface.co/FunAudioLLM/Fun-ASR-Nano-GGUF/tree/46e849502a867080d66d351b8dfb1018b607e509) | `funasr-encoder-f16.gguf`、`qwen3-0.6b-q8_0.gguf` | CPU、Adreno GPU、Hexagon NPU |
| [Qwen3-ASR-0.6B](https://huggingface.co/ggml-org/Qwen3-ASR-0.6B-GGUF/tree/b98bf4381df3b400b929dcaff0dc83b6dafe221b) | `mmproj-Qwen3-ASR-0.6B-Q8_0.gguf`、`Qwen3-ASR-0.6B-Q8_0.gguf`，合计约 1.02 GB | CPU、Adreno GPU、Hexagon NPU |
| [Qwen3-ASR-1.7B](https://huggingface.co/ggml-org/Qwen3-ASR-1.7B-GGUF/tree/3b2c29585c2180452ccb14d3b6b58127f352400d) | `mmproj-Qwen3-ASR-1.7B-Q8_0.gguf`、`Qwen3-ASR-1.7B-Q8_0.gguf` | CPU、Adreno GPU、Hexagon NPU |

两类 GGUF 模型都提供通用 ARM64 CPU 路径。表中的 GPU 和 NPU 选项由设备适配器提供，音频编码器在 CPU 上运行，所选处理器承担语言解码。Fun-ASR 的 Adreno 路径使用 14 个解码层，其余层在 CPU 上运行。一加 12 的对照中，全层 Adreno 卸载曾将清晰语音识别成重复标点。应用会检查所选加速器的层分配，初始化失败时显示错误，可手动改选 CPU。一次任务复用已加载的权重。新文件连续输入，已产生旧版 15 秒断点的文件沿用原流程至完成。

验证实际部署时，可在 `adb logcat -s KoeMemoASR:I` 中查看初始化成功的 `encoder`、`decoder` 以及已卸载和可用的解码层数（`offloaded_layers`、`total_layers`）。用同一条带参考文字的 PCM 运行 `ProcessorTranscriptionTest` 时，传入 `foreground=true` 并解锁手机。每组独立打开验证页，分别记录模型加载和转写耗时。

模型和处理器在任务开始时固定。各组合各自保存文字、校订与进度，切回 SenseVoice 可继续使用原有结果。同一会话中，使用相同分人模型的处理器组合共用发言人编号和名称。

离线 GGUF 的 CPU 进程启动前会读取 Android 的当前可用内存和低内存阈值。若预留该阈值后容不下编码器和解码器的权重文件，会提示选择小模型或稍后继续。模型运行还需要工作内存，已经通过预检的任务仍可能被系统中断。已提交的转写进度可以继续使用。

构建手机 APK 需要 Python 3、Git 和 Android NDK r27c（`sdkmanager 'ndk;27.2.12479018'`）。首次构建会获取固定版本的 [Fun-ASR 源码](https://github.com/QwenAudio/Fun-ASR/tree/5df2b86c73d19fb9afca24411e4a052d9113e619/runtime/llama.cpp) 和 [llama.cpp Snapdragon 运行库](https://github.com/ggml-org/llama.cpp/releases/tag/b12830)，校验后缓存在 Gradle 用户目录。模型权重另行导入。

## 区分发言人

打开一次录音 →「文字稿」，点「发言人」即可开始分析，也可选择本次录音的自动分析或切换分人方法。首次使用时，把对应的两个文件放在同一文件夹，点「导入发言人模型」。应用校验 SHA-256。

**FSMN-VAD 与 CAM++ 路线**使用官方 FSMN-VAD 划出语音区间，CAM++ 按 1.5 秒窗口、0.75 秒步长提取声音特征。手机在本地做谱聚类，再把同一会话中匹配的声音关联到已有编号。发言人分析在 CPU 上运行，文字转写仍可选 CPU、GPU 或 NPU。按上游短音频规则，一批少于 20 个有效声纹窗口时会归为一人，短对话可能漏掉换人。[Fun-ASR 官方组合示例](https://github.com/QwenAudio/Fun-ASR#speaker-diarization) · [FunASR 聚类实现](https://github.com/modelscope/FunASR/blob/main/funasr/models/campplus/cluster_backend.py)

- 下载 [fsmn-vad.gguf](https://huggingface.co/FunAudioLLM/fsmn-vad-GGUF/blob/6840bae4c5c92ee8c04faaf4db23dd0105098d7f/fsmn-vad.gguf)。
- 下载 [3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx)。

**pyannote 与 ERes2Net 路线**使用以下模型。两套方法均可与任意转写模型搭配；同一分析方法下复用名字和区间。

- 从 `sherpa-onnx-pyannote-segmentation-3-0.tar.bz2` 解压 `model.int8.onnx`。[分段模型](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-segmentation-models)
- 下载 `3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx`。[声音特征模型](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models)

点「区分本次发言人」后，手机在本地分析已收到的原音。界面显示当前文件序号、已保存段数和正在分析的秒数范围。每个最长 60 秒的窗口完成后保存，退出页面后后台分析继续，暂停后可从已保存窗口继续。分析和转写可以分别进行。点发言人旁的「回听」核对，点「命名」设置本次录音内的名字。返回文字稿即可看到标签。清空名字恢复匿名编号。

手机按最多 60 秒一批分析 16 kHz 单声道音频，在同一会话内匹配编号。Fun-ASR 使用聚类后的声音特征中心，pyannote 路线使用单人发言区间的声音特征。噪声、轮次过短、重叠或声学环境变化可能使一个人被拆为多人，或不同人被归到同组。有可靠词元时序时按发言区间拆开显示；缺少细粒度时序或有重叠时会标出多种声音。真实腕录上的错误率仍待验证。

一加 12 的 Fun-ASR 自测将两位说话人各自的五条不同录音交替拼接。十条录音的中点均标到了对应的同一人，静音样本没有生成发言区间。另一次将同一段双人英语录音原样循环三遍的测试产生了九个编号，重复音频可能造成过度分人。[公开语音样本](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models)

## 文字稿阅读

有词时间戳时，颜色只跟随正文里有明确归属的词。同一人独占的时间必须超过词时长的一半；同时讲话的时间不计入任一人的独占时长。没有词时间戳时，只有单一发言人有足够覆盖才给句子着色；同一识别窗口包含多句时还要求完整覆盖。缺少证据的文字保留中性色。手动改写后不沿用旧词的位置。可按名字搜索，点击标题管理发言人，点击正文回听，长按校订。

分段先看录音是否连续，再看句末与停顿。同一句里短暂的词级归属变化可以只换颜色。词间停顿达到 2 秒、或句末后停顿达到 650 毫秒时可以换段。连续发言在第三个完整句末或累计约 120 个字符后的句末换段。缺少时间戳时沿用原有句子边界。

侧边保留 24 dp 宽的平面刻度，最长一条表示阅读位置。拖动快速翻段，两指从刻度开始张开可放大局部范围，捏合回到全稿。浏览时显示到分钟，轻点固定后显示到秒。预览就地显示发言人和经校订的原文摘录，缺少可靠时间时显示段号。点卡片上的书签可收藏或取消，再从文稿菜单回到已收藏的原段。点正文、再点同一刻度或按返回可收起预览。文字搜索和发言人筛选会缩小可浏览范围。菜单可调整左右位置，读屏和方向键也可操作。

交互参考了 [BBC Transcript Editor](https://github.com/bbc/react-transcript-editor) 的时间定位编辑、[WhisperX](https://github.com/m-bain/whisperX/blob/main/whisperx/diarize.py) 的时间区间归属，以及 [AndroidFastScroll](https://github.com/zhanghai/AndroidFastScroll) 的拖动定位。手机端直接使用已有 Android 列表和会话时间轴。

## 文字稿实验

打开手机「实验功能」总开关，在整场文字稿的右上菜单进入「文字稿实验」。模型按需从本地目录导入，校验 SHA-256，使用随 APK 安装的 ARM64 运行库。骁龙 8 Gen 3（SM8650）默认优先 Hexagon NPU，在「推理处理器」中可改选 CPU。运行时确认权重层实际分配到 HTP0，NPU 初始化或工作进程失败时用通用 CPU 重试。其他机型默认通用 CPU。实验处理打开页面时已保存的文字和人工校订。要纳入之后的转写或校订，重新进入页面。

| 用途 | 从指定版本下载的文件 |
| --- | --- |
| Meeting Agent 中文 | [根目录 Q4_0 GGUF 和同目录的 system_prompt.txt](https://huggingface.co/Luigi/gemma-4-E2B-meeting-agent-zh/tree/bc219ef2c009075285d58fa0296ad6c0588a6b3f)，均放入同一个导入目录 |
| Gemma 4 E2B 原版 | [gemma-4-E2B_q4_0-it.gguf](https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf/tree/675cff42a74c774d6cb76f76d8eacb49b48c9b93) |
| EmbeddingGemma 1 文字编码器 | [embeddinggemma-300M-Q8_0.gguf](https://huggingface.co/ggml-org/embeddinggemma-300M-GGUF/tree/0f741b5a6585bd53aeb15cd1372c56f2a0f65e12) |
| EmbeddingGemma 2 文字编码器 | [embeddinggemma-2-Q8_0.gguf](https://huggingface.co/ggml-org/embeddinggemma-2-GGUF/tree/6ea3e3a309d12a4779cfda98b8c19800d2d5da71) |

**比较两种纪要。** 选择同一文件内的一组文字，手机依次加载两种模型，用相同的原话、时间、发言人提示和贪心解码提取要点。页面按处理器偏好分别保存两份输出、实际使用的后端和耗时。引用时间与输入匹配时可点回原音。输出格式或引用无效时展示原始输出供核查。时间匹配只证明可以定位，内容和责任人仍需回听确认。

**找原话。** 阅读页按文字或发言人即时查找。打开「文字稿实验」，导入 EmbeddingGemma 1 或 2，建立这场录音的索引后，可换一种说法查询。文档和问题使用各自的检索提示，同一模型、后端内以归一化向量的余弦相似度排序。结果带回原文位置，文字已修改或音频指纹不匹配时需要重建或重新校验。每次建索引复用仍有效的窗口。可回听的实时定稿和手工修订也能直接查询，离线转写覆盖同一段后按阅读页规则去重。音频定位不完整的定稿仍可在阅读页按原文查找。点语义命中回听前会再次核对文字和全部相关音频。

**自动标题、关键词和摘要。** 手机启用实验功能并已导入 Gemma 4 E2B 原版后，实时录制保存定稿或离线转写产生文字会触发本地生成。录音详情的菜单也可以手动生成。标题用于录音库，关键词和摘要在详情中展示。手工命名优先，清除手工名后可以恢复自动名。输入只含已经保存的正文，保留人工校订，过滤缺口提示和纯停顿语。长稿从头至尾均匀取六处摘录，界面会标注「根据文字摘录」。模型只为相应录音生成内容，独立手表轮次各自保存。无原文或模型未导入时仍可通过原录音时间查找和回听。

手机使用已导入的 GGUF 和现有端侧进程。任务划分参考了 AI Edge Gallery 的 Prompt Lab：同一文本模型承担受约束的提炼任务，原文检索由独立编码器处理。LiteRT 社区也发布了 E2B 的 `.litertlm`，Kotlin API 可以为不同执行器创建引擎；该格式需要对应运行时。社区标为 QCS8275 的预编译 NPU 文件面向对应的板卡，不能据此判定一加 SM8650 的执行结果。[Gallery 的任务示例](https://github.com/google-ai-edge/gallery/wiki/4.-Using-Core-AI-Capabilities) · [LiteRT Community 模型卡](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) · [LiteRT-LM Kotlin API](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md)


## 录音上下文

同步后进入会话，点「运动与心率」，可以查看整个会话内可对齐的 15 秒窗口。点「按活动强度」会把手腕活动较强的窗口排在前面，点窗口回听。进度条拖动、会话标记和转写窗口都使用对应片段的播放偏移。每窗显示腕部活动强度、有效心率范围、有效与收到的心率样本数，以及缺少有效读数的秒格数。没有心率样本和有回调但全部无效分别显示。此功能需要两端支持上下文同步，且手表录音时已开启运动和心率实验。

**系统健康记录。** Android 14 及以上可在录音阅读页菜单打开「Health Connect 健康记录」，分别授权读取运动、步数、心率。一加用户可在三星健康和 Health Connect 两边的权限设置中允许三星健康写入。来源可以包含手机及其他已授权设备。查询限于前台打开的单次录音，需要时间轴提供可靠的起止时刻；可在菜单刷新迟到的数据。为了找到在录音前已经开始的运动或心率记录，查询会向前查找最多 24 小时，展示时按实际录音区间裁剪。更早开始的长记录可能缺失，历史访问受系统授权范围限制。

文稿上方分别标出手表测量窗口与 Health Connect 摘要。同类运动取重叠区间的并集，步数优先使用系统聚合；缺少聚合时只合计来源唯一、无重叠且完整位于录音内的记录。点句子回听才展开局部测量，匹配的是佩戴者在音频实际覆盖时段的心率。缺测、离腕或信号不足均不补值。系统健康记录只留在阅读页内存，离页释放，不参与转写、摘要、模型请求或同步。停用入口位于同一菜单。

## 实机同步验证

同步通知用系统进度条显示这批清单中已处理的位置，范围涵盖所有日期。查找手表、读取清单或等待重试时显示不定进度。点通知打开录音库，点「暂停同步」可中断传输。录音通知保留系统计时与「停止并保存」；如果实时字幕出现缺口，会提示该时段可用原音补转。字幕恢复后显示新内容。实现参考 [AndroidX Media3 下载通知](https://github.com/androidx/media/blob/8c6678b657ede1e7883fc164ef73ed483c7796c3/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/offline/DownloadNotificationHelper.java) 及 [Simple Voice Recorder 录音通知](https://github.com/SimpleMobileTools/Simple-Voice-Recorder/blob/db0d3e30b7088b9bff5b385c32a22b432673c351/app/src/main/kotlin/com/simplemobiletools/voicerecorder/services/RecorderService.kt)。

若手机提示 `Wearable.API` 不可用，先在 Galaxy Wearable 中完成 Watch5 的配对设置，确认手表显示已连接，再回到 KoeMemo 点击“从手表同步”。国行 Wear OS 配套服务的包名为 `com.google.android.wearable.app.cn`，手机端在清单中声明了对该包的可见性。

使用 debug 包且两端已授权 ADB 时，等手机收到至少三段录音，在仓库根目录运行以下命令。脚本对照两端文件的 SHA-256，并检查手表保存的回执。可用 `--samples` 调整抽查数量。

```sh
python3 tools/sync/verify-device-transfer.py --phone "$PHONE_SERIAL" --watch "$WATCH_SERIAL"
```

## 按需和定时启动

手机请求可由 WearableListenerService 在手表后台接收。手机没有连接时下次手动重试。后续自动同步可用唯一 WorkManager 作业，由充电、非低电量条件约束；周期最短 15 分钟，Doze 可能延迟。需要在任务执行时检查对端可达性，普通网络连接条件不能代替配对节点检查。

定时录音建议采用预约时间 → 手表通知 → 用户点击打开录音界面 → 启动 microphone 前台服务。手机按需发起录音也采用相同的手表确认入口。Android 的后台启动豁免和麦克风的使用中权限是两项独立限制，精确闹钟本身不能保证无人操作时启动麦克风。定时任务和预约录音属于后续功能。

[后台接收事件](https://developer.android.com/training/wearables/data/events) · [周期调度](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest) · [麦克风启动限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)

## 双端同步性能统计

手机另有「实验功能 → 离线转写性能与电池日志」。开启实验总开关及此项后，离线转写在任务开始和结束或中断时记录 `files/metrics/inference.jsonl`，到 1 MiB 后轮换并保留上一份。统计包含模型及处理器、运行时间、应用进程累计 CPU 时间和设备可提供的电池状态，不记录原话。电池读数覆盖整机，应用进程 CPU 时间不含独立的原生模型子进程。比较能耗时需在同一设备离电、相同音频和相同屏幕条件下重复测量。

手机开始同步时会保存会话编号。传输期间进程被系统回收，前台服务重新创建后会沿用该编号续传。连接重试耗尽后保留任务，下次打开手机应用时再尝试。手动暂停会清除待恢复任务，已接收的数据保留。

连接已解锁的 debug 手机和配对手表，确保有待传录音且同步处于空闲状态，运行以下真机回归。脚本从界面开始同步，将手机应用切到后台并终止其进程，检查服务恢复和会话编号，然后暂停同步并验证重新打开后的状态。

```sh
python3 tools/sync/test-device-recovery.py --phone "$PHONE_SERIAL"
```

手机在「实验功能」内开启总开关和「同步性能与耗电统计」。手表沿用「设置 → 实验功能 → 性能与耗电统计」。两端各自控制，默认关闭，从下一次同步尝试生效。「查看同步统计」展示本机最近五次尝试，关闭采样后仍可查看历史。UID 用户态与内核态 CPU 来自本应用 UID 的系统累计快照差，统计窗口重置或字段缺失时省略。

开启采样后，两端在应用私有目录 `files/diagnostics/sync.jsonl` 写入本机数据。每次连接尝试记录开始、约每 60 秒的快照和结束结果。约 1 MiB 后轮换，保留上一份 `sync.previous.jsonl`。每条同步采样还以相同 JSON 写入 logcat 的 KoeMemoMetrics 标签，可用 `adb -s "$SERIAL" logcat -s KoeMemoMetrics:I` 实时查看。仅同步期间采样。新版两端用同一 session 关联，重试产生新的 attempt。旧版通道在手表上标为 legacy。传输中进程被终止可能只有开始或中间样本。

在仓库根目录执行以下命令导出 debug 包的日志。若发生轮换，还可按相同方式导出上一份，一起交给脚本。

```sh
adb -s "$PHONE_SERIAL" exec-out run-as dev.watchmemory cat files/diagnostics/sync.jsonl > phone-sync.jsonl
adb -s "$WATCH_SERIAL" exec-out run-as dev.watchmemory cat files/diagnostics/sync.jsonl > watch-sync.jsonl
python3 tools/sync/performance.py phone-sync.jsonl watch-sync.jsonl
```

- payload_bytes 为本次实际复制的音频字节，不含续传跳过的前缀、协议开销和无线链路重传；两端不可相加当作文件大小。平均吞吐包含发现、校验和退避等本次尝试开销。
- phase_wall_ms 含等待，phase_thread_cpu_ns 只计同步线程，process_cpu_ms 含本应用其他线程。手表同时录音时进程 CPU 含录音开销。手表录音本身的采集、编码和写盘统计仍由实验设置中的录音性能诊断控制。
- 电量百分比、电荷计数、电流、温度、电压及充电状态为整机读数，缺失字段表示设备未报告。汇总仅对有首尾且所有样本均显示拔电放电的尝试计算整机净下降；短任务可能低于电量计分辨率。采样间隔内短暂接电可能无法观察。电荷计数的单位和精度需要在具体设备验证。
- 对比同步策略时，固定录音编码、时长和屏幕状态，用同设备的“只录不传”作为基线；USB 给手机供电时仅验证采样链路，正式耗电实验用电池供电。

### 核对系统按应用估算的能耗

在录制或同步测试前后分别保存以下输出，按设备和当前用户的 UID 匹配 `Estimated power use (mAh)` 里的应用行。保留统计起始时间，只有同设备、同 UID、同一系统统计窗口的两份快照才适合做差。包名过滤仍可能包含其他 UID 的整机汇总。该命令为只读，使用它不需要重置全机统计。

```sh
adb -s "$SERIAL" shell cmd package list packages -U --user 0 dev.watchmemory
adb -s "$SERIAL" shell dumpsys batterystats dev.watchmemory
```

系统给 UID 的 CPU、audio 等分类为归因估算，可能包含录音和同步并行的消耗。框架代为执行的工作也可能计入其他 UID。用应用的阶段耗时、CPU 时间、字节和系统统计交叉分析。调试内存可用 `adb -s "$SERIAL" shell dumpsys meminfo dev.watchmemory` 获取进程 PSS。系统统计字段和硬件电量监测能力依设备而异。

重连时手机先处理带断点的分段，再接收缺失文件，最后核对本地完整文件。支持回执目录的手表会报告当前手机已确认的哈希。手机重新校验本地 SHA-256 后可以复用对应回执；文件缺失或校验失败时仍会接收。旧设备继续使用原通道逐段确认。界面中的序号表示本次处理顺序。


## 上下文校订

开启实验功能并导入原版 Gemma 4 E2B 后，新完成的离线转写会自动校订，现有文字稿可在「用 Gemma 校订文字稿 → 自动校订这份文字稿」运行。无需预填术语。菜单也可关闭转写后自动校订，或选择仅生成单段和上下文建议进行对照。

自动模式读取目标片段及前后三段定稿。第一次生成提出改文，第二次以不同提示重新读取原文，两次都没有看到对方的答案。模型提出的改字仅对两次一致、去声调后读音匹配的一至两个连续汉字自动应用，数词和常见否定字有额外保护。其余可定位候选供核对。阅读稿标明「已自动校订」，长按可撤销、手改或回听；同一原稿被撤销的候选在重新校订时不会自动恢复。实时字幕保留即时结果。

实验还可使用 [ChFT 的带上下文纠错对](https://arxiv.org/abs/2409.07790)及 [ChineseHP 的拼音提示](https://github.com/tzyll/ChineseHP)思路生成局部建议。拼音由文字推得；多音字、人名和同音词仍可能误判。可在菜单中填写本场术语或“正确词=错词1,错词2”。确认的别名先在本机匹配，可以跨中英文、字数不同；拉丁字母别名按完整词匹配。同一处指向多个术语时跳过，单字别名或改变数值、否定含义的别名留作建议。保存会重新检查当前文字稿，已安装 Gemma 时再做上下文校对。自动模式还会匹配至少三个汉字、仅中间一字有差异的术语，要求该字同音，或韵母相同且声母同属 g/k/h。重叠歧义、数词和否定字替换会被排除。术语校订也可以撤销。两项研究的训练数据均未随 APK 分发。

### 手机配色

手机的浅色底与文字稿纸面参考 Cloud Dancer（11-4201），次要表面参考 Mocha Mousse（17-1230）。导航与播放采用 Dusty Blue（16-4010）色系，录制和停止使用 Dusty Cedar（18-1630）。深色使用墨绿灰底和纸白文字。发言人图例以雾蓝、摩卡、草木、雪松与两种混合色排列，同一人的短句使用对应的浅色或深色底纹。姓名、选中轮廓与读屏状态也可辨认身份。屏幕色值按文字对比度调配，实体色号标示配色参考。[Cloud Dancer](https://www.pantone.com/na/en-us/color-of-the-year/2026) · [Mocha Mousse](https://www.pantone.com/color-of-the-year/2025) · [Dusty Blue](https://www.pantone.com/color-finder/16-4010-tcx) · [Dusty Cedar](https://www.pantone.com/na/en-us/color-finder/18-1630-tcx) · [Dried Herb（17-0627）](https://www.pantone.com/eu/fr-fr/color-finder/17-0627-tcx)

蓝牙耳机的输入选择与实际路由核对可参阅 [Twilio AudioSwitch](https://github.com/twilio/audioswitch)、[BluetoothMicApp](https://github.com/AsterLight0626/BluetoothMicApp) 和 [Android AudioManager](https://developer.android.com/reference/android/media/AudioManager#setCommunicationDevice(android.media.AudioDeviceInfo))。
