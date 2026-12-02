# 圈点阅读 · Android

圈点阅读是一款离线阅读和批改文稿的 Android 应用。选中原文中的字句后，点「修改」即可在段落旁写下意见。批改完可以把原文、摘录和修改意见一起导出，交给自己选择的 AI 工具生成下一稿。

## 可以做什么

- **批改**　精确选字、跨段选文、划线、高亮，给段落、开头、结尾或全文添加修改意见。已有批注可以跳回原文位置。
- **静读**　使用触屏翻页、目录、书签、进度、夜间模式，按格式设置字号、字体、行距和纸色。
- **书架**　多选文稿、整理分组、按格式或标题筛选。备份所选文稿会带上原件、批注和阅读进度，设置页可以恢复备份。
- **导入**　在手机上选择文件，或在「导入 → 局域网传书」开启接收，用同一 Wi-Fi 下的浏览器访问手机显示的网址并输入接收码。退出接收页后服务关闭。

支持纯文本、Markdown、HTML、网页包、Word、PDF、PowerPoint、Excel、CSV 和 EPUB。旧版 PPT 提供文字试读。固定版式 EPUB 的原页显示需要设备上的 Android WebView。

## 构建与测试

当前源码版本为 **1.5.1**，最低 Android 8.0（API 26）。准备 JDK 21、Android SDK Platform 36 与 Build Tools 34.0.0，并通过 `ANDROID_HOME` 或本机 `local.properties` 指定 SDK。首次构建需要下载 Gradle 和 Maven 依赖。在项目根目录运行以下命令，Windows 使用 `gradlew.bat`。

```sh
./gradlew :app:assembleFormatsDebug
./gradlew :core:test :app:testFormatsDebugUnitTest :app:readerEditorTest :app:sliderGestureTest
```

调试 APK 位于 `app/build/outputs/apk/formats/debug/app-formats-debug.apk`，包名为 `app.quandian.formats`，可与正式版并存。使用 `./gradlew :app:assembleProductionRelease` 可生成包名为 `app.quandian` 的未签名 APK。自行发行时请使用自己的签名。

`core/` 包含文档解析、文本锚点和批改材料导出逻辑，`app/` 包含 Android 界面、本地书库和专用阅读器。测试目录中提供了合成文档样本。

## 许可证

项目自有代码采用 Apache License 2.0。[许可证](LICENSE) · [第三方说明](THIRD_PARTY_NOTICES.md)
