# ClipboardInspector v0.2

完整的 Android 剪贴板**内容查看与诊断**工具，面向 Samsung Galaxy Tab S9（SM-X810 / Android 16 / API 36 / One UI）排查「剪贴板里的图片 URI 为什么读不到、MIME 为什么不一致」等问题。

- 原生 Java Activity，无 Kotlin、无 Compose、无第三方依赖
- 只在用户点击 **Read Clipboard** 时读取一次剪贴板，生成一份 `ClipboardSnapshot`
- 所有界面与导出报告都来自同一份快照，避免读取过程中剪贴板变化导致数据不一致
- 不申请 INTERNET / 存储 / 无障碍权限，不使用 Root / Shizuku，不上传任何数据
- 不写 Logcat 日志（尤其不输出剪贴板内容）
- GitHub Actions 云端构建 Debug APK，本地无需 Android Studio / JDK / Gradle

> 当前版本：**v0.2**（`versionCode = 2`）

---

## 一、功能实现状态

| 功能 | 状态 |
| --- | --- |
| 真实剪贴板文本完整显示（换行、字符数、UTF-8 字节数、可选中复制） | 已实现 |
| 完整 HTML 源码显示 + 字符数 / UTF-8 字节数 | 已实现 |
| HTML 结构分析（html/head/body/p/div/span/img/a/table/style 标签计数） | 已实现 |
| 提取全部 `img src`、`a href`、CSS `background-image` | 已实现 |
| URI 识别：`http(s)://`、`content://`、`file://`、`data:image/`、`blob:` | 已实现 |
| Base64 图片识别（png/jpeg/webp/gif）、长度、解码字节数、魔数校验、安全预览 | 已实现 |
| HTML 安全预览（去脚本/样式/事件属性/资源 URL，无 WebView、无网络） | 已实现 |
| 每个 `ClipData.Item` 独立分析（text / html / uri / intent 全部显示） | 已实现 |
| 实际图片预览（`BitmapFactory` 二次解码 + `inSampleSize` 限内存） | 已实现 |
| `content://` URI 结构、Provider MIME、Display Name、Size、Stream Types | 已实现 |
| `openAssetFileDescriptor` / `openInputStream` / `query` 且全部 try-with-resources | 已实现 |
| `declaredLength` 与 `getLength()` 分开显示（-1 不混淆） | 已实现 |
| 文件魔数识别：JPEG / PNG / GIF / WEBP / BMP / HEIC/HEIF / PDF / ZIP / Unknown | 已实现 |
| 前 64 字节 HEX 与真实格式 / Provider MIME / ClipDescription MIME 对照 | 已实现 |
| MIME 诊断：MIME_MATCH / MIME_MISMATCH / PROVIDER_GENERIC_MIME / MIME_UNDECLARED | 已实现 |
| 图像诊断：IMAGE_DECODE_SUCCESS / IMAGE_DECODE_FAILED / NOT_AN_IMAGE / UNKNOWN_FILE_FORMAT | 已实现 |
| URI 诊断：URI_OPEN_SUCCESS / URI_OPEN_FAILED / URI_PERMISSION_GRANTED / URI_PERMISSION_DENIED | 已实现 |
| `checkUriPermission` 读/写 + persisted grants，且以实际 open 结果为准 | 已实现 |
| Intent 结构化信息（action/data/type/component/flags/ClipData），不执行 Intent | 已实现 |
| 7 个分区：Overview / Content / HTML Inspector / Image Inspector / URI Inspector / Diagnostics / Raw Report | 已实现 |
| `ACTION_CREATE_DOCUMENT` 导出完整纯文本报告 | 已实现 |
| `ACTION_CREATE_DOCUMENT` 导出 URI 对应原始图片字节流（不转码） | 已实现 |
| 超大文本/HTML 安全上限，单个 Item 失败不影响其他 Item | 已实现 |
| 后台剪贴板监听 / 自动上传 / 覆盖剪贴板按钮 | 不提供 |

---

## 二、界面与操作主界面按钮

1. **Read Clipboard**：唯一读取剪贴板的入口；读取后立即生成新快照。
2. **Export Report**：通过 SAF 保存 `ClipboardInspector_Report.txt`。
3. **Export Original Image**：通过 SAF 选择保存位置，把原始 URI 数据流逐字节复制，不做任何格式转换。多个 URI 时会先让用户选择 Item。
4. **Refresh**：用当前快照重建界面，**不会重新读取剪贴板**。

分区标签（横向可滚动）：

- **Overview**：设备信息、ClipboardManager、hasPrimaryClip、ClipDescription、快速状态。
- **Content**：每个 Item 的完整 Text / HTML / URI / Intent，全部字段独立显示。
- **HTML Inspector**：结构分析、链接/图片/data URI、Base64 图片、完整源码、安全预览。
- **Image Inspector**：真实图片预览、魔数、Provider MIME、BitmapFactory 结果与异常。
- **URI Inspector**：URI 分解、权限、ContentResolver 访问、文件头、长度说明。
- **Diagnostics**：所有状态码、说明与异常汇总。
- **Raw Report**：与导出文件一致的完整报告。

选中 TextView 中的文字即可手动复制；**本版本没有任何会覆盖系统剪贴板的按钮**。

---

## 三、隐私与安全

- Manifest 中没有任何 `<uses-permission>`。
- 没有 WebView；HTML 预览只用经过清洗的 `Html.fromHtml` 文本子集。
- 预览会删除 `<script>`、`<style>`、iframe/object/embed、事件属性，并把 `src`/`href`/`url()` 改写为无效值，因此不会加载 HTTP/HTTPS、file:// 或 content:// 资源。
- 原始 HTML 始终完整保存在源码查看区，预览失败不会丢失源码。
- 报告可能包含剪贴板文本、HTML、`content://` URI 和临时 token，界面顶部有持续可见的隐私警告。
- 不申请长期 URI 权限，不请求 Root/Shizuku，不读取其他 App 私有目录。

---

## 四、MIME 诊断规则

每个图片 URI 会综合四个来源判断，而不是只看某一个字段：

| 来源 | 示例 |
| --- | --- |
| A. ClipDescription MIME | `image/jpeg` |
| B. `ContentResolver.getType()` | `image/jpeg` 或 `application/octet-stream` |
| C. 文件魔数 | `FF D8 FF` → JPEG |
| D. `BitmapFactory.outMimeType` | `image/jpeg` |

特殊规则：

- ClipDescription = `image/jpeg`、Provider MIME = `application/octet-stream`、Magic = JPEG、Bitmap 解码成功
  → 输出 **PROVIDER_GENERIC_MIME**，并提示「Provider MIME 不准确，但文件实际是有效 JPEG 图片。」
- 四者一致 → **MIME_MATCH**。
- `checkUriPermission` 为 DENIED 但 `openInputStream` 成功 → 仍以实际读取结果为准，并备注说明。
- `declaredLength = -1`（UNKNOWN_LENGTH）与 `afd.getLength()` 分别显示，不混为一谈。
- Provider MIME 为 `application/octet-stream` 不会被直接判定为「非图片」。

---

## 五、已知测试样本（均已纳入测试说明）

### Sample A — Samsung Smart Capture

| 项目 | 值 |
| --- | --- |
| 设备 | SM-X810 |
| 系统 | Android 16 / SDK 36 |
| Clip MIME | `image/jpeg` |
| URI | `content://com.samsung.android.app.smartcapture.fileprovider/cache/capture_temp.jpg` |
| Provider MIME | `image/jpeg` |
| URI Read | GRANTED |
| Magic | `FF D8 FF` |
| 实际格式 | JPEG |
| 文件大小 | 18250 bytes |
| 期望状态 | `MIME_MATCH`、`IMAGE_DECODE_SUCCESS`、`URI_OPEN_SUCCESS` |

### Sample B — Samsung Honeyboard

| 项目 | 值 |
| --- | --- |
| Clip MIME | `image/jpeg` |
| URI | `content://com.samsung.android.honeyboard.provider/root/data/data/com.samsung.android.honeyboard/clipboard/1795720989629/clip?displayName=capture_temp.jpg` |
| Provider MIME | `application/octet-stream` |
| URI Read | GRANTED |
| Magic | `FF D8 FF` |
| 实际格式 | JPEG |
| 文件大小 | 2090 bytes |
| 期望状态 | `PROVIDER_GENERIC_MIME`、`IMAGE_DECODE_SUCCESS`、`URI_OPEN_SUCCESS` |

### Sample C — HTML Clipboard

| 项目 | 值 |
| --- | --- |
| Clip MIME | `text/html` |
| HTML Length | 389 |
| Text | Empty |
| URI | NULL |
| 期望状态 | `HTML_PRESENT`、`HTML_SOURCE_VISIBLE`、`HTML_ANALYSIS_COMPLETED` |

测试方法：在对应来源复制内容 → 打开本 App 前台 → 点击 Read Clipboard → 在 Diagnostics / HTML Inspector / Image Inspector 中核对上述状态，并点击 Export Report 留档。

---

## 六、云端构建与下载

仓库工作流：`.github/workflows/android.yml`

- 触发：`push`、`pull_request`、`workflow_dispatch`
- JDK 17（Temurin）
- Android SDK：`platforms;android-36`、`build-tools;35.0.0`、`build-tools;36.0.0`、`platform-tools`
- Gradle 8.11.1
- 构建命令：`gradle --no-daemon --stacktrace assembleDebug`
- 上传 Action：`actions/upload-artifact@v4`

### 下载 APK

1. 打开仓库 Actions 页面，进入成功的 workflow run
2. 在 Artifacts 区域下载 **`ClipboardInspector-v0.2-debug-apk`**
3. 解压得到 `app-debug.apk`

Artifact 保留 30 天。

### 安装

```bash
adb install -r app-debug.apk
```

或在 One UI 中允许文件管理器「安装未知应用」后点击 APK。最低 Android 8.0（minSdk 26）。

---

## 七、项目结构

```text
ClipboardInspector/
├─ .github/workflows/android.yml
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/example/clipboardinspector/
│     │  ├─ MainActivity.java          # UI / 快照 / SAF 导出
│     │  ├─ ClipboardSnapshot.java     # 快照模型与完整报告
│     │  ├─ ItemSnapshot.java          # 每个 Item 的冻结数据与报告
│     │  ├─ HtmlAnalysis.java          # HTML 分析与安全预览
│     │  ├─ UriInspection.java         # URI / 文件 / 图片诊断
│     │  └─ Util.java                  # 无依赖工具函数
│     └─ res/values/strings.xml
├─ build.gradle.kts
├─ gradle.properties
├─ settings.gradle.kts
└─ README.md
```

---

## 八、已知限制

- Android 10+ 要求 App 处于前台且有窗口焦点才能读取剪贴板；本工具不做后台监听。
- 剪贴板可能在本工具读取前已被其他 App 替换。
- 安全上限：文本/HTML 各 1,000,000 字符，Base64 解码 8 MB，图片预览最长边 1024 px；超出部分会在报告中明确标记截断。
- 图片预览使用 `RGB_565` 与 `inSampleSize`，可能丢失透明度/细节；导出原始文件不受影响。
- 不绕过 provider 权限限制，不提供签名 Release APK。

---

## 九、版本记录

### v0.2

- 从「元数据诊断」升级为完整「内容查看 + 诊断」工具
- 新增 7 分区界面、图片预览、HTML 分析/安全预览、完整报告 SAF 导出、原图字节流导出
- 新增 Sample A / B / C 测试说明
- 修复 CI：移除已下线的 `tools` SDK 包（`setup-android@v4`）

### v0.1

- 首个版本：剪贴板元数据、URI 权限与内容可读性诊断
