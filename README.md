# ![圈点阅读 · Quandian Reader](docs/images/cover.png)

圈点阅读是一款 Android 离线阅读与批改工具。读稿时，你可以直接选中一句话，在原文旁写下想怎么改。审完全篇，把原文和每条意见一起交给常用的 AI，让它按你的要求写出下一稿。

**Android 8.0+** · [下载 v1.5.1 源码](https://github.com/HigloDev/quandian-reader/archive/refs/tags/v1.5.1.zip) · [Apache-2.0](LICENSE)

## 从一句批注到下一稿

假设你在审《社区阅读角改造方案》。原稿写着“工作日开放到晚八点，周末延长两小时”，你希望读者一眼就能看懂周末几点关门。可以把这份示例导入手机，跟着图试一次。[示例原稿（Markdown）](docs/examples/reading-room.md)

1. **选准原文。** 长按句子，拖动两端手柄确定范围。可以跨段选择，点「微调」还能逐字调整起点和终点。
2. **就地写意见。** 点「修改」，正文从选段处展开。输入「请把周末闭馆时间写成晚上十点，方便读者安排到访」，再点「保存意见」。
3. **把上下文交给 AI。** 在「更多阅读选项 → 交给 AI」中选「全文」，每条意见会跟在对应段落后面。点「预览材料」核对内容，再复制给自己的 AI，或另存为 Markdown。只想讨论几处改动时，可改选「批注段落」。

<p align="center">
  <a href="docs/images/revision.png"><img src="docs/images/revision.png" width="280" alt="选中的原文下方展开修改栏，里面写着对周末闭馆时间的意见"></a>
  <a href="docs/images/handoff.png"><img src="docs/images/handoff.png" width="280" alt="交给 AI 面板，可以预览整篇原文和批注，也可以只带上批注段落"></a>
</p>

碰到需要通篇调整的稿件，可以在「批改」里给**开头、结尾或全文**写意见，也可以选「逐段批改」，写完一段就进入下一段。「提取全文目录」方便先理清文章结构，遇到没有标题的文章，会按段落生成索引。

## 整理书架，安静读书

<p align="center">
  <a href="docs/images/shelf.png"><img src="docs/images/shelf.png" width="280" alt="圈点书架，列出导入的示例文稿与小说"></a>
  <a href="docs/images/reader.png"><img src="docs/images/reader.png" width="280" alt="小说模式正在显示《候船室的灯》，菜单收起后可以整屏读正文"></a>
</p>

- **书架**支持搜索、分组和批量管理。选中几份材料就能一起移入分组，或备份它们的原件、批注和阅读进度。
- **小说模式**把屏幕留给正文。点左侧或右侧翻页，点中央调出目录、书签和进度。可选左右覆盖、上下滚动或仿真翻页，字号可从 12 调到 48。
- **阅读外观**可以按格式保存。白天用羊皮纸或绿豆沙，晚上切到深色底。字体、字距、行距和亮度都能调。

<details>
<summary>看深色稿件流和夜间阅读</summary>

<p align="center">
  <a href="docs/images/feed-dark.png"><img src="docs/images/feed-dark.png" width="280" alt="深色稿件流中的活动方案，右侧可直接进入批改、静读或查看已写的意见"></a>
  <a href="docs/images/reader-night.png"><img src="docs/images/reader-night.png" width="280" alt="同一章切换到夜间模式，深色背景上保留灰色正文、时间、电量和进度"></a>
</p>

</details>

### 从电脑传书

手机和电脑连到同一 Wi-Fi，在手机点「导入 → 局域网传书 → 开启接收」。用电脑浏览器打开手机显示的网址，输入六位接收码，拖入文稿或粘贴文字，再点「发送到手机」。每个文件最大 48 MiB，离开手机接收页后服务自动关闭。

![电脑上的局域网传书页面，示例文稿 reading-room.md 已列入待发送队列](docs/images/lan-import.png)

### 支持的格式

| 文件 | 在圈点里怎么读 |
| --- | --- |
| TXT、Markdown、HTML、网页包、Word | 按正文选句、跨段批改，或提取目录 |
| EPUB | 流式电子书可调排版。固定版式保留原页，需要 Android WebView |
| PDF、PowerPoint | PDF 按页批注，PPTX 可定位到幻灯片或页内对象。旧版 PPT 提供文字试读 |
| Excel、CSV、TSV | 按工作表浏览，批注可定位到具体单元格 |

## 从源码运行

准备 JDK 21、Android SDK Platform 36 和 Build Tools 34.0.0。用 `ANDROID_HOME` 或本机 `local.properties` 指定 SDK 路径。首次构建会下载 Gradle 和 Maven 依赖。

```sh
git clone https://github.com/HigloDev/quandian-reader.git
cd quandian-reader
./gradlew :app:assembleFormatsDebug
```

调试 APK 生成在 `app/build/outputs/apk/formats/debug/app-formats-debug.apk`。连接开启 USB 调试的 Android 手机后，可运行 `./gradlew :app:installFormatsDebug` 安装。调试版包名为 `app.quandian.formats`，可与正式版并存。Windows PowerShell 中将 `./gradlew` 换成 `.\gradlew.bat`。

<details>
<summary>运行测试与构建发行包</summary>

```sh
./gradlew :core:test :app:testFormatsDebugUnitTest :app:readerEditorTest :app:sliderGestureTest
./gradlew :app:assembleProductionRelease
```

发行包名为 `app.quandian`，产物为未签名 APK，自行发行需要使用自己的签名。`core/` 包含文档解析、文本定位和批注导出，`app/` 包含 Android 界面、本地书库和各格式阅读器。

</details>

## 许可证

项目自有代码采用 Apache License 2.0，第三方组件沿用各自的许可。[查看许可证](LICENSE) · [第三方组件说明](THIRD_PARTY_NOTICES.md)
