# 手机录音库的 Material UI 实现对照

手机录音库、回听与文字稿的重绘依据见[界面设计研究](phone-interaction-design.md)。


以下以 PR #45 的手机端为基准。手机目前使用 Kotlin、Android Views 和 Material 3 Expressive。Compose 示例用于对照交互及状态归属，现有页面仍用 Views 实现。

| 用户操作 | 开源中的实现 | KoeMemo 中的对应实现 |
| --- | --- | --- |
| 找到录音，打开并返回 | Reply 在上层保留 `rememberLazyListState()`，点击邮件传稳定 ID 给 `navigateToDetail`，窄屏详情处理返回。[ReplyListContent.kt](https://github.com/android/compose-samples/blob/c7a01f04dcd2010935a1e11bec3da5c59f55f6a2/Reply/app/src/main/java/com/example/reply/ui/ReplyListContent.kt) | `ListView` 按日期展示，行内只有录音名、来源等摘要。点击整行进入详情。返回或重建列表时用首个可见录音的路径和距顶部的像素偏移恢复位置。若一个目录下列出多轮录音，锚点应包含轮次 ID。[SessionListRow](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/presentation/SessionListRow.kt) · [RecordingLibraryActivity](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/presentation/RecordingLibraryActivity.kt) |
| 搜索后继续浏览 | Now in Android 的 `SearchScreen` 从 ViewModel 接收查询和结果，`SearchToolbar` 的返回与查询修改分别交由调用方处理。[SearchScreen.kt](https://github.com/android/nowinandroid/blob/2982e63cb691ad49cd009aab43dc206fee6699c2/feature/search/impl/src/main/kotlin/com/google/samples/apps/nowinandroid/feature/search/impl/SearchScreen.kt) | `MaterialToolbar` 的搜索按钮展开 `SearchView`，来源仍由 `ChipGroup` 选择。从详情返回列表时保留查询和来源；收起搜索清除查询但保留来源；无结果时「显示全部录音」同时清除两者。Activity 重建时从 Bundle 恢复。[搜索控件](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/presentation/RecordingLibraryControls.kt) · [重建测试](../apps/phone/android/src/androidTest/java/dev/koememo/phone/LibrarySearchNavigationTest.kt) |
| 同步中查看已收到的录音 | Now in Android 的界面订阅本地数据。仓库把同步结果写入存储，`SyncWorker` 独立决定任务重试，用户仍能阅读已下载的内容。[OfflineFirstNewsRepository](https://github.com/android/nowinandroid/blob/2982e63cb691ad49cd009aab43dc206fee6699c2/core/data/src/main/kotlin/com/google/samples/apps/nowinandroid/core/data/repository/OfflineFirstNewsRepository.kt) · [SyncWorker](https://github.com/android/nowinandroid/blob/2982e63cb691ad49cd009aab43dc206fee6699c2/sync/work/src/main/kotlin/com/google/samples/apps/nowinandroid/sync/workers/SyncWorker.kt) | 录音库通过 `sync_state` 展示同步状态，从本机音频和 `sync-catalog.json` 生成列表。后台传输由 `RecordingSyncService` 执行。当前两套读取由 Activity 串联，后续可由仓库发布录音列表，由同步服务单独发布任务进度。[RecordingSyncService](../apps/phone/android/src/main/java/dev/koememo/phone/sync/infrastructure/RecordingSyncService.kt) · [SyncCatalogFile](../apps/phone/android/src/main/java/dev/koememo/phone/sync/infrastructure/SyncCatalogFile.kt) |
| 离开正在回听的页面 | Media3 示例把播放器和媒体会话放在服务，页面只连接 `MediaController`。页面可释放控制器，服务在销毁时释放会话和播放器。[DemoPlaybackService](https://github.com/androidx/media/blob/8c6678b657ede1e7883fc164ef73ed483c7796c3/demos/session_service/src/main/java/androidx/media3/demo/session/DemoPlaybackService.kt) · [PlayerActivity](https://github.com/androidx/media/blob/8c6678b657ede1e7883fc164ef73ed483c7796c3/demos/session/src/main/java/androidx/media3/demo/session/PlayerActivity.kt) | 当前 `RecordingPlayer` 直接持有 `MediaPlayer`。部分站内跳转调用 `pauseForNavigation()`。此基线的 `onStop()` 只停止进度刷新，`onDestroy()` 才释放播放器，切后台时存在界面消失但仍出声的情况。[RecordingPlayer](../apps/phone/android/src/main/java/dev/koememo/phone/playback/presentation/RecordingPlayer.kt) · [页面生命周期](../apps/phone/android/src/main/java/dev/koememo/phone/sessions/presentation/RecordingLibraryActivity.kt) |

Apple 语音备忘录把录音与停止放在同一个主操作位。Point-Free 的 Voice Memos 例子把列表和录制中控件分开，空闲时只保留录音入口。这里沿用操作层级，用 Android 原生的按钮和可勾选的 CC 控件，保留麦克风选择、模型准备和保存流程。[Apple 语音备忘录指南](https://support.apple.com/en-gb/guide/iphone/iph4d2a39a3b/ios) · [开源 VoiceMemos.swift](https://github.com/pointfreeco/swift-composable-architecture/blob/bf66bd83f3165fe4f5fdb9a6c99249276505723e/Examples/VoiceMemos/VoiceMemos/VoiceMemos.swift)

## 实时字幕浮层

底部只保留一个主录制按钮，点右侧 CC 可切换实时转写；已保存的录音回到日期列表，最近保存项也可从菜单打开。录制中启用字幕时出现展开按钮，有字幕后才出现拖动提示。上拉可打开字幕，水平起手、被系统取消或多指操作不会触发展开。展开后由 Material 的模态底部面板处理向下拖动和系统返回，按钮同时提供收起操作。面板有独立的无障碍标题，关闭系统动画后直接切换状态。关闭实时字幕也会隐藏拖动提示和按钮。[Material BottomSheetDialog 源码](https://github.com/material-components/material-components-android/blob/ca5b9e4ca22b23adc8f50e178f267793ac741ca4/lib/java/com/google/android/material/bottomsheet/BottomSheetDialog.java) · [LiveRecordingDock](../apps/phone/android/src/main/java/dev/koememo/phone/transcription/presentation/LiveRecordingDock.kt)

## 后续交互的验收条件

- **同步中可回听。** 分别显示正在发现设备、读取清单、传输文件和等待重试。任一阶段失败时保留已收到的音频入口。时间轴尚未收到且来源录制时间未知时显示「日期未知」，不能以今天的收取时间代替录制日期。
- **离开页面后能预期声音的去向。** 当前产品方向是在离开回听时暂停、保存文件和偏移并释放解码器，回来由用户点播放继续。这由独立播放修复跟进。如果将来明确支持后台连续播放，需要由媒体服务持有播放进度，在系统媒体控件中提供暂停，并在应用内保留返回当前录音的入口。
