# 云音乐曲风顾问助手 (NeteaseGenreAdvisor)

面向网易云音乐「音乐顾问团」曲风是非题审核场景的 Android 辅助工具（Kotlin + Jetpack Compose，最低 Android 10 / API 29）。

## 核心特性

1. **半自动无障碍读屏 + 高置信度自动提交**
   - 监听网易云音乐 (`com.netease.cloudmusic`) 顾问团审核页面，切歌后自动提取歌名、歌手、待审曲风与按钮区域。
   - 当 AI 置信度达到阈值（默认 `≥ 90%`）时，悬浮窗启动 `3 秒`倒计时缓冲，期间可随时一键取消；倒计时结束后自动点击「正确/错误」。存疑或低于阈值时暂停等待人工一键确认。
2. **听音频 + 查元数据混合判断**
   - 优先使用 `AudioPlaybackCapture`（系统内录）抓取清晰音频，戴耳机也能识别；若检测到静音（例如网易云禁止内录或系统静音），自动降级为麦克风收音，最终兜底为纯元数据判断。
   - 支持 **Gemini 原生 API**（默认 `gemini-3.8-flash`，优先使用 Interactions API 并自动兼容 `:generateContent`）与 **OpenAI 兼容中转站**，支持自定义 Base URL。
3. **内置页面控件树调试器**
   - 在网易云顾问团页面点击悬浮窗「抓节点」，即可在 App 内查看完整节点树，并支持零代码热修改「正确 / 错误 / 不确定」按钮匹配关键词，应对网易云改版或 H5/WebView 差异。
4. **本地历史记录与结果缓存**
   - 基于 Room 数据库持久化每一条审核记录（歌名、待审曲风、结论、置信度、理由、参考曲风），同歌同曲风再次出现直接命中本地缓存，节省 API 费用。

## 编译方式

### 方式一：Android Studio 本地编译
1. 使用 Android Studio（Ladybug / 2024.2+）打开本项目目录。
2. 等待 Gradle Sync 完成（需要 JDK 17 与 Android SDK 35）。
3. 点击 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**，生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 方式二：GitHub Actions 云端自动编译 APK
项目已内置 `.github/workflows/build-apk.yml`。推送到 GitHub 仓库后，在 **Actions** 页面运行 `Build Debug APK`，完成后直接下载 `netease-genre-advisor-debug-apk` 即可安装到手机。

## 手机端使用步骤
1. 打开 App，在「设置」页填入你的 Gemini API Key（或 OpenAI 兼容中转站地址与 Key），点击「测试 API 连接」确认连通。
2. 回到「控制台」，依次开启：
   - **无障碍服务**（云音乐曲风顾问助手）
   - **悬浮窗权限**
   - **录音权限**
   - **系统音频内录**（推荐）
3. 点击「启动悬浮窗」，然后点击「打开网易云音乐」进入顾问团曲风审核页面即可开始。
4. 若首次进入未能识别题面，点一下悬浮窗上的「抓节点」，回 App「节点调试」页即可查看实际控件文本并微调匹配词。
