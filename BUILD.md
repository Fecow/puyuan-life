# 构建普院生活

面向需要自行编译的开发者。功能说明见 [README.md](README.md)。

## 环境

- JDK 17
- Android SDK Platform 36、Build-Tools 36.0.0、Platform-Tools
- Gradle 8.14.3（用仓库内的 wrapper，不用自己装）
- 不需要 Python，也不需要 NDK

在 Android Studio 中直接打开项目，或者设置 `JAVA_HOME` 并在项目根目录创建 `local.properties`：

```properties
sdk.dir=D:\\android-sdk
```

SDK 与 JDK 的路径按你自己的安装位置填，不需要原作者机器的目录。

## 构建

```bash
./gradlew :app:testDebugUnitTest   # 单元测试（纯 JVM，不需要设备）
./gradlew :app:assembleDebug       # 调试包，含 arm64-v8a + x86_64
./gradlew :app:assembleRelease     # 正式包，仅 arm64-v8a
```

Windows 下把 `./gradlew` 换成 `gradlew.bat`。

产物位置：

- Debug：`app/build/outputs/apk/debug/`
- Release：`app/build/outputs/apk/release/`

依赖走阿里云镜像，首次全量构建约 4 分钟，增量约 20 秒，release 约 2 分钟。release 包启用了 R8 混淆与资源压缩，体积约 13.5 MB。

正式包只打 `arm64-v8a`，是因为 `splits.abi` 与 `ndk.abiFilters` 互斥，这里选了更直接的「按 buildType 选 ABI」：debug 双 ABI 方便跑模拟器，release 单 ABI 控制体积。

## 签名

把 `keystore.properties.example` 复制成 `keystore.properties`，填自己的密钥：

```properties
storeFile=timetable-release.jks
storePassword=******
keyAlias=puyuan
keyPassword=******
```

- `storeFile` 可以是相对项目根的路径，也可以是绝对路径
- **没有密钥时产出的是未签名 release 包**，不是用调试签名顶替。两者签名不同，混用会让已安装用户无法覆盖升级
- `keystore.properties`、`*.jks`、`local.properties` 都在 `.gitignore` 里，不要提交

## 更新源配置

在 `gradle.properties` 里二选一，两个都留空则不检查更新：

```properties
# 自建静态清单（正式分发推荐，国内速度快）
puyuan.updateUrl=https://你的域名/puyuan/version.json

# 或 GitHub Releases（内测用，仓库必须公开）
puyuan.githubRepo=用户名/仓库名
```

清单格式与托管要求见 [docs/update-hosting.md](docs/update-hosting.md)。改完要重新出包才生效——这两个值编译进 `BuildConfig`。

## 发版

```bash
bash tools/publish.sh 1.0.4            # 只出包，生成 release/version.json 与说明
bash tools/publish.sh 1.0.4 --github   # 出包并创建 GitHub Release
```

脚本会依次做：改 `versionCode` / `versionName` → `assembleRelease` → 算 SHA-256 → 写更新清单与 release notes。

## 离线演示包与截图

`demo` 变体复用生产界面，喂虚构数据，并且**移除了联网权限**，不会读写正式应用的私有目录：

```bash
./gradlew :app:assembleDemo
adb install -r app/build/outputs/apk/demo/app-demo.apk
adb shell am start -n com.fengkao.timetable.demo/com.fengkao.timetable.demo.DemoActivity --es screen profile
```

`screen` 可选：`welcome`、`login`、`shower`、`shower-login`、`wash`、`wash-login`、`learning`、`grades`、`profile`，省略时打开课表。另有 `state` 参数可取 `single`、`empty`、`busy`、`error`、`active`、`detail`，用于截取特定状态。

换页面前先结束上一个 Demo Activity，否则旧状态会留着。演示包拥有独立 `applicationId`（`cn.jiege.campus.demo`），**不要当作正式包发布**。

## 小组件适配

2×2、4×2 是启动器网格规格，实际外形取决于桌面行列数与屏幕比例。当前实现按屏幕方向选宿主宽高；Android 12 及以上会限制异常偏高格子的卡片高度，标准桌面上的正常缩放保留。Android 8–11 直接使用宿主原始尺寸。

## 验证边界

单元测试用 MockWebServer 验证协议与状态处理，覆盖解析、金额精度、位掩码、会话兜底、版本比较等纯逻辑。**模拟器截图不证明真实短信、支付、蓝牙设备或现场启动成功**——这些必须在有对应账户和真实设备的现场验证。
