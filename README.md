# 译方块 · BLOCKL10N 安卓版

本地运行的 Minecraft 本地化工作台手机端：装到 Android 手机上就能上传模组 / 地图 / 资源包，AI 自动解包、逐条提取、精翻、回写、重新打包；也能用 AI 生成资源包、行为包、数据包、纯数据 Fabric 模组和皮肤。

> 手机版仓库：[github.com/547891/BlockL10N-Android](https://github.com/547891/BlockL10N-Android) · 下载：[手机版 Releases](https://github.com/547891/BlockL10N-Android/releases) · 电脑版仓库：[BlockL10N-Desktop](https://github.com/547891/BlockL10N-Desktop) · 许可证：[MIT](LICENSE)

![手机端任务页](docs/screenshot-android.png)

> 所有文件与 API 密钥只保存在手机应用私有目录，不会上传到任何第三方服务；只有翻译文本会发送到你配置的 AI 接口。

---

## 下载安装

从 [Releases](https://github.com/547891/BlockL10N-Android/releases) 下载 `BlockL10N-1.7.27.apk`（约 35 MB）直接安装，**不需要电脑配合，也不需要自己装 Python**。

- 应用内置 Python 3.11 运行时（Chaquopy）和完整后端，启动时在 `127.0.0.1:8765` 拉起本地服务（端口被占用会自动顺延），WebView 加载同一套界面
- 功能与电脑版一致：上传、扫描、翻译、逐条改译文、创作工坊、皮肤工坊、打包下载
- 输出文件保存到系统「下载」目录；Android 9 及以下首次下载会请求存储权限
- 支持 `arm64-v8a` / `armeabi-v7a`，Android 7.0（API 24）及以上
- 首次启动会把内置引擎解压到应用私有目录，约 3–8 秒，之后秒开
- 翻译期间有常驻通知（前台服务），切到后台或锁屏后任务不会被系统回收

### 第一次使用

1. 打开「设置」，填写 **Base URL**、**API Key**、**模型**，点「测试连接」。
2. 回「工作台」，用文件选择器选一个 jar / mcpack / mcaddon / mcworld / mctemplate / mrpack。
3. 扫描完成后点「开始翻译」，实时看进度；译文可以逐条手动改。
4. 点「打包」生成成品，再点「下载」。

`app.py`、`core/`、`static/` 与电脑版完全同源，翻译规则、创作工坊、皮肤工坊、接口配置、备份恢复等详细说明请看[电脑版 README](https://github.com/547891/BlockL10N-Desktop#README)。

## 手机端建议

- 设置里把并发降到 1–2，大包时更稳
- 超过 300 MB 的整合包建议回[电脑版](https://github.com/547891/BlockL10N-Desktop)处理
- 上传走系统文件选择器，可以直接从「下载」里选 jar / mcpack / mcworld / mctemplate
- **覆盖安装会保留全部数据**（设置、术语表、任务译文、工程、皮肤）。装新版时选「安装」，不要先卸载
- 若安装器提示「签名不一致」，说明旧包是另一把钥匙签的：先在旧版「设置 → 数据与备份 → 导出备份」，再卸载装新版，最后导入备份
- 每次版本升级后，第一次启动会自动打一份备份到 `下载/BlockL10N/`，重装也能从那里找回

## 自己构建 APK

需要 **JDK 17+**、**Android SDK 34**，以及 PATH 里的 **Python 3.11**（Chaquopy 打包内置运行时要用）。

```bash
# 如果 Android SDK 不在默认位置，新建 android/local.properties 写入：
# sdk.dir=/path/to/android-sdk
cd android
./gradlew assembleRelease
# 产物：android/app/build/outputs/apk/release/app-release.apk
```

构建时 Gradle 任务 `syncBlockl10n` 会自动把仓库根目录的 `app.py`、`core/`、`static/` 同步进 APK 的 `assets/blockl10n`，不需要手动复制。

签名密钥在 `android/keystore/blockl10n.jks`（alias `blockl10n`，storePassword / keyPassword 都是 `blockl10n2026`）。以后发新版请沿用同一个 key，否则无法覆盖安装。版本号在 `android/app/build.gradle` 的 `versionCode` / `versionName` 里改。

> APK 可以在无图形界面的构建机上交叉编译；如果真机启动失败，应用会直接把 Python 堆栈显示在启动页，方便定位。

## 代码结构

```
BlockL10N-Android/
├─ android/                安卓工程（Chaquopy + WebView 外壳、Gradle 配置、签名密钥）
│  ├─ app/src/main/java/   MainActivity（WebView、文件选择、应用内下载）
│  ├─ app/src/main/python/ boot.py（进程内单例 + 端口自适应启动 uvicorn）
│  └─ app/build.gradle     Chaquopy 依赖、syncBlockl10n 同步任务
├─ app.py                  本地 FastAPI 服务入口
├─ core/                   扫描、翻译、NBT、打包、创作、皮肤
├─ static/                 前端（无构建步骤）
├─ samples/                示例包
└─ docs/                   截图
```

手机上运行时，设置、任务译文、工程、皮肤和备份都保存在应用私有目录的 `data/` 下；「设置 → 数据与备份 → 导出备份」可以打包到系统「下载」目录，重装后导入即可恢复。

## 常见问题

**签名不一致装不上**：先导出备份，卸载旧版再装新版，最后导入备份。

**启动页卡住或报错**：应用会把 Python 堆栈直接显示在启动页；9000 端口范围内被占用时会自动顺延，点「重新启动」即可，不用清应用数据。

**下载文件找不到**：成品保存在系统「下载」目录下的 `BlockL10N` 文件夹。

**手机上能编译 Java 模组吗**：不能。手机上没有 JDK、Gradle 和依赖缓存，创作工坊只做静态检查，产出的 Java 模组是源码工程 zip，需要到电脑版仓库构建。

## 版本记录

完整历史版本记录见[电脑版仓库的版本记录](https://github.com/547891/BlockL10N-Desktop#版本记录)，手机版与电脑版共用同一套后端和前端，版本号与功能保持同步。

**1.7.27**（versionCode 38）

- 修复 AI 生成 `pack.mcmeta` / 基岩 `manifest.json` 数字写字符串导致游戏拒绝加载
- 纯数据 Fabric 模组自动声明 `fabric-api` 依赖；1.21+ 数据包目录改用单数命名并自检
- 修复规划竞态、删除项目/皮肤后后台线程写回、TOML 转义、`.mrpack` 支持、皮肤编辑器与设置保存等问题
- 全接口与页面实测通过，产物在真实 Minecraft 1.21.1 / 1.21.9 / 26.4 环境加载验证

## License

MIT
