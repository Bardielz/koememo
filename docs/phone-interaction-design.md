# KoeMemo 手机界面设计研究

这是一份重绘依据。录音库帮助人找回一段经历；回听页帮助人把一句话和原音对上；录音中要能明确看见麦克风是否工作、从哪里停止。界面首先交代这三件事。

## 从现有界面看到的问题

首页标题、搜索、同步、来源筛选、录音数量、日期和每条录音曾同时争夺注意力。同步提示里的 633 是跨日期清单的条目数，列表里的一条却是一次录音。把两个数排在一起，容易让人以为今天的录音还没传完。底部浮层叠着圆角按钮、开关和箭头时，轮廓虽然很多，用户依然要猜哪里可以点、哪里可以拖。

## 每一种参考解决一个问题

| 参考 | 学什么 | 在 KoeMemo 的取舍 |
| --- | --- | --- |
| Apple 语音备忘录与 HIG | 录音、浏览、回听有不同的主操作。字号、邻近关系与对比度先建立层级。 | 首页先给日期、标题、时长，整行打开。来源写进次行；筛选与同步详情在需要时展开。停止录制始终可见。 |
| Sony Walkman | 把经常盲操的动作放在稳定位置，播放和前后定位容易区分。 | 进入回听后，进度、播放键和两侧跳转保持位置。小面积暖色表达录制；刻度与等宽数字只用于真实时间。 |
| ColorOS 17 | 用状态之间的连续变化交代控件从哪里来、回到哪里。 | 录音条和展开字幕指向同一次录音，收起时回到原处。手动翻阅文字后保留位置，用户可一键跟回当前句。 |
| Android / Material | 原生返回、触摸范围、读屏和字号缩放在不同设备上仍然可靠。 | 图形可小，点击区域可大。验证返回列表的锚点、停止播放、系统减弱动效与长按文本。 |

参考 [Apple 设计原则](https://developer.apple.com/design/human-interface-guidelines/design-principles/)、[iPhone 录音流程](https://support.apple.com/en-gb/guide/iphone/iph4d2a39a3b/ios)、[Sony 播放器操作与无障碍](https://www.sony.com/en/SonyInfo/accessibility/products-and-services/audio/)、[ColorOS 17 设计说明](https://www.oppo.com/en/newsroom/stories/oppo-color-os-17-smooth/) 和 [渐进披露](https://www.nngroup.com/articles/progressive-disclosure/)。

开源对照可以看 Point-Free 的 VoiceMemos 怎样把录制状态与已存列表分开，也可对照 Android Reply 的列表与详情导航。前者帮助划分状态，后者帮助保留返回路径。[VoiceMemos 源码](https://github.com/pointfreeco/swift-composable-architecture/blob/bf66bd83f3165fe4f5fdb9a6c99249276505723e/Examples/VoiceMemos/VoiceMemos/VoiceMemos.swift) · [Android Reply](https://github.com/android/compose-samples/tree/main/Reply)

## 毛玻璃承担什么

现有折叠条使用带透明度的 Material 表面与阴影。半透明可以透出底下的字形；真正的磨砂背景会柔化后面的内容，同时让前景图标和文字保持锐利。Apple 的 Liquid Glass 还会随背景与交互变化。KoeMemo 值得先借用其中的层次关系。

- **录音库与长文**采用实底。列表滚过时，每一行仍能直接阅读。最后一行可以完全滚出底栏的遮挡范围。
- **覆盖文字的悬浮控制条**可以有一层轻磨砂。底色随明暗模式变化。图标、时间码及按钮只绘制一次，保留清晰边缘；展开成为长文后转为实底。
- **机型退化**使用有足够对比度的实色表面。Android 的跨窗口模糊适合独立窗口；同一个 Activity 内的悬浮条需要对其后方内容单独取样。原型先用稠密黑字、亮图、深色、放大字号和滚动检验，再在一加上对比开关模糊时的帧耗时。此阶段没有对实时模糊功耗或第三方应用可调用的 ColorOS 私有渲染能力作结论。

参考 [Apple Materials](https://developer.apple.com/design/human-interface-guidelines/materials)、[Android Window blurs](https://source.android.com/docs/core/display/window-blurs) 和 [Android BlurView](https://github.com/Dimezis/BlurView)。

## 字体、留白与绘制

- **找录音**时使用无衬线。标题、来源、时长共用一条文字起线，时间右对齐。组内靠邻近组织，跨天保留稍大的距离。研究稿在一个 416 单位宽的常规字号画面展示六条两行录音；条目随大字号自然增高。
- **看实时字幕**时保留无衬线和稳定行高。定稿文字以有标点的自然段排版，试用中文宋体；说话人和时间码留在段外。模拟稿的中文正文为 22 单位、约 30 单位基线距离。字号不是安卓落地时必须照搬的 sp 值。PJD110 的系统字体目录已有 Noto Sans CJK 与 Noto Serif CJK；实际选字、缩放与中英混排仍需在阅读原型上验收。
- **做回听定位**时采用等宽数字，避免每秒更换数字导致时间轴抖动。已有可靠词时间戳才标当前词，只有句级时间就标句子；语义和声音进度决定高亮范围。
- **画图标和形状**时先统一视窗、笔画粗细、端帽以及视觉重心。播放三角与暂停双竖线按视觉重量校正。导航按钮靠位置和可点击反馈辨认；容器圆角表达边界，关键动作有实心轮廓。同一组内外圆角按内边距配套，避免每一层都有互相竞争的边框。
- **决定删哪块空白**时看信息关系。标题到首条、同一录音的两行、相邻句可以靠近；跨日期、换人和手指操作处需要分隔。正文区与控制区分别预算空间，控制按钮保留足够的命中范围。圆角、潘通色和玻璃效果都不能代替这一步。

## 怎样判断是否改对

在同一设备、相同字号、相同数据上比较。让人找到昨天指定的一条录音，判断部分同步的录音能否播放，点击一句话回听，然后退出并确认声音停止。检查用户在哪一步需要猜、误点或滚回去。再用深色、大字号、TalkBack 和关闭动画重复关键路径。先验证任务能完成，再精修材质和动效。
