# PinBridge

把 ColorOS 的「钉到流体云 / 钉在后台」接到星流（AstraFlow）星河岛显示的 LSPosed 模块 + 配套应用。

- 系统桌面（com.android.launcher）通过 LSPosed 模块（PinBridge 自身，作用域桌面）开启钉住能力，并把 `oplus_pin_task` / `oplus_cancel_pin` 转发出来；
- 星河岛会话运行在 PinBridge 应用进程内（星流 SDK 按调用方 uid 校验包名），桌面绑定 PinService 保活；
- 支持钉住后 5 秒缩成最小胶囊、前台应用自动隐藏、钉住数量上限、已钉住应用在多任务菜单和上划面板中变灰并禁用等。

## 功能

- 拖到顶部钉住应用 → 在星河岛显示胶囊与展开卡片
- 钉住 5 秒后自动缩成「应用图标 + 图钉」最小胶囊
- 卡片点按打开应用，右侧「取消钉住」按钮
- 钉住的应用在前台时自动隐藏胶囊，回到其他应用/桌面后恢复
- 最多可钉住 3 个应用（应用内可调 1–20）
- 已钉住或已达上限时，多任务「更多」菜单与上划悬停面板中的「钉到流体云」变灰且不可点击
- 前台自动隐藏需要授予「使用情况访问权限」（应用内提供入口）

## 原理

```
Launcher (LSPosed: PinHook)
  ├─ AppFeatureUtils.isSupportPinCapsule() / CapsuleAnimationHelper$Config.isAppSupportCapsule() → true
  ├─ CapsuleAnimationController.createAnimateToCapsuleRapid() → 强制启动收回动画
  ├─ CapsuleManager.callCapsuleApi(oplus_pin_task / oplus_cancel_pin)
  │     ├─ 转发给 PinBridge ContentProvider(content://com.ds.pinbridge.pin)
  │     ├─ 5 秒后调用 provider 的 minimal 缩成最小胶囊
  │     └─ 返回 true（绕过 SystemUI 插件不返回 resultCode 的问题）
  ├─ 多任务「更多」菜单 / 上划悬停面板：已钉住或达上限时禁用「钉到流体云」
  └─ bindService(PinBridge.PinService) 保活应用进程

PinBridge (com.ds.pinbridge)
  ├─ PinManager: IslandClient 会话、capsule/card 构建、5 秒缩小、前台检测(UsageStatsManager)、恢复/隐藏
  ├─ PinProvider: pin / unpin / minimal / state / log / export 等接口
  ├─ PinReceiver: ACTION_PIN / ACTION_UNPIN / ACTION_OPEN 广播入口
  ├─ MainActivity: 开关（隐藏桌面图标、从最近任务隐藏）、最多钉住数、使用情况访问权限、导出日志(仅 debug)
  └─ LogFile / LogExporter: 仅 debug 构建写日志文件并支持导出 zip 到 Download
```

## 目录结构

```
PinBridge/
├── AndroidManifest.xml
├── assets/xposed_init, xposed_scope   # LSPosed 入口与作用域
├── res/                               # 图标资源
├── src/com/ds/pinbridge/
│   ├── PinHook.java       # LSPosed 桌面 hook
│   ├── PinManager.java    # 星河岛会话与钉住逻辑
│   ├── PinProvider.java   # 供桌面模块调用的 ContentProvider
│   ├── PinReceiver.java   # 广播入口
│   ├── PinService.java    # 被桌面绑定的保活服务
│   ├── MainActivity.java  # 模块设置页
│   ├── LogFile.java       # 滚动日志（仅 debug）
│   └── LogExporter.java   # 日志打包导出（仅 debug）
├── build.sh
└── README.md
```

## 构建

需要 Java 11、Android SDK build-tools 36.0.0 / platform android-36，以及以下依赖 jar：

| 环境变量 | 默认路径 | 说明 |
| --- | --- | --- |
| `ANDROID_SDK` | `/opt/android-sdk` | Android SDK |
| `STARFLOW_SDK_JAR` | `/root/pinbridge/sdk_x/classes.jar` | 星流星河岛 SDK（从 AstraFlow 中提取） |
| `KOTLIN_STDLIB_JAR` | `/root/pinbridge/libs/kotlin-stdlib.jar` | Kotlin 标准库（SDK 依赖） |
| `XP_API_JAR` | `/root/pinhook/libs/api-82.jar` | Xposed API 82 |

```sh
./build.sh debug        # dist/PinBridge-1.0.1-debug.apk
./build.sh release      # dist/PinBridge-1.0.1.apk
./build.sh all          # 同时构建 debug 与 release
```

首次构建若缺少 `keystore.jks` 会自动生成（密码 android / 别名 pinbridge）。

## 安装与使用

1. 安装 APK，在 LSPosed 管理器中启用 PinBridge，作用域勾选「系统桌面」（`com.android.launcher`）。
2. 重启桌面/手机使模块生效。
3. 打开 PinBridge 应用：
   - 可选「隐藏桌面图标」（隐藏后在 LSPosed 模块页长按本模块 →「模块设置」进入）；
   - 可设置「最多钉住应用数」（默认 3）；
   - 授予「使用情况访问权限」（前台自动隐藏必需）。
4. 在桌面把应用拖到顶部钉住，或在多任务卡片「更多」/ 上划悬停面板中选择「钉到流体云」。

## debug 与 release 的区别

| | debug | release |
| --- | --- | --- |
| 应用日志文件（`files/logs/pinbridge.log`） | 写 | 不写 |
| 「导出日志到 Download」按钮 / `export` provider | 有 | 无 |

其余功能完全一致。

## 兼容性

- OnePlus / ColorOS 16（系统桌面 16.6.9）实测通过
- LSPosed 2.2.1（旧版 `xposed_init` + meta-data 声明）
- Starflow AstraFlow v2.3.1.4（SDK 0.1.3 / protocol 7）

## 版本

### 1.0.1

- 修复：钉住后 5 秒内打开被钉住的应用，5 秒缩小调用会把已隐藏的胶囊重新显示出来
- 修复：应用进程重启后无法识别当前前台应用（胶囊一直显示）；改为更宽的前台查询窗口
- 修复：隐藏/显示调用失败时下一轮自动重试
- 启动恢复前先识别当前前台应用，避免给前台应用闪一下胶囊

### 1.0.0

- 钉住应用到星流星河岛显示胶囊/卡片
- 5 秒自动缩成最小胶囊（左图标 + 右图钉）
- 展开卡片右对齐「取消钉住」按钮；点按卡片打开应用
- 前台应用自动隐藏钉住胶囊
- 钉住数量上限（默认 3，可设置）
- 已钉住 / 达上限时多任务菜单与上划面板自动变灰并禁用重复钉住
