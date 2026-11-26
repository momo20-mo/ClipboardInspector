# ClipboardInspector

一个用于检查 Android 系统剪贴板原始 `ClipData` 元数据的诊断工具，重点排查
**「三星笔记复制图片后，其他 App 无法读取」** 的问题。

- 原生 Java，不使用 Kotlin
- 不使用 Jetpack Compose
- 不使用任何第三方依赖
- `compileSdk = 36`、`minSdk = 26`、`targetSdk = 35`
- 通过 GitHub Actions 云端编译，本地无需安装 Android Studio、JDK 或 Gradle
- 输出纯文本诊断报告，可直接复制给开发者分析

> 当前版本：**v0.1**

---

## 功能

| 功能 | 状态 |
| --- | --- |
| 读取 `ClipboardManager.hasPrimaryClip()` | 支持 |
| 读取 `ClipDescription`（label、MIME 数量、全部 MIME） | 支持 |
| 读取 `ClipDescription` extras（API 31+） | 支持 |
| 读取 `ClipDescription` timestamp / classification status | 支持 |
| 读取 `ClipData` item 数量 | 支持 |
| 每个 item 的 text（长度 + 预览） | 支持 |
| 每个 item 的 HTML（是否存在 + 长度） | 支持 |
| 每个 item 的 URI | 支持 |
| 每个 item 的 Intent（action/data/type/package/component/flags/categories/extras keys） | 支持 |
| `ContentResolver.getType(uri)` | 支持 |
| `ContentResolver.getStreamTypes(uri, "*/*")` | 支持 |
| `checkUriPermission()` 读/写权限检查 | 支持 |
| `openAssetFileDescriptor(uri, "r")` 与长度信息 | 支持 |
| `openInputStream()` 实际读取前 32 字节 | 支持 |
| 文件头识别（PNG / JPEG / GIF / WEBP / PDF / BMP） | 支持 |
| 记录 `SecurityException`、`FileNotFoundException` 等异常 | 支持 |
| 导出诊断报告文件 | 下一版本 |

所有 URI 读取都使用 try-with-resources，不会泄漏文件描述符。

---

## 安全与隐私

本应用刻意保持最小权限：

- **Manifest 中没有任何 `<uses-permission>`**
- 只在用户点击 **Read Clipboard** 后读取剪贴板
- 不做后台监听，不申请无障碍权限，不使用 Root / Shizuku
- 不读取其他 App 的私有目录
- 不请求存储权限
- 不上传任何数据，不写文件，不访问网络
- 不自动修改或清除剪贴板

**唯一会修改剪贴板的操作是 Copy Report**，并且会先弹出确认对话框。
如果你还要保留原来的图片，请先不要点击它；可以先把屏幕上的报告截图或手动选中复制。

> 报告可能包含剪贴板文字、`content://` URI 及其临时访问 token。
> 分享到公开渠道前请自行检查。

---

## 项目结构

```text
ClipboardInspector/
├─ .github/workflows/android.yml
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/example/clipboardinspector/MainActivity.java
│     └─ res/values/strings.xml
├─ build.gradle.kts
├─ gradle.properties
├─ settings.gradle.kts
└─ README.md
```

---

## 云端构建

仓库已配置 `.github/workflows/android.yml`，触发条件：

- `push`
- `pull_request`
- `workflow_dispatch`（手动运行）

工作流在 `ubuntu-latest` 上执行：

1. 安装 JDK 17（Temurin）
2. 安装 Android SDK 36、Build Tools 35/36、platform-tools
3. 安装 Gradle 8.11.1
4. 执行 `gradle --no-daemon --stacktrace assembleDebug`
5. 上传 `app/build/outputs/apk/debug/app-debug.apk`

### 手动触发构建

1. 打开仓库的 **Actions** 页面
2. 左侧选择 **ClipboardInspector Android Build**
3. 点击 **Run workflow** → **Run workflow**
4. 等待 `Build debug APK` 变为绿色

### 下载 APK

1. 打开成功的 workflow run
2. 页面底部 **Artifacts** 区域
3. 下载 **`ClipboardInspector-debug-apk`**
4. 解压 zip，得到 `app-debug.apk`

Artifact 保留 30 天。

---

## 安装

### 方式一：手机直接安装

1. 把 `app-debug.apk` 传到手机（USB、网盘、聊天工具均可）
2. 用文件管理器点击 APK
3. 如果系统提示，允许该文件管理器「安装未知应用」
4. 三星 One UI：**设置 → 应用 → 特殊访问 → 安装未知应用**，为对应应用打开开关
5. 安装完成后打开 **ClipboardInspector**

### 方式二：adb

```bash
adb install -r app-debug.apk
```

---

## 使用步骤

1. 在**三星笔记**中复制一张图片（或从浏览器复制一张图片）
2. 打开 **ClipboardInspector**，确保它在前台
3. 点击 **Read Clipboard**
4. 等待报告出现，重点查看：
   - `MIME type count` / MIME 列表
   - `ClipData item [0]` 的 `URI`
   - `URI permission` 下的 `checkUriPermission READ`
   - `ContentResolver access` 下的 `openAssetFileDescriptor` / `openInputStream`
   - `Intent flags` 是否包含 `GRANT_READ_URI_PERMISSION`
   - 末尾 `Exceptions` 是否有 `SecurityException`
5. 需要保存报告时，点击 **Copy Report**，确认后粘贴到备忘录/聊天窗口
6. 然后换另一种来源（例如浏览器图片）重复 1–5，对比两份报告

---

## 如何解读报告（三星笔记图片问题）

### 1. `ClipData: NULL`

- 剪贴板为空，或
- Android 10+ 的前台焦点限制导致读取被拒绝

请确认点击按钮时 ClipboardInspector 在前台，然后重新复制图片再试。

### 2. MIME 类型只有 `text/plain`

说明三星笔记复制到剪贴板的不是图片 URI，而只是文本/路径。
这种情况下其他 App 当然拿不到图片，需要三星笔记自身改变复制行为。

### 3. 有 `content://` URI，但 `openAssetFileDescriptor` 抛出 `SecurityException`

这是最常见的原因：**provider 没有把读权限授予其他 App**。
可以对照检查：

- `checkUriPermission READ: DENIED`
- `Intent flags` 不包含 `GRANT_READ_URI_PERMISSION`
- `Exceptions` 中出现 `SecurityException`

剪贴板里的 `content://` URI 只有在复制方通过 `ClipData` / `Intent` 显式授予
`FLAG_GRANT_READ_URI_PERMISSION` 时，接收方才能读取。若三星笔记没有授予，
普通 App 无法绕过，这是系统安全模型，不是本工具的 bug。

### 4. `getType()` 返回 `image/*`，但读取失败

说明 provider 认识这个 URI，但当前 UID 没有访问权限，或 URI 已过期。
重新从三星笔记复制一次，再立即读取。

### 5. `length: -1`

`AssetFileDescriptor.UNKNOWN_LENGTH`，对管道/流式 provider 是正常现象，
不代表读取失败。以 `openInputStream test: SUCCESS` 和 `first bytes` 为准。

### 6. `first bytes` 显示 `89 50 4E 47` / `FF D8 FF`

分别对应 PNG / JPEG，说明数据确实可读，文件内容也确实是图片。

---

## 已知限制

- Android 10+ 要求 App 在前台且拥有窗口焦点时才能读取剪贴板；本工具不做后台监听。
- 剪贴板可能在本工具读取前被系统或其他 App 替换。
- 本工具只做诊断，不会、也不能绕过 provider 的权限限制。
- 只构建 Debug APK，不提供签名 Release APK。
- `targetSdk = 35`，`compileSdk = 36`；Android 16 设备上按 targetSdk 35 的兼容行为运行。
- Copy Report 会覆盖系统剪贴板（有确认对话框）。
- 报告中的 URI 可能包含临时 token，分享前请检查。

---

## 常见问题

### Actions 构建失败，提示找不到 `platforms;android-36`

确认 workflow 中的 `sdkmanager --install` 步骤执行成功。本仓库已安装
`platforms;android-36`、`build-tools;35.0.0`、`build-tools;36.0.0`。

### 安装时提示「应用未安装」或「解析包错误」

- 确认下载的是 `app-debug.apk`，不是 workflow 日志或其他文件
- 确认手机 Android 版本不低于 8.0（minSdk 26）
- 卸载旧版本后重试

### 点击 Read Clipboard 没有反应

- 确认 App 在前台，且没有弹出其他窗口抢走焦点
- 先复制一次内容，再回到 App 点击按钮
- 查看报告末尾 `Exceptions` 是否有权限异常

### 为什么不用后台自动监听？

Android 10+ 限制后台读取剪贴板；要实现后台监听通常需要无障碍、悬浮窗或
特殊权限，这与本工具「最小权限、只诊断」的目标冲突。

---

## 版本

### v0.1

- 首个版本：剪贴板元数据、URI 权限与内容可读性诊断
- GitHub Actions 云端构建 Debug APK
