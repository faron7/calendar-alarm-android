# calendar-alarm · GitHub 同步规则（实战定稿版）

> 适用范围：**仅适用于 calendar-alarm 项目**（作者 faron7、仓库 `faron7/calendar-alarm-android`、单仓库三模块 `:core` / `:app-local` / `:app-ai`），不作为其它项目的通用规则。
> 来源：calendar-alarm 项目 2026-12 实战沉淀，整合通用发布规则与本机环境约束。
> 使用方式：每次 push 前逐条过「第 10 节自检清单」，全部打勾才能推。
> 配套技能：`github-sync-rules`（对话中说「同步到 GitHub」自动调用）。

---

## 〇、总原则

- **公开即永久**：仓库一旦公开，代码、提交历史、Release 附件都无法真正撤回（删了也可能已被缓存、镜像、第三方抓取）。
- **宁可多留，不可误传**：拿不准的文件一律不进仓库；进了仓库的敏感信息一律视为已泄露。

---

## 一、推送前必查（隐私红线，先于一切）

**以下内容绝不能进仓库**，写入 `.gitignore` 后用 `git ls-files` 实测确认零命中：

| 类别 | 具体文件 | 原因 |
|---|---|---|
| 签名密钥 | `*.jks`、`*.keystore`、`keystore.properties`、`keys/` 目录 | 泄漏 = 别人可伪造升级包 / 应用身份被盗 |
| 云服务凭证 | API key、secret、token、`.env`、AGC / 华为云证书 | 客户端里的 key 等于公开泄露 |
| 本机配置 | `local.properties`、`local.bat`、含本机路径的 `*.bat` | 暴露用户名 / 内网路径 |
| 构建产物 | `*.apk`、`*.aab`、`build/`、`.gradle/`、`.idea/`、`dist/` | APK 只走 Releases，不进仓库树 |
| 工作记忆 | `.workbuddy/`、`*.log`、`*.bak*` | 与工程无关 |
| 模拟器残留 | `NVIDIA Corporation/` 等驱动日志目录 | 运行残留 |

**检查方式**：
```
git ls-files | grep -Ei "jks|key|env|properties|secret|token"
git log --all --diff-filter=A --name-only   # 扫历史，误传过必须 filter-repo 清历史
```

**个人身份信息**：README / 文档不得出现真实姓名 + 证件号、手机号、住址、单位内部信息；git 作者邮箱统一用 `faron@foxmail.com`（不用 GitHub noreply）。
**截图**：一律虚构数据——日历 / 日程类尤其注意，通知栏、日程截图可能暴露真实安排，必须用假日程、假联系人。
**已误传**：光删文件没用，须 `git filter-repo`（或 BFG）清历史后 force push；已公开的密钥视为已泄露，立即更换。

---

## 二、仓库基础三件套

1. **README.md**：项目简介、功能、安装截图、安装步骤、免责声明（「仅供学习交流」）
2. **LICENSE**：必须选协议（MIT / Apache-2.0 推荐）；不选 = 未授权，别人用也违法
3. **.gitignore**：至少覆盖 `build/`、`.gradle/`、`.idea/`、`local.properties`、`*.jks`、`*.key`、`.env`

---

## 三、作者与提交规范

- 作者身份统一：`faron7 <faron@foxmail.com>`（真实邮箱，非 noreply）
- LICENSE 用 MIT，`Copyright (c) 2026 faron7`
- 提交信息用中文、动词开头、说明「为什么改」：
  - ✅ `修复接口版启动崩溃：不再从 button.getContext() 强转 Activity`
  - ❌ `fix bug`
- 首次推送前，若历史提交作者不对且远程从未推送过，可 `git filter-branch` 重写作者；**远程有内容后禁止重写**

---

## 四、README 规范

- 顶部一行作者信息：`> 作者：[faron7](https://github.com/faron7) · 项目主页：<仓库地址>`
- **QQ 号等即时通讯号只放应用内（如「关于」弹窗），不放 README**——仓库读者用 Issues；QQ 留给直接拿安装包的人
- 必须有：功能清单、构建方法、签名配置说明（不含真实口令）、目录结构、隐私声明、已知限制
- 截图放 `screenshots/`，README 用表格引用：`| <img src="screenshots/01_home.png" width="240" /> |`

---

## 五、代码清理

- 清除代码中的 API key、服务器地址、内部系统名、注释里的内部域名、调试残留（`System.out.println`）
- 第三方库协议兼容：以 MIT / Apache 为主，不与所选 LICENSE 冲突
- `applicationId` ≠ `namespace` 的工程，凡拼组件名（activity-alias / receiver / service）**禁止用 `getPackageName()`**，写全类名

---

## 六、APK 分发（随 Release 上传，不进仓库树）

### 6.1 基本原则

- git 历史删不掉，**APK 一旦 push 进仓库就永远留在历史里** → APK 只走 GitHub Releases（tag `v<版本>`），Release 页自动下载 + 恶意软件扫描
- 编译 **release 版**（不是 debug）；README 写清安装方式：下载 APK → 允许「未知来源安装」
- 版本号：versionName 对外显示（正式版从 1.0 起算），versionCode 单调递增（覆盖安装的唯一判据）
- 分发前扫一遍 APK 确认无泄漏：`grep -ac "口令/邮箱特征词" classes.dex`（APK 里只有签名公钥，私钥在 jks 里，两者分离是签名机制决定的）

### 6.2 新版上传、旧版删除（v1.11 起，配合应用内检查更新）

应用内「检查更新」读的是 `GET /repos/{owner}/{repo}/releases/latest`，按附件文件名含 `AI`
匹配接口版 APK。为让它总能拿到**唯一、最新**的安装包，Release 维护规则改为：

- **同一个 Release（tag = 当前最新版本）**：挂两个附件——
  `BellCalendar-Local-v<版本>.apk` + `BellCalendar-AI-v<版本>.apk`。
- **发新版时**：① 新建 tag `v<新版本>` 的 Release，上传该版两个 APK；
  ② **删除旧版本 Release（含其附件）**，保证仓库里始终只有一个 Release。
  这样 `releases/latest` 不会返回旧包，也避免历史 APK 长期挂在公开仓库。
- **只保留最新版**是刻意取舍：本仓库 APK 供自用 / 小范围分发，不提供历史版本回退；
  需要旧版的用户从本地 `dist\` 取（该目录已被 `.gitignore` 排除，不进仓库）。
- 上传/删除可用本机会话的 GitHub MCP（无 create_release / upload_asset 工具时），
  或 `gh release create v<版本> dist/BellCalendar-*.apk` + `gh release delete <旧tag> --yes`；
  再不行就在 GitHub 网页 Releases 页手动传新版、删旧版。

### 6.3 检查更新的接口契约（改版本号/改名时必须同步核对）

- tag 用 `v<versionName>`（如 `v1.11`）——客户端取 `tag_name` 去掉开头的 `v` 作为版本号。
- APK 附件名必须含 `AI`（大小写不敏感）且以 `.apk` 结尾，否则接口版检查更新会认为
  「无可用安装包」而不提示。**本地版附件不要带 AI 字样**，避免误匹配。
- 接口版下载后做基本校验：大小 > 1MB、文件头 `PK`（zip/apk 标志），防止拿到错误页面。
- Android 8+ 拉起安装器前先判断 `canRequestPackageInstalls()`，未授权引导到
  `ACTION_MANAGE_UNKNOWN_APP_SOURCES`。

---

## 七、AI / 接口版应用的额外红线（双版本项目必看）

### 7.1 密钥与架构
- **大模型 / 第三方 API key 绝不硬编码进客户端**——APK 可反编译、仓库可直读
- 正确架构：客户端 → 自有后端代理 → AI 服务，key 只存在服务端
- 若坚持客户端直连：走 **BYOK 模式**（用户填自己的 key、本地加密存储），仓库内不含任何 key
- AI 后端、私有接口、数据库、部署脚本不进公开仓库

### 7.2 用户数据流
- 日程数据发给第三方 AI = 个人信息对外提供；AI 请求 / 响应日志（含日程内容）不入库
- prompt 模板可开源，但示例数据必须虚构；AI 对话式增删日程截图一律虚构

### 7.3 局域网接口的访问范围（v1.10 起）
- 接口版鉴权从「严格同掩码网段」放宽为「任意 RFC1918 私有地址」，便于交换机互通的
  不同网段互访。代价是**公司大内网 / 宿舍网里任何设备**只要拿到密钥就能访问。
- 因此 README 的警告必须与代码一致并醒目：仅限可信局域网临时开启，禁止端口映射 /
  公网暴露，用完点「停止接口」作废密钥；HTTP + 明文密钥无加密，不承载敏感数据。
- 推送前核对：README 的网段描述、错误码清单、`/api/doc` 内容须与实际代码版本一致，
  旧版截图（尤其凭证弹窗）要随界面改动重拍，避免文档与行为脱节。

### 7.4 双版本仓库结构
- 推荐**单仓库多模块**：`:core` + `:app-local` + `:app-ai`，或 Android `productFlavors`
- 不建议拆两个独立仓库：核心逻辑重复维护、版本必然漂移
- 开源范围：本地版可全开源；AI 版客户端可开源，服务端与密钥闭源

### 7.5 上架合规（华为审核 + 法律）
- 隐私政策必须明示「日程数据会传送给第三方 AI 处理」，写清第三方名称、用途、留存、是否出境
- AI 功能需用户**单独授权**，不得默认开启；日程含行踪 / 健康等敏感信息，按《个人信息保护法》需单独同意
- 优先国内大模型（DeepSeek / 通义 / 智谱），避免数据出境评估
- 华为隐私合规检测核对第三方 SDK 清单，接入的厂商 SDK 如实申报

### 7.6 开源版 vs 商店版
- 两边**名称、隐私政策、功能描述必须一致**
- 商店版需软著 + APP 备案；开源仓库零门槛
- 开源 ≠ 上架：GitHub 只是代码托管和分发渠道

---

## 八、推送流程（本机环境的现实约束）

本机**没有** SSH 密钥、`~/.git-credentials`、gh CLI，GitHub MCP 连接器令牌是旧账号的（对新仓库 403）。所以：

1. **首选**：`git push -u origin main` 让用户在自己的终端跑一次，浏览器登录一次即永久解决
2. 用户给 PAT（repo 权限）→ 写 Python 脚本走 GitHub REST API 全量推送（文本直读、二进制 base64；注意 API 推送会压成单提交、丢失本地历史）
3. **不要**为「顺便推一下」用 MCP `push_files` 硬推中文内容——终端 GBK 乱码风险，且 MB 级二进制截图塞不进工具参数

推送后验证：`git ls-remote --heads origin` 有输出 = 成功。

---

## 九、本机构建脚本注意

- Windows `.bat` 必须 **CRLF + GBK**（或全 ASCII），否则 cmd 逐字符报错；落盘用 `open(p,'wb').write(text.encode('gbk'))`
- 改源码用 Edit 工具，**不要用 python 脚本**（`'w'` 模式先截断文件、参数校验在后，异常会把文件截成 0 字节）

---

## 十、发布前自检清单（每次同步 GitHub 前过一遍）

- [ ] LICENSE 已选定，GitHub 页面自动识别 MIT 协议
- [ ] `.gitignore` 覆盖 jks / key / env / local.properties / `*.zip` / 操作记录 md
- [ ] `git ls-files` 无任何密钥、凭证、zip 压缩包、本机操作记录
- [ ] git 提交历史中无敏感文件（误传已 filter-repo 清理）
- [ ] 所有截图均为虚构数据，无真实个人信息
- [ ] README / 文档无个人身份信息；QQ 号只在应用内
- [ ] 提交作者邮箱统一为 `faron@foxmail.com`，历史作者全部为目标身份
- [ ] 远程有 main 分支，README / LICENSE / .gitignore 三件套齐全
- [ ] Releases 已放 release 版 APK（仓库树内无 APK）
- [ ] 当前版本 tag `v<版本>` 的 Release 已挂两个 APK（Local + AI，文件名带版本号）
- [ ] 旧版本 Release 及其附件已删除，`releases/latest` 只返回最新版本
- [ ] AI 版附件名含 `AI`，本地版不含（否则接口版检查更新会匹配错或匹配不到）
- [ ] `build.gradle` / `build.bat` / README / CHANGELOG 的版本号与 Release tag 一致
- [ ] 隐私政策已放入仓库，含第三方 AI 数据处理与授权声明（本项目接口版仅局域网、
      数据不外发，README「隐私」章节即声明；若上架应用商店须另出独立隐私政策文件）
- [ ] 代码中无任何硬编码 API key（含大模型密钥）
- [ ] AI / 接口版后端地址与密钥不在公开仓库
- [ ] 商店版与开源版信息一致
- [ ] 仓库可见性确认（public / private）无误
- [ ] 本地 `git status` 干净

---

## 附：相关文件

- 通用详尽规则：`../GitHub开源发布规则.md`（上一级目录）
- 可复用技能：`~/.workbuddy/skills/github-sync-rules/SKILL.md`
