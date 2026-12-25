# Contributing to LiteLedger

Thank you for your interest in contributing to **LiteLedger**! We welcome bug reports, UI polish, accessibility improvements, documentation updates, and feature pull requests.

## Project Architecture

- `web/index.html` — Single-file frontend containing all HTML, CSS (Apple iOS HIG), and vanilla JavaScript (ledger, assets, tasks, lunar anniversaries, local backups, and optional Gist couple sync).
- `app/src/main/assets/index.html` — Bundled WebView asset. **Must remain byte-for-byte identical to `web/index.html`** (automatically synced during Gradle `preBuild` via `copyWebAsset`).
- `app/src/main/java/com/liteledger/app/` — Lightweight zero-bloat Android native shell:
  - `MainActivity.java`: Edge-to-edge WebView host, JS bridge, MediaStore backups, and optional OTA update checker.
  - `CoupleSyncJobService.java`: Pure Android `JobScheduler` background poller for partner comments, partner tasks, and widget spending refresh.
  - `LedgerWidgetProvider.java` & `AnnivWidgetProvider.java`: Home-screen AppWidgets.
  - `ReminderScheduler.java`, `ReminderReceiver.java`, `BootReceiver.java`: Local alarm scheduling & reboot recovery.
  - `BackupHelper.java`: Scoped-storage JSON/CSV export to `Documents/`.

## Design & Engineering Guidelines

1. **Zero-Bloat Philosophy**: Avoid adding heavy third-party Android or frontend dependencies. Keep the release APK lightweight (~600 KB).
2. **Apple iOS HIG Visual Consistency**: Maintain the crisp light-first aesthetic (`#F2F2F7` background, borderless pure-white grouped cards, `#007AFF` primary tint, linear SVG icons) and ensure dark mode parity.
3. **Strict Privacy & Security**:
   - Never commit personal tokens, Gist IDs, private keys, `keystore.properties`, or personal photos/base64 avatars.
   - Offline single-user functionality must always work 100% without any network permissions or cloud accounts.
4. **Asset Parity**: Whenever you edit `web/index.html`, copy it to `app/src/main/assets/index.html` (or run `gradle copyWebAsset`) before committing.

## Local Verification Checklist

Before opening a pull request, please verify:

1. **JavaScript syntax**: Ensure all `<script>` blocks in `web/index.html` parse cleanly under Node.js.
2. **SHA-256 parity**: Confirm `web/index.html` and `app/src/main/assets/index.html` have identical SHA-256 digests.
3. **Android build**: Run `gradle assembleRelease --no-daemon` and confirm it compiles cleanly with zero errors.

## Pull Request Process

1. Fork the repository and create a descriptive feature branch (e.g., `feat/export-filter` or `fix/lunar-leap-day`).
2. Keep commits focused and clear.
3. Open a pull request describing the motivation, changes, and verification steps.
