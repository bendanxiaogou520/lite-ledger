<div align="center">
  <img src="assets/logo.png" width="110" alt="LiteLedger Logo" />
  <h1><strong>轻记（LiteLedger）</strong></h1>
  <p><strong>本地优先、仅约 600 KB 的纯正苹果风安卓记账 / 资产 / 待办 / 双人协同开源应用</strong></p>

  <p>
    <a href="README.md">English</a> · <strong>简体中文</strong>
  </p>

  <p>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/bendanxiaogou520/lite-ledger/ci.yml?branch=main&style=flat-square&label=CI" alt="CI 状态" /></a>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/releases/latest"><img src="https://img.shields.io/github/v/release/bendanxiaogou520/lite-ledger?style=flat-square&label=Release&color=007AFF" alt="最新版本" /></a>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/stargazers"><img src="https://img.shields.io/github/stars/bendanxiaogou520/lite-ledger?style=flat-square&color=FF9500" alt="GitHub Stars" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-34C759?style=flat-square" alt="MIT 协议" /></a>
    <img src="https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/APK%20Size-~600%20KB-007AFF?style=flat-square" alt="安装包体积约 600 KB" />
    <img src="https://img.shields.io/badge/Privacy-Local--First-5856D6?style=flat-square" alt="本地优先" />
  </p>
</div>

---

## 核心设计理念与功能亮点

市面上的记账应用动辄上百 MB，塞满强制登录、会员弹窗、网贷推广与繁杂首页。**轻记（LiteLedger）** 选择回到极简初心：整个安装包仅约 **600 KB**，以纯正 **Apple iOS HIG** 视觉语言打造，集记账、资产、待办、纪念日与可选零服务器双人协同于一体。

- **纯正苹果风界面**：默认浅色通透观感（`#F2F2F7` 浅灰底 + 纯白无边框分组卡片 + `#007AFF` 系统蓝点缀 + 极简线性矢量图标），同时支持浅色 / 深色 / 跟随系统自由切换。
- **100% 本地优先，零广告零强迫**：无需注册账号、无任何追踪统计、不依赖第三方服务器。不开启双人空间时全功能离线可用，自动写入 `Documents/` 公共目录快照，并支持一键导出导入备份。
- **吸底零滚动 3 秒记账**：固定吸底数字键盘支持加减实时运算、自定义分类、私密账单标记，单手盲操无需翻页滚动。
- **5 秒防误删撤销**：删除账单或待办时底部弹出 5 秒撤销条，误触即刻恢复。
- **固定周期收支**：房租、会员订阅、工资等每月固定收支支持模板化配置，到期在首页顶部一键确认入账。
- **搜索实时合计**：按关键词、分类或备注搜索流水时，顶部同步实时汇总筛选结果的支出、收入与结余。
- **资产隐私、待办提醒与农历纪念日**：总资产默认星号遮罩并支持近 6 个月趋势图；待办支持子任务与系统原生到点闹钟通知；内置正数日 / 倒数日 / 每年循环纪念日（完整支持**农历生日每年自动换算**）。
- **可选零服务器双人空间**：只需绑定自己的免费私有代码片段（Gitee / GitHub Gist），即可免服务器实现双人互看公开账单、月度花销对比、账单下盖楼留言与快捷标签互动、互相派发提醒待办、每 15 分钟原生后台静默拉取通知（`JobScheduler`），并在安卓桌面小组件同屏展示今日双人花销与纪念日倒计时。

---

## 双云四文件无冲突同步架构

开启双人空间后，数据直接读写你自己的私有 Gist，不经过任何中转服务器。双方各自独占专属写入文件，从机制上彻底杜绝并发写覆盖冲突；同时支持 Gitee 主通道高速直连与 GitHub 备用通道自动容灾同步。

```mermaid
flowchart LR
    subgraph A["角色 A 设备（安卓端）"]
        A1["本地存储 + 桌面小组件"]
        A2["原生后台同步服务（每 15 分钟）"]
    end

    subgraph B["角色 B 设备（安卓端）"]
        B1["本地存储 + 桌面小组件"]
        B2["原生后台同步服务（每 15 分钟）"]
    end

    subgraph Cloud["你的私有 Gist（Gitee 主云 + 可选 GitHub 备用云）"]
        F1["me.json（角色 A 账本 / 待办 / 纪念日）"]
        F2["me_out.json（角色 A 留言 / 派发提醒）"]
        F3["her.json（角色 B 账本 / 待办 / 纪念日）"]
        F4["her_out.json（角色 B 留言 / 派发提醒）"]
    end

    A1 -- "仅写己方快照" --> F1
    A1 -- "仅写己方信箱" --> F2
    F3 -- "只读对方快照" --> A1
    F4 -- "只读对方互动" --> A2

    B1 -- "仅写己方快照" --> F3
    B1 -- "仅写己方信箱" --> F4
    F1 -- "只读对方快照" --> B1
    F2 -- "只读对方互动" --> B2
```

- **严格单写者隔离**：角色 A 仅写入 `me.json` 与 `me_out.json`，角色 B 仅写入 `her.json` 与 `her_out.json`，双方同时记账留言永不互相覆盖。
- **口令加密一键分享码（`LITE1:...`）**：一方配置完 Gist 后，设置临时口令即可生成加密分享码并复制；另一半粘贴分享码并输入口令，即可自动解锁凭据并切换到对立角色，免去重复填令牌的麻烦。
- **单云 / 双云随心选**：既可以**仅配 Gitee**（国内直连最快），也可以**仅配 GitHub**，还可以**双云同时配置**实现主备容灾。

---

## 与主流记账应用对比

| 对比维度 | 轻记（LiteLedger） | 常见互联网记账应用 | 订阅制财务套件 |
| :--- | :---: | :---: | :---: |
| **安装包体积** | **约 600 KB** | 80 – 200 MB | 100 – 250 MB |
| **强制注册登录** | **无需注册（默认纯离线）** | 强制绑定手机号 | 强制注册账号 |
| **开屏广告与借贷推广** | **零广告零推广** | 较常见 | 无（需付费） |
| **数据归属权** | **本地 JSON + 自管私有 Gist** | 厂商云端服务器 | 厂商云端服务器 |
| **双人同步与账单盖楼** | **内置免费（零中转服务器）** | 多为会员收费或受限 | 需家庭版订阅 |
| **桌面小组件与原生提醒** | **全免费内置（含双人状态栏）** | 部分需开会员 | 内置 |
| **开源与可审计性** | **MIT 开源可自编** | 闭源 | 闭源 |

---

## 免费双人空间保姆级配置指南（Gitee / GitHub Gist）

> 若仅需单人记账、管理资产与待办，可直接跳过本节——应用默认 100% 离线完好运行。

### 第一步：免费创建私有代码片段（二选一或双云同配）

#### 方案一：Gitee 代码片段（国内免代理直连，强烈推荐）
1. 登录 [Gitee](https://gitee.com/)，进入右上角 **新建代码片段**，权限选择 **私有**，随意创建一个初始文件（如 `init.json`，内容填 `{}`）并保存。
2. 复制浏览器地址栏中的 **Gist ID**（即 `/codes/` 后方的字母数字串）。
3. 进入 Gitee **设置 → 私人令牌 → 生成新令牌**，仅勾选 **`gists`** 权限，生成后复制令牌。

#### 方案二：GitHub Gist（可作备用容灾云，也可单独使用）
1. 登录 [GitHub Gist](https://gist.github.com/)，新建一个 **Secret gist**，初始文件名填 `init.json`，内容填 `{}`。
2. 复制地址栏用户名后方的 32 位 **Gist ID**。
3. 进入 GitHub **Settings → Developer settings → Personal access tokens (Tokens classic)**，生成仅勾选 **`gist`** 权限的令牌并复制。

### 第二步：在第一台手机完成连接
1. 打开 **轻记 → 设置 → 双人空间**。
2. 身份选择 **角色 A**，自定义你的昵称与对方称呼，填入 Gitee Gist ID 与令牌（可选同时填入 GitHub 备用云）。
3. 点击 **测试连接并开启双人空间**，提示连通即自动完成首次同步。

### 第三步：用口令加密分享码秒连另一半
1. 在第一台手机的 **双人空间** 页面下方找到 **一键分享给另一半**，输入一个你们约定的加密口令（如纪念日），点击 **生成加密分享码并复制**。
2. 把生成的 `LITE1:...` 密文发给对方。
3. 对方打开 **轻记 → 设置 → 双人空间 → 导入分享码**，粘贴分享码、输入同一口令并点击 **解密并开启双人空间**，应用将自动切换为 **角色 B** 并拉取同步！

---

## 本地自编译指南

### 环境依赖
- **JDK 17**（配置 `JAVA_HOME`）
- **Android SDK**（包含 `platforms;android-34` 与 `build-tools;34.0.0`，配置 `ANDROID_HOME`）
- **Gradle 8.7** 或以上版本

### 编译步骤

```bash
# 克隆仓库
git clone https://github.com/bendanxiaogou520/lite-ledger.git
cd lite-ledger

# 编译发布版安装包（未配置 keystore.properties 时自动回退调试签名，零门槛出包）
gradle assembleRelease --no-daemon
```

编译完成后，安装包位于：`app/build/outputs/apk/release/app-release.apk`。

### 可选进阶配置
- **配置正式签名**：在项目根目录新建 `keystore.properties`（已被 `.gitignore` 忽略，不会误提交）：
  ```properties
  storeFile=keys/release.jks
  storePassword=your_store_password
  keyAlias=your_key_alias
  keyPassword=your_key_password
  ```
- **自定义热更新仓库**：编译时可通过参数指定自己的更新源仓库，传空值则关闭更新检测：
  ```bash
  gradle assembleRelease -POTA_REPO=你的用户名/你的仓库名
  ```
  当目标仓库未发布 `version.json` 时，应用会温和提示「当前已是最新版本」，不会弹出报错。

---

## 参与贡献与开源协议

欢迎提交问题反馈与改进建议，提交代码前请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。本项目遵循 [MIT 开源协议](LICENSE)。
