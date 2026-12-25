<div align="center">
  <img src="assets/logo.png" width="110" alt="LiteLedger Logo" />
  <h1><strong>LiteLedger</strong></h1>
  <p><strong>A Local-First, ~600 KB Android Personal & Couple Ledger, Asset Tracker, and Task App crafted in pure Apple iOS HIG</strong></p>

  <p>
    <strong>English</strong> · <a href="README.zh-CN.md">简体中文</a>
  </p>

  <p>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/bendanxiaogou520/lite-ledger/ci.yml?branch=main&style=flat-square&label=CI" alt="CI Status" /></a>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/releases/latest"><img src="https://img.shields.io/github/v/release/bendanxiaogou520/lite-ledger?style=flat-square&label=Release&color=007AFF" alt="Latest Release" /></a>
    <a href="https://github.com/bendanxiaogou520/lite-ledger/stargazers"><img src="https://img.shields.io/github/stars/bendanxiaogou520/lite-ledger?style=flat-square&color=FF9500" alt="GitHub Stars" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-34C759?style=flat-square" alt="MIT License" /></a>
    <img src="https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/APK%20Size-~600%20KB-007AFF?style=flat-square" alt="APK Size ~600 KB" />
    <img src="https://img.shields.io/badge/Privacy-Local--First-5856D6?style=flat-square" alt="Local-First" />
  </p>
</div>

---

## Philosophy & Highlights

Most mobile finance apps bloat to 100+ MB with mandatory accounts, cloud subscriptions, loan ads, and cluttered dashboards. **LiteLedger** takes the opposite route: a single-APK, zero-bloat Android app (~600 KB) combining an ultra-clean **Apple iOS HIG** interface with native Android widgets, scheduled alarms, and an optional zero-server **Couple Sync** engine backed solely by your own private Gist.

- **Pure Apple iOS HIG Aesthetics**: Crisp light-first palette (`#F2F2F7` canvas + borderless pure-white grouped cards + `#007AFF` system blue + linear SVG iconography), with seamless manual switching between Light, Dark, and System themes.
- **100% Local-First & Offline by Default**: No registration, no mandatory cloud, no telemetry, no ads. Works completely offline out of the box, with automatic JSON snapshots saved to `Documents/` and one-tap CSV/JSON export & import.
- **3-Second Bottom-Anchored Entry**: Fixed bottom numeric keypad with inline expression evaluation (`+` / `-`), custom categories, private-entry toggle, and zero-scroll category selection.
- **5-Second Undo Toast**: Accidentally deleted a transaction or task? Tap **Undo** immediately to restore without friction.
- **Recurring Bills & Income**: Configure monthly rent, subscriptions, or salary templates with one-tap due posting right on the ledger screen.
- **Instant Search & Live Totals**: Filter records by keyword, category, or note with real-time expense/income totals updated as you type.
- **Assets, Tasks & Anniversaries**: Track net worth and 6-month trends (hidden behind a privacy mask by default), manage tasks & subtasks with native Android alarms, and count up/down important dates including **lunar calendar annual birthdays**.
- **Optional Zero-Server Couple Space**: Pair with your partner using your own private Gitee and/or GitHub Gist—browse each other's non-private bills, compare monthly spending, leave threaded comments & quick reaction tags on bills, assign partner reminders, receive native background notifications (`JobScheduler`, every 15 min), and display today's paired spending right on the Android home-screen widget.

---

## Zero-Conflict Dual-Cloud Four-File Sync Architecture

When Couple Space is enabled, LiteLedger never needs a backend server or database. Each partner owns two dedicated JSON files inside a single shared private Gist, completely eliminating concurrent write conflicts. Gitee acts as the primary low-latency channel with automatic fallback and asynchronous mirroring to GitHub.

```mermaid
flowchart LR
    subgraph A["Role A Device (Android)"]
        A1["Local Storage + Native Widget"]
        A2["Background JobScheduler (15m)"]
    end

    subgraph B["Role B Device (Android)"]
        B1["Local Storage + Native Widget"]
        B2["Background JobScheduler (15m)"]
    end

    subgraph Cloud["Your Private Gist (Gitee Primary + Optional GitHub Mirror)"]
        F1["me.json (Role A Ledger / Tasks / Anniversaries)"]
        F2["me_out.json (Role A Comments / Partner Tasks)"]
        F3["her.json (Role B Ledger / Tasks / Anniversaries)"]
        F4["her_out.json (Role B Comments / Partner Tasks)"]
    end

    A1 -- "Write Own Files Only" --> F1
    A1 -- "Write Own Outbox Only" --> F2
    F3 -- "Read Partner Snapshot" --> A1
    F4 -- "Read Partner Outbox" --> A2

    B1 -- "Write Own Files Only" --> F3
    B1 -- "Write Own Outbox Only" --> F4
    F1 -- "Read Partner Snapshot" --> B1
    F2 -- "Read Partner Outbox" --> B2
```

- **Strict Single-Writer Ownership**: Role A only writes `me.json` and `me_out.json`; Role B only writes `her.json` and `her_out.json`. Neither device can ever overwrite the other's data.
- **Passphrase-Encrypted Share Code (`LITE1:...`)**: Partner A enters their Gist credentials once, sets a temporary passphrase, and taps **Generate & Copy Share Code**. Partner B simply pastes the encrypted code and passphrase to pair automatically with the opposite role.
- **Flexible Cloud Modes**: Supports **Gitee only**, **GitHub only**, or **Gitee Primary + GitHub Backup** seamlessly.

---

## Comparison with Mainstream Ledger Apps

| Dimension | LiteLedger | Typical Cloud Ledger Apps | Subscription Finance Suites |
| :--- | :---: | :---: | :---: |
| **APK Size** | **~600 KB** | 80 – 200 MB | 100 – 250 MB |
| **Account Required** | **No (100% Offline)** | Mandatory phone/email | Mandatory account |
| **Ads & Loan Popups** | **Zero** | Frequent | None (Paid) |
| **Data Ownership** | **Local JSON + Your Private Gist** | Vendor servers | Vendor servers |
| **Couple Sync & Bill Chat** | **Built-in & Free (Zero Server)** | Paid VIP / Limited | Paid family tier |
| **Home Widgets & Alarms** | **Native Android Widgets + Reminders** | Often VIP-gated | Included |
| **License & Auditability** | **MIT Open Source** | Closed source | Closed source |

---

## Free Couple Space Setup Guide (Gitee / GitHub Gist)

> Skipping this step is completely fine—LiteLedger runs 100% offline as a full-featured personal ledger, asset tracker, and task manager without any cloud credentials.

### Step 1: Create a Private Gist (Pick Gitee, GitHub, or Both)

#### Option A — Gitee Gist (Recommended for fast direct access in Mainland China)
1. Sign in to [Gitee](https://gitee.com/) and create a **Private Gist (私有代码片段)** with any initial placeholder file (e.g., `init.json` containing `{}`).
2. Copy the **Gist ID** from the page URL (the alphanumeric string after `/codes/`).
3. Go to **Settings → Private Tokens (私人令牌)**, generate a new token with the **`gists`** scope checked, and copy it.

#### Option B — GitHub Gist (Global primary or secondary backup)
1. Sign in to [GitHub Gist](https://gist.github.com/) and create a **Secret gist** with an initial file `init.json` containing `{}`.
2. Copy the **Gist ID** from the URL (the 32-character hex ID after your username).
3. Go to **GitHub Settings → Developer settings → Personal access tokens (Tokens classic)**, generate a token with only the **`gist`** scope checked, and copy it.

### Step 2: Configure on Device A
1. Open **LiteLedger → Settings → Couple Space**.
2. Select **Role A**, enter your nickname, and paste your Gitee Gist ID + Token (and optionally your GitHub Gist ID + Token).
3. Tap **Test Connection & Enable Couple Space**.

### Step 3: Pair Device B in One Tap (Encrypted Share Code)
1. On Device A, stay in **Couple Space**, enter a temporary passphrase under **Share with Partner**, and tap **Generate & Copy Share Code**.
2. Send the `LITE1:...` text to your partner.
3. On Device B, open **Settings → Couple Space → Import Share Code**, paste the code, enter the passphrase, and tap **Decrypt & Enable**. Device B automatically selects **Role B** and completes the initial sync.

---

## Build from Source

### Prerequisites
- **JDK 17** (`JAVA_HOME` configured)
- **Android SDK** (Platform `android-34`, Build-Tools `34.0.0`, `ANDROID_HOME` configured)
- **Gradle 8.7+**

### Build Commands

```bash
# Clone the repository
git clone https://github.com/bendanxiaogou520/lite-ledger.git
cd lite-ledger

# Build release APK (automatically falls back to debug signing when keystore.properties is absent)
gradle assembleRelease --no-daemon
```

The generated APK is located at:
`app/build/outputs/apk/release/app-release.apk`

### Optional Build Customization
- **Release Signing**: Create a `keystore.properties` file in the project root (ignored by Git):
  ```properties
  storeFile=keys/release.jks
  storePassword=your_store_password
  keyAlias=your_key_alias
  keyPassword=your_key_password
  ```
- **Custom OTA Repository**: Override the update manifest repository at build time via Gradle property:
  ```bash
  gradle assembleRelease -POTA_REPO=your-user/your-repo
  ```
  Pass `-POTA_REPO=` (empty) to disable update checks completely. If no `version.json` exists in the repository, the app gracefully reports that you are already on the latest version.

---

## Contributing & Privacy Policy

Contributions, bug reports, and feature ideas are warmly welcomed! Please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

- **Security & Privacy Guarantee**: This repository contains zero hardcoded tokens, zero personal credentials, and zero analytics SDKs. Automated CI checks enforce JavaScript syntax validity, asset parity between `web/index.html` and `app/src/main/assets/index.html`, and strict privacy redline scanning on every commit.

---

## License

Released under the [MIT License](LICENSE).
