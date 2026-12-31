# 余白 YOHAKU · 余白启动器

一个 Android 自定义桌面（Launcher）的源码仓库。纯 Java + Android SDK 构建，不使用 Gradle。

默认皮肤是冷灰蓝、白卡、8dp 圆角的「钴蓝秩序」，另带三套完整主题：

- 绝区零 · 新艾利都终端（4 个主频道 + CH.02 分类选歌的音乐页 v2 + CH.05 代理人终端 / 仪玄动态立绘）
- 空月之歌 MOON
- 死之执政 RONOVA

> 本仓库是**源码快照**。由于体积、版权和许可证原因，签名密钥、角色图片/视频、Live2D/语音模型和第三方运行时不随仓库分发。完整项目里的这些素材需要你自行准备并确认使用权；只拿这个仓库构建，皮肤、AI 和动态素材会缺图。

## 下载安装

现成安装包见 [Releases](https://github.com/q1310617762-web/yohaku-launcher/releases/latest)：下载 YOHAKU_0.3.222.apk（约 254 MB，Android 12 及以上）后允许「安装未知应用」并安装，按提示设为默认桌面即可。APK 单独放在 Releases，不进入 Git 仓库；安装包内含第三方游戏素材，仅供个人学习交流，请勿商用或二次分发。

## 有什么

- 磁贴桌面：时钟、电量、日历、天气、音乐播放器、照片、联系人等内置磁贴；支持改尺寸、部分翻转、双指捏合进入编辑态、长按菜单和保存布局。
- 全部应用：搜索、字母索引、分组。
- 多套皮肤：默认「钴蓝秩序」、绝区零「新艾利都终端」、空月之歌「MOON」、死之执政「RONOVA」；设置里切换，用户桌面数据不动。
- GitHub 更新提示：桌面自动检查 GitHub Releases，有新版本时弹窗，点「下载更新」打开浏览器下载最新 APK；设置 → 关于 → 检查 GitHub 更新可手动检查。
- 绝区零 CH.05 代理人终端：点击立绘在「基础 / 技能 / 装备」三姿态间固定循环，底部「全部 / 最近 / 收藏」只筛选应用、不驱动角色动作（0.3.222 修复）。
- 其他：AI Live2D 小组件、语音输入、电脑到手机的「投送」、跨设备共享收件箱、同进程 Xray VPN 等功能的 Java 侧实现。
- 目标 Android 12 及以上（minSdk 31，targetSdk 35）。

## 仓库结构

```text
android/
  src/               Java 源码
  res/               图标、布局、样式等 Android 资源
  tools/             构建检查脚本
  tests/             纯 Java 逻辑测试
  third_party/       开源依赖（含 Xray、sherpa-onnx、Edge TTS 客户端库及其许可证）
  assets/            仅保留 ZZZ 与 AI 页面的原始 HTML/JS 源码；图片、视频、模型和 vendor 运行时不在这里
  AndroidManifest.xml
  lint.xml
  build.sh
```

## 明确没有放进仓库的东西

- `android/assets/` 下的游戏角色/UI 图片、视频、桌面磁贴图片、ASR/TTS/Live2D 模型，以及 `ai/vendor` 里的 Live2D/WebGL 运行时。它们与本次源码分开；其中不少是第三方作品，不能按本项目的 MIT 许可证再分发。
- 已构建的 APK（单独放在 GitHub Releases，不随仓库源码分发）。
- 签名密钥和签名密码。
- 个人开发日志、设备信息、测试 VPN 配置、旧文档。

仓库内保留的 WebView 源码：

- `android/assets/zzz/index.html`（绝区零主题的前端布局与交互）
- `android/assets/ai/index.html`、`app.js`、`file-fetch.js`（AI 助手页面源码）

它们引用的媒体、模型和 vendor 文件仍需自行补齐。

## 构建

环境要求：

- JDK 17
- Android SDK，包含 Platform 35 和 Build Tools 35.0.0（版本可用环境变量调整）
- Python 3
- Bash 4+（Windows 上用 Git Bash；Linux/macOS 需要对应平台的 SDK 工具）

在项目根目录设置环境变量后构建：

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-17
# Windows 上不要把 PATH 里的 Microsoft Store python 别名当可用解释器；
# 如自动检测失败，可显式指定：
# export PYTHON=/path/to/python3
cd android
./build.sh
```

不提供签名信息时，脚本会输出 `build/Yohaku-unsigned.apk`。自己签名：

```bash
export YOHKAU_KEYSTORE=/path/to/your-release.jks
export YOHKAU_KS_PASS='your-keystore-password'
export YOHKAU_KEY_ALIAS='your-key-alias'
export YOHKAU_KEY_PASS='your-key-password'   # 可省略，默认复用 keystore 密码
./build.sh
```

成功时输出 `android/build/Yohaku.apk`。

> 不要提交 keystore、`.env`、真实 API Key 或带个人设备信息的配置。项目自带的 `.gitignore` 已忽略常见签名与本地配置文件。

### 补齐素材

构建脚本会把 `android/assets/` 下的文件按原路径打进 APK。素材也可以放在仓库外，用 `YOHKAU_ASSETS_DIR=/path/to/assets` 指过去。若要让 ZZZ 主题和 AI 组件完整运行，需要补齐被排除的媒体、模型和运行时；请只使用你有权使用的素材，并遵守它们各自的许可证。

## 许可证

- 本仓库中由项目作者编写的源码、HTML/JS 页面和文档采用 [MIT](LICENSE)。
- 第三方依赖保留各自许可证，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 不在本仓库中的游戏角色、模型和素材不属于本项目的 MIT 许可证，版权归各自权利人所有。

本项目是第三方同人作品，与米哈游 / HoYoverse、Live2D 等公司没有关联；仓库不包含游戏本体，也不代表任何官方产品。