# 日历闹钟 · Calendar Alarm

<img src="icon_preview.png" width="88" align="right" alt="应用图标" />

一个**不联网也能用**的 Android 提醒 / 闹钟应用。纯原生 Java 实现，只依赖 AndroidX 与 Material，
没有广告、没有统计 SDK、没有账号体系，日程数据全部保存在手机本地。

除了日常的「一次性提醒 + 每月循环 + 多个提醒时间」，还额外提供一个可选的
**局域网 API 版本**：手动开启后，同一 WiFi 下运行在电脑上的 AI 助手可以通过 HTTP 接口
直接增删改日程，改完手机照常到点响铃。

---

## 界面截图

本地版：

| 首页 | 新建 / 编辑 | 全屏响铃 |
| :---: | :---: | :---: |
| <img src="screenshots/01_home.png" width="240" /> | <img src="screenshots/02_edit.png" width="240" /> | <img src="screenshots/05_ring.png" width="240" /> |

接口版（比本地版多出「接口服务」按钮与 AI 操作时的全屏遮罩）：

| 生成给 AI 的连接凭证 | AI 操作期间的遮罩 | 桌面小组件 |
| :---: | :---: | :---: |
| <img src="screenshots/06_api_dialog.png" width="240" /> | <img src="screenshots/07_overlay.png" width="240" /> | <img src="screenshots/10_widget.png" width="240" /> |

> 截图跑在模拟器上，演示数据均为虚构；凭证里的 `10.0.2.15` 是模拟器内网地址，真机上是手机的实际局域网 IP。

## 功能

- **一条提醒最多 5 个时间点**：比如「提前 1 天 20:00」「当天 07:30」「当天 19:00」写在同一条里，互相不覆盖。
- **每月循环**：按日期每月重复；同时以 `RRULE:FREQ=MONTHLY` 写入系统日历，跨月不漏。
- **双通道触发**：`AlarmManager.setAlarmClock()` 精确闹钟 + 系统日历事件。即使 APP 被后台清理，
  系统日历仍会在到点提醒。
- **全屏响铃页**：亮屏弹出、可贪睡（0/5/10/15/30/60 分钟 × 0~5 次）、可换铃声、可只振动。
- **勿扰时段**：深夜只振动不响铃，时段可自选。
- **桌面小组件**：1×4 横向「近期日程」，按时间顺序显示日期、时刻、标题，每条一个浅色底色。
- **从系统日历导入**：把已有的日历事件批量转成本 APP 的提醒。
- **重启自恢复**：`BOOT_COMPLETED` 后自动重注册全部闹钟；常驻前台服务负责周期校准。
- **列表排序**：过期 / 已响过的自动置灰沉底，不会再干扰视线。

## 两个版本

**一个仓库、三个模块**：`:core` 装全部日历 / 闹钟逻辑，两个 app 模块只差在入口与权限上，
所以两份产物功能一致、维护只有一份代码。包名不同，可以同时装在一台手机上、数据互不干扰。

| | 本地版 | 接口版 |
|---|---|---|
| 应用显示名 | 日历闹钟 | 日历闹钟 |
| APK 文件名 | `BellCalendar-Local-v1.05.apk` | `BellCalendar-AI-v1.05.apk` |
| Gradle 模块 | `:app-local` | `:app-ai` |
| applicationId | `com.bellcalendar.alarm` | `com.bellcalendar.alarm.api` |
| 网络权限 | **无 INTERNET**（连权限页都不显示网络项） | 有 INTERNET（只监听局域网端口，不主动外连） |
| 说明 | 纯本地提醒 / 闹钟 | 多一个「接口服务」按钮，供电脑上的 AI 改日程 |

> 两个包用两把不同的密钥签名，因此**不能互相覆盖安装**；升级时请装同一个版本。

## 构建

**环境**

- JDK 17 或更高（AGP 8.7 要求）
- Android SDK Platform 34、Build-Tools 34.0.0
- Gradle 8.7+（仓库里带了 wrapper，也可以直接用系统 gradle）

**命令行**

```bash
# Linux / macOS
./gradlew :app-local:assembleRelease :app-ai:assembleRelease

# Windows
gradlew.bat :app-local:assembleRelease :app-ai:assembleRelease
```

产物：

- 本地版 `app-local/build/outputs/apk/release/app-local-release.apk`
- 接口版 `app-ai/build/outputs/apk/release/app-ai-release.apk`

**Windows 一键出双包**

```bat
build.bat
```

脚本会编译两个模块，并把成品复制到项目根目录，命名为
`BellCalendar-Local-v<版本>.apk` / `BellCalendar-AI-v<版本>.apk`（版本号取自 `build.gradle` 的 `ext`）。
如果本机的 JDK / Gradle 不在 PATH 里，复制 `local.bat.example` 为 `local.bat` 填好自己的路径即可
（该文件已被 `.gitignore` 排除）。

**签名配置**

仓库里**不含任何密钥库和口令**。要出正式包，复制 `keystore.properties.example` 为
`keystore.properties`，填入自己的密钥库路径与口令：

```properties
standard.storeFile=keys/bellcalendar.jks
standard.storePassword=******
standard.keyAlias=bellcalendar
standard.keyPassword=******

api.storeFile=keys/bellcalendar_api.jks
api.storePassword=******
api.keyAlias=bellcalendarapi
api.keyPassword=******
```

`gradle/signing.gradle` 的读取顺序是：`keystore.properties` → 同名环境变量
（`BELL_STANDARD_STOREFILE` 等）→ 都没有则退回 debug 签名（能装机自测，但不能覆盖正式包）。

## 构建

**环境**

- JDK 17 或更高（AGP 8.7 要求）
- Android SDK Platform 34、Build-Tools 34.0.0
- Gradle 8.7+（仓库里带了 wrapper，也可以直接用系统 gradle）

**命令行**

```bash
# Linux / macOS
./gradlew assembleRelease

# Windows
gradlew.bat assembleRelease
```

产物在 `app/build/outputs/apk/<flavor>/release/`，其中 flavor 为 `standard` 或 `api`。

**Windows 一键出双包**

```bat
build.bat
```

脚本会编译两个变体，并把成品复制到项目根目录，文件名带上 `app/build.gradle` 里的 `versionName`。
如果本机的 JDK / Gradle 不在 PATH 里，复制 `local.bat.example` 为 `local.bat` 填好自己的路径即可
（该文件已被 `.gitignore` 排除）。

**签名配置**

仓库里**不含任何密钥库和口令**。要出正式包，复制 `keystore.properties.example` 为
`keystore.properties`，填入自己的密钥库路径与口令：

```properties
standard.storeFile=app/bellcalendar.jks
standard.storePassword=******
standard.keyAlias=bellcalendar
standard.keyPassword=******

api.storeFile=app/bellcalendar_api.jks
api.storePassword=******
api.keyAlias=bellcalendarapi
api.keyPassword=******
```

`app/build.gradle` 的读取顺序是：`keystore.properties` → 同名环境变量
（`BELL_STANDARD_STOREFILE` 等）→ 都没有则退回 debug 签名（能装机自测，但不能覆盖正式包）。

## 接口版：让 AI 直接改日程

**开启**：打开接口版 → 首页底部「接口服务 · 生成给 AI 的连接信息」→ 会启动一个本地 HTTP 服务，
并生成一整段文字（地址、密钥、时区、接口清单、字段说明、curl 示例）。复制发给 AI 即可。

**三重校验，缺一不可**

1. **同局域网**：来源 IP 必须与手机 WiFi 同网段（按真实掩码计算），只有 `127.0.0.1` 例外；
2. **密钥**：`X-Api-Key` 请求头或 `?key=` 参数；每次开启重新生成，连续错 8 次自动停服；
3. **APP 在前台**：退到后台或锁屏的请求一律返回 `423 app_not_foreground`。

**接口**

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/ping` | 连通检测，返回服务器时间、时区、提醒总数、`uiLocked` |
| GET | `/api/alarms` | 列出全部提醒 |
| GET | `/api/alarms/{id}` | 查询单条 |
| POST | `/api/alarms` | 新建 |
| PUT | `/api/alarms/{id}` | 修改（只传要改的字段） |
| DELETE | `/api/alarms/{id}` | 删除 |

**字段**

| 字段 | 说明 |
|---|---|
| `title` | 必填，事项名称，最多 30 字 |
| `times` | 必填，1~5 个时间点；`"2026-12-12 09:00"` 或毫秒时间戳 |
| `note` | 备注，可选，最多 100 字 |
| `monthly` | 是否每月循环，默认 `false` |
| `snoozeMin` | 贪睡间隔，0/5/10/15/30/60 分钟，默认 0 |
| `snoozeTimes` | 贪睡次数，0~5，默认 0 |
| `vibrate` / `active` | 是否振动 / 是否启用 |

```bash
curl -H "X-Api-Key: <密钥>" "http://<手机IP>:8765/api/ping"

curl -X POST -H "X-Api-Key: <密钥>" -H "Content-Type: application/json" \
     "http://<手机IP>:8765/api/alarms" \
     -d '{"title":"开会","times":["2026-12-12 09:00"],"monthly":false}'
```

**手机端锁定**：AI 每发一次通过校验的请求，界面就会盖上一层遮罩并锁住手机操作，
避免人和 AI 同时改同一条提醒互相覆盖；AI 停手 60 秒后自动解锁，也可以在遮罩上手动结束会话。

> ⚠️ 接口没有加密（HTTP + 明文密钥），设计前提是**在你信任的家庭 / 办公局域网内临时开启**。
> 不要在公共 WiFi、公司大内网或开启端口映射的情况下使用；用完点「停止接口」，密钥立即作废。

## 隐私

- **本地版不申请 `INTERNET` 权限**，物理上无法联网（可自行用 `aapt2 dump badging` 或
  `apksigner` 核对）。
- 没有广告 SDK、统计 SDK、崩溃上报、账号登录；依赖只有 `androidx.appcompat`、`androidx.core`、
  `androidx.recyclerview`、`com.google.android.material`。
- 提醒数据保存在应用私有目录 `files/alarms.json`，不导出、不上传，卸载即清除。
- 接口版只在用户手动开启后监听局域网，不向任何服务器发数据；停止接口或结束进程即失效。
- 仓库里不包含任何密钥库、口令、个人路径与本机配置（见 `.gitignore`）。

## 目录结构

```
calendar-alarm/
├── core/                        两个版本共用：全部业务逻辑与界面
│   └── src/main/
│       ├── java/com/bellcalendar/alarm/
│       │   ├── BellApp.java         应用入口（图标日期、常驻服务、前后台统计）
│       │   ├── spi/                 与接口版之间的唯一契约（ApiBridge / ApiLock / AppState）
│       │   ├── receiver/            闹钟触发、开机重注册
│       │   ├── service/             前台保活、响铃
│       │   ├── ui/                  首页、编辑、导入、响铃页、列表适配器
│       │   ├── util/                数据存储、调度、系统日历、勿扰、图标
│       │   └── widget/              桌面小组件
│       ├── res/                     布局、主题、图标（含 31 张日期图标）
│       └── AndroidManifest.xml      全部组件 + 基础权限
├── app-local/                   本地版：只有一张清单（Application + 无网络权限）
├── app-ai/                      接口版：HTTP 服务、凭证生成、锁定遮罩、INTERNET 权限
├── gradle/signing.gradle        签名读取（两个 app 模块共用）
├── build.bat                    一次出两个包
└── screenshots/                 README 用的界面截图
```

**为什么接口版单独成模块**：core 里连一行网络代码都没有，本地版从编译产物层面就不带 AI 接口实现，
不是靠运行时开关藏起来。两边通过 `spi/ApiBridge` 通信——接口版在 `Application` 启动时把自己注册进去，
core 只负责显示 / 隐藏按钮并转发点击；本地版没有注册，入口自然消失。

数据流只有一条：**界面操作与接口操作都走 `AlarmStore` + `AlarmScheduler` + `SystemCalendarUtil`**，
三者同步更新，所以不会出现「界面改了、系统日历没改、到点不响」的情况。

## 版本号规则

- `versionName` 是给人看的：`1.0` → `1.01` → `1.02` …每次 +0.01；
- `versionCode` 是给系统看的：**必须单调递增**（当前 29），否则覆盖安装会被系统拒绝。

改版本时改 `build.gradle` 顶部的 `ext.appVersionCode / ext.appVersionName`（两个模块都从这里取），
再改 `build.bat` 的 `set VER=`（只影响成品文件名）。

## 已知限制

- 需要 Android 8.0（API 26）及以上。
- Android 12+ 需要在系统设置里允许「精确闹钟」，否则触发时间可能被系统推迟。
- 国产 ROM 的后台限制较严，建议在系统设置里给本应用「允许自启动 / 不限制耗电」。
- 接口版的 AI 必须运行在**同一局域网的电脑**上；云端 AI（网页版、手机 APP 版）无法访问
  `192.168.x.x` 这类内网地址。

## 二次开发

`开发约定.md` 记录了工程约定：三个模块的边界、出包方式、三通道同步规则、
`minSdk 26` 下不能用的 API、遮罩的挂载位置与解锁路径等。改代码前建议先读一遍。

## 许可

本项目采用 [MIT License](LICENSE) 开源，可自由使用、修改、分发，请保留版权声明。
