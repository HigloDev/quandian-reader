# legacy .xls 测试样本

这四个工作簿由测试生成，无用户数据。

- 生成器：`core/src/test/kotlin/qd/oo/xlsx/XlsWriter.kt`
  （测试专用，按 MS-XLS 记录布局逐字节写；**不复用** `Biff8` 的解析代码）
- 三个专项夹具由 `XlsWriter.build` 写入。离线运行 `./gradlew :core:test --tests "*XlsFixtureTest*"` 核对重新生成的字节。
- `XLS-Legacy-Proof.xls` 由 xlwt 1.3.0 生成，独立用 xlrd 2.0.1 核过工作表可见性与 B271、C271、X271、Y271 和 B272。
- 生成器支持边界：见 `XlsWriter.Limits`
  - CFB v3、512 字节扇区、单一 FAT/DIFAT、目录 1 扇区
  - Workbook 流 ≥ 4096 字节（走常规流，不写 mini FAT / mini 流）
  - BIFF8（BOF vers 0x0600），最多 2 张工作表
  - 记录：BOF/EOF/BOUNDSHEET/SST(+CONTINUE)/FORMAT/XF/DATEMODE/CODEPAGE、
    LABELSST/LABEL/NUMBER/RK/MULRK/FORMULA(+STRING)/BOOLERR/DIMENSIONS

| 文件 | 用途 |
|---|---|
| `biff8-sample.xls` | 正常路径：文本前导零、数字、日期格式、RK/MULRK、布尔、错误、公式缓存、公式字符串结果、中文工作表名 |
| `XLS-Legacy-Proof.xls` | 外部写入器互操作：前导零、日期、带单位金额、负数、公式空串和隐藏表 |
| `encrypted.xls` | 拒绝路径：含 FILEPASS，导入必须失败并说明「已加密」 |
| `split-sst.xls` | 多块 SST：共享字符串被拆成 SST + CONTINUE，字符串跨段 |

**没有覆盖**（解析器对这些也只能拒绝或按缺值处理，不要当成支持）：
BIFF2–BIFF7、加密工作簿的实际解密、图表/宏/外链、rich text 的格式段、
条件格式、合并单元格、列宽、超链接。
