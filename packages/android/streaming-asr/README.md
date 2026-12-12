# Android 流式语音识别 SDK

Android 11 及以上的 ARM64 应用可将麦克风或文件解码出的 PCM 送给 Qwen3-ASR 或 Fun-ASR-Nano，在录制期间接收可修订的字幕。AAR 包含可独立运行的 CPU 后端和第三方运行库许可。模型权重由使用方提供。KoeMemo 手机端另通过设备适配器提供可用的 GPU / NPU 后端。

源码与原生构建位于 [FieldSignalKit](https://github.com/Bardielz/FieldSignalKit/tree/fad8181)。按需接入时，可单独引用 `:speech:processing`、`:android:pcm-frontend` 或 `:android:streaming-asr`。本目录保留旧命令，转发至 `:android:streaming-bundle`。独立 AAR 与模块化依赖只能选一种，避免重复类。

## 接入

在仓库根目录运行 `apps/watch/wearos/gradlew -p apps/watch/wearos :streaming-asr:assembleRelease`，产物为 `packages/android/streaming-asr/build/outputs/aar/streaming-asr-release.aar`。外部 Kotlin Android 应用可把它放入 `libs/` 并配置模块的 `build.gradle.kts`。

```kotlin
dependencies {
    implementation(files("libs/streaming-asr-release.aar"))
}
android {
    packaging.jniLibs.useLegacyPackaging = true
}
```

使用传统 JNI 打包以便 Android 将推理程序解压到应用自己的 `nativeLibraryDir`。把校验过的 GGUF 编码器和解码器放在应用可读的文件目录中，按模型配对。[受支持的 GGUF 权重和文件名](../../../apps/phone/README.md)

```kotlin
import dev.koememo.asr.streaming.GgufAsrFamily
import dev.koememo.asr.streaming.GgufStreamingAsr
import dev.koememo.asr.streaming.PcmFormat

// 使用录音器实际返回的客户端格式。pcmBlocks 按顺序提供交错排列的归一化浮点样本。
val input = PcmFormat(recorder.sampleRate, recorder.channelCount)
GgufStreamingAsr.open(context, GgufAsrFamily.QWEN, encoderFile, decoderFile, input) { update ->
    if (update.isFinal) commitCaption(update) else replaceDraft(update)
}.use { session ->
    for (pcm in pcmBlocks) session.accept(pcm)
    session.finish()
}
```

使用 Fun-ASR-Nano 时传入 `GgufAsrFamily.FUN` 和对应的两个权重文件。`open`、`accept`、`finish` 与结果回调在调用线程同步执行。采集端应通过有界队列送入音频。遇到采集缺口可先 `finish()` 保存尾句，再 `reset()`，并由调用方记录新的时间原点。异常或取消时 `close()` 释放推理进程。

输入支持 8～96 kHz 和 1～32 个交错声道，每块包含完整的 PCM 帧。默认以等权重合成一路，可用 `selectedChannel = 1` 单独转写第二路。独立麦克风有各自声轨时，可以分别建立流并保留来源标识。浮点块用 `accept`，有符号 16 位样本用扩展函数 `acceptPcm16`。省略输入格式时按原接口接收 16 kHz 单声道。

格式转换在语音活动检测与草稿修订之前进行。16 kHz 单声道直通；其他采样率使用随会话保留滤波状态的 miniaudio 重采样器，结束时补出滤波尾部。采集路由改变时以新格式建立新流，并记录新音轨的时间起点。

## 字幕与时延

`startSample` 和 `endSample` 始终是 16 kHz 字幕时间基准下的采样区间，结束位置为开区间。除以 16,000 得到秒。每次临时结果替换整行草稿，定稿只追加一次。端点是录音窗口边界，达不到词级对齐精度。

每次推理时，两个原生解码器都在生成 token 后立即发回当前文本。SDK 收齐可显示的 UTF-8 字符后推送草稿，隐藏 Qwen 的语言标记。一个 token 可能包含多个字。新音频到达后，SDK 复用模型权重，重新编码、解码尚未定稿的短句，跨修订的声学缓存和 token 缓存尚未实现。

SDK 以 20 ms 音频帧检测能量，默认累积约 2 秒有声窗口后尝试首个草稿。后续修订间隔随推理耗时在 1～4 秒间调整。约 700 ms 静音或主动结束时定稿。模型缓冲限于 12 秒，接近上限时优先在短停顿提交。达到上限时使用词级时间或比较前缀与带一秒右侧上下文的解码结果。持续讲话会带入最多一秒左侧音频，缺乏可靠文字重合时只重识别新增音频。边界处仍可能出现识别差异。实际首字时间还包括模型加载与推理。
