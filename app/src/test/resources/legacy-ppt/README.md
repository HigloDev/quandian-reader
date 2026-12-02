# 旧 PowerPoint 试读夹具

`PPT-Legacy-Proof.ppt` 是 Apache POI HSLF 5.4.1 在桌面 JVM 生成再打开的 PowerPoint 97–2003 文件。3 张合成幻灯片的实际源 ID 为 256、257 和 258。中间页为空，首页和末页分别有两个可独立核对的文本框。文件无用户数据。

SHA-256 `2e8e7fec46f6da4e5f36840cb1269c7fc4e8e304ee8b98363299208716a88a53`

Gradle 的 LegacySlidesTest 用实际文件检查源页 ID、空白页、文本框内容、原件入库和加密标记拒绝。Android APK 只使用项目自身实现，桌面生成工具未打包。
