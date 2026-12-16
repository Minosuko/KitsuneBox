# KitsuneBox

<img src="KitsuneBox.png" width="128" alt="KitsuneBox icon" />

[English](README.md) · [简体中文](README_zh.md)

A **Tricky Store `keybox.xml` viewer and manager** for rooted Android devices, written in Kotlin + Jetpack Compose with UI built on [mochi-compose](https://github.com/feice11/mochi-compose).

KitsuneBox is a rebrand and extension of [RootToolbox](https://github.com/p90rushb666/RootToolbox), adding multi-language support and keeping pace with the module ecosystem.

> [!WARNING]
> **Read the [Disclaimer](#disclaimer) before use.** This tool requires root privileges and writes to `/data/adb`. Back up your data first; this project does not host, generate, or distribute any key material.

## Features

- **Root environment check**: authorization status, shell identity (uid), `su` path, SELinux state, root manager type, system version and device model; automatically re-checked on every foreground return.
- **Module scan**: detects whether the Tricky Store module is installed and its version by scanning `/data/adb/modules/tricky_store`, `modules_update`, `teesimulator` and other candidate directories.
- **Module load confirmation**: read-only checks of the module directory, `module.prop`, `disable` / `remove` / `update` markers, pending-update directory, and the keybox's mtime / size / SHA-256, producing a **Loaded / Pending reboot / Not installed / Unknown** verdict with reasons. A successful file write is never reported as "Loaded"; when evidence is insufficient the verdict is always "Unknown". The Zygisk switch is no longer read — `magisk --sqlite` returns nothing or stale values on KernelSU / APatch / Zygisk Next, which would misreport enabled devices as not loaded.
- **Online keybox index**: aggregates the `evoker.qzz.io` and `keybox.kowx712.cc` third-party directories, showing status (valid / expired / revoked / unknown), triple-green rating, update time, expiry, certificate chain count and SHA-256. The former offers direct links with in-app downloads; the latter's download endpoint is protected by Cloudflare Turnstile, so the app opens the browser and **never tries to bypass the check**.
- **Install preview (two-phase commit)**: tapping an entry downloads to memory and parses it first, showing the source, size, SHA-256, DeviceID, algorithm, certificate count, earliest expiry, index rating, the full target path, and a diff against the current on-device file; verification failures cannot enter the confirm state. Only after confirmation is anything written. Locally imported `xml` files go through the same preview pipeline.
- **Safe replacement flow**: XML validity check → back up the original as `.bak.<timestamp>` and verify its size → write to a temp file → `chmod` / `chown` / `mv` / `restorecon` → SHA-256 read-back verification; any failure keeps the backup and attempts a rollback. Optional "verify device credentials before writing".
- **Backup center**: scans `keybox.xml.bak.*` / `*.bak` under the target directory, parsing timestamps (filename + `stat` correction), size, SHA-256 and certificate info; supports read-only preview, one-tap restore, single delete, and "keep latest N" bulk cleanup. Restores go through the same backup → write → verify → rollback pipeline; it never plain-copies.
- **Key attestation**: requests the device's own Google attestation key (AndroidKeystore attestation) — **reads no keybox.xml and needs no root**. The top of the page shows the root certificate grade (Google RKP / Google hardware attestation root / AOSP software root / Samsung Knox root / OEM root / unknown root), followed by **bootloader lock state**, then the certificate chain (subject / not-before / not-after / serial / validity), TEE, build fingerprint, trust root (VerifiedBootKey / VerifiedBootHash / VerifiedBootState / deviceLocked) and the attestation challenge. Certificates are parsed locally and never uploaded; **revocation status is judged against a local cache of Google's official list**: fetched once, cached for 24 hours, with an update prompt when stale, and a manual "Fetch latest revocation list" in Settings or on the attestation page (some networks may need a VPN for Google). One check per cold start, nothing on background return, and a manual re-check on the home card.
- **Module update check**: scans `/data/adb/modules/*/module.prop` for `updateJson` and compares against the matching GitHub Release, flagging newer versions; zips can be downloaded with inline per-row progress, cancellable at any time, and the button turns into "Open / Delete" once finished. Temp files are centrally managed with a one-tap clear (two-step confirmation). Packages are stored only in app-private storage, never written to `/data/adb`; **flashing is not provided**.
- **Diagnostics**: in-memory log (max 600 entries), crash reports, and one-tap copy of the full diagnostics report for bug reports.
- **Module catalog**: opens on the category page (Root managers, Zygisk implementations, LSPosed frameworks, app hiding, mount modules, TEE emulation, ad blocking); tapping a category expands its module list, sorted alphabetically. Each entry queries the latest GitHub Release online, showing version and package size with the download button at the row end, including live progress, cancel and "Open". The header shows index progress; categories unlock once the index is ready. A separate "Downloads" page can open / delete / clear all. The index comes from the repo's `modules/index.json` with a bundled fallback copy. The Zygisk category lists **Zygisk Next** and its open-source continuation **[ReZygisk](https://github.com/PerformanC/ReZygisk)**; the mount category lists MagicMount, Mountify, NoMount and **[HyBridMount](https://github.com/Hybrid-Mount/meta-hybrid_mount)**.
- **dex2oat compilation**: the start button sits at the top with a summary of current settings; choose scope (user apps / all apps, with the pending count shown in the chip), mode (quicken / speed-profile / speed, with vector icons) and threads (system / 2 / 4 / 8 / all, with vector icons). The compile queue and progress persist across interruptions and resume from the remaining apps; failures are listed per-app with reasons when done. A foreground-service notification runs during compilation (purely standard notifications, avoiding vendor extras that crash Xiaomi SystemUI), plus setup flows for notification permission, battery-optimization whitelisting and accessibility keep-alive. Requires root.
- **Settings**: language, dark mode, Monet dynamic color, theme accent, check-on-launch toggle, attestation detail toggle and timeout, backup retention count, credential verification before writing.
- **Multi-language**: ships with **English (default) / 简体中文 / 繁體中文 / Tiếng Việt / Español**, switchable instantly in Settings (defaults to the system language); system resources such as the launcher icon and accessibility description are localized too.

The UI is entirely based on [mochi-compose](https://github.com/feice11/mochi-compose): the bottom tab bar has a gel-blob trailing droplet, and section switches use the library's `MochiBlurCrossfade` as a pure fade (`blur = 0.dp` creates no offscreen blur layer, avoiding full-page capture overhead); module checks do the opposite, running only the `MochiListRow` value slot through the library's default 8dp blur replacement. Home is a "full-width root card + two directory cards per row" layout with container-transform transitions and press morphing/highlight; lists, dialogs, segmented controls, switches and progress rings all use library components.

## Requirements

| Item | Requirement |
| --- | --- |
| Device | Android 10 (API 29) or newer |
| Access | Rooted (Magisk / KernelSU / APatch, etc.) with root granted to this app |
| Module | Tricky Store installed when reading/writing `keybox.xml` |
| Build | JDK 17+ (verified on JDK 21), Android SDK Platform 36, Gradle 8.14.3 (wrapper included) |

Without root or the module, the app still launches and shows environment results, the online index and logs; only write features are unavailable.

## Building

After cloning, run from the repository root:

```bash
./gradlew :app:assembleDebug      # Windows: .\gradlew.bat :app:assembleDebug
```

Output lands at `app/build/outputs/apk/debug/app-debug.apk`. Release build:

```bash
./gradlew :app:assembleRelease
```

> **Signing note**: the current `release` build reuses the debug keystore for easy direct installation. Before distributing, switch to your own signing config — **never commit a keystore or signing credentials to the repository**.

### Dependency version constraints

This project pins `mochi-compose:0.2.0` / `mochi-icons:0.2.0`, which depend on the Compose 1.10 and Kotlin 2.3 lines. Do not upgrade Compose alone: moving to 1.12 requires AGP 9.1 and compileSdk 37. Current combination:

- AGP 8.13.2 · Kotlin 2.3.21 · Gradle 8.14.3
- Compose 1.10.6 · compileSdk / targetSdk 36 · minSdk 29
- `android.overridePathCheck=true` in `gradle.properties` exists for working directories containing non-ASCII characters — keep it.

## How the multi-language layer works

UI strings do not use Android string resources. Instead they live in a custom translation layer under `app/src/main/java/com/minosuko/kitsunebox/i18n/`: the Chinese source text is the translation key, and `tr("中文")` returns the translated string for the active language from a table, with `{0}` / `{1}` placeholders. There are five tables (English / Traditional Chinese / Vietnamese / Spanish + the key itself as Simplified Chinese); switching languages recomposes the UI instantly with no restart. System resources (`app_name`, the accessibility service description) live in `values`, `values-zh`, `values-zh-rTW`, `values-vi`, `values-es`. To add a string, write the Chinese text first, then add one entry to each language table.

## Directory structure

```
app/src/main/java/com/minosuko/kitsunebox/
├── core/        # Root check, shell, module scan/load/update, module catalog, dex2oat, keybox, backup, attestation
├── data/        # HTTP, settings, online index sources, data models, install preview models
├── i18n/        # in-app translation layer (EnStrings / ZhTwStrings / ViStrings / EsStrings)
├── ui/          # Compose screens (home, environment, module, updates, catalog, downloads, dex2oat, keys, preview, backup, attestation, target, diagnostics, settings, about)

modules/index.json  # remote index for the module catalog (also bundled into the APK as fallback)
├── AppViewModel.kt
├── MainActivity.kt / KitsuneBoxApp.kt
└── KitsuneBoxApplication.kt
```

## Key attestation

The device is asked for **its own** attestation key: an EC P-256 key is generated in `AndroidKeyStore` with the current time string as the `attestationChallenge` (matching the reference implementation), preferring StrongBox. Once the chain is retrieved it is parsed the way the reference implementation does:

1. The chain is reversed to "root → leaf", each level signature-verified, with a self-signature check on the root;
2. Validity and CA constraints are checked per certificate (intermediates must be CAs, the leaf must not be a CA);
3. The root public key is compared against known trust anchors: **Google hardware attestation root**, **Google remote key provisioning (RKP) root**, AOSP software roots (EC / RSA), the three Samsung Knox SAK roots, and finally the OEM roots from the system resource `android:array/vendor_required_attestation_certificates`;
4. The leaf's KeyDescription is parsed: `attestationChallenge` is compared with the string written this run; `RootOfTrust` yields `verifiedBootState` / `deviceLocked` / `verifiedBootKey` / `verifiedBootHash`, and the AuthorizationList tag order is checked for rewriting (disordered tags count as tampering);
5. The leaf's serial number (decimal) is compared against a local cache of **Google's official revocation list** at `https://android.googleapis.com/attestation/status`:
   - **Cache first**: with a cache present the verdict is immediate; checks never slow down for networking;
   - **24-hour expiry**: Google's response header is `max-age=86400`; once stale the attestation page suggests "fetch the latest revocation list";
   - **First run** (no cache) fetches it once during the check; on failure the revocation state shows "Unverified" rather than pretending to pass;
   - Both Settings and the attestation page offer "Fetch latest revocation list", with a warning that some networks may need a VPN; the existing cache is kept on failure and the fetch can be cancelled via ×.

The page structure matches the reference implementation: root certificate grade on top (e.g. "Google remote key provisioning"), then bootloader state (Locked / Unlocked / trust root set by end user / Unknown), then the certificate chain, TEE, build fingerprint, trust root and challenge. The home-card badge additionally shows **Valid / Invalid / Unverified**: only "Google hardware or RKP root + valid chain + challenge match + not revoked + key generated in TEE / StrongBox" counts as valid; when revocation status is unavailable the badge shows "Unverified", never "Valid".

The whole page **reads no keybox.xml and needs no root**; certificates are never uploaded, and only the revocation list fetch uses the network (cached locally). Timing: only on **cold start** (`viewModel.start()`) or when the user taps "Check / Re-check"; backgrounding and returning does not re-check, and neither does root state.

> Reference implementation: [vvb2060/KeyAttestation](https://github.com/vvb2060/KeyAttestation). The verdict logic, certificate parsing and UI are implemented from scratch; only its public root keys are bundled. The revocation list is no longer packaged with the APK — it is fetched online and cached.

## Module update check

Scans each module's `module.prop` for `updateJson` (the Magisk module update convention) and infers the GitHub repository from that URL or `zipUrl`, comparing against the latest Release tag and zip assets. Either source being reachable is enough to download; an update is only flagged when `versionCode` increases or the version string changes.

- **Never automatic**: entering the page checks nothing — you must tap "Check for updates". During the check, the found module names appear immediately; only the version text uses the library's `MochiListRow` value slot (`ListBlurText`) for blur replacement; titles, status labels, buttons and progress stay visible at all times. Results replace everything in one pass.
- **Sorting**: modules with updates first, modules without `updateJson` sink to the bottom; rows show only current/new versions and a compact status label, no changelogs.
- **Inline, cancellable progress**: the progress ring/bar lives in the module's own row — no separate "Downloading" section; tap "Cancel download" to cancel the coroutine and disconnect (a blocked `read` returns immediately), with no half-written file, no network-failure log, and no false "download failed". Once done, the "Download update" button becomes "Open / Delete".
- Downloaded zips live in the app-private `filesDir/module-updates/`, never `/data/adb`, no extra permissions. "Open" hands the zip to external apps via `FileProvider` with a `content://` temporary grant.
- Temp files can be listed, deleted individually, or cleared at once; deletes and clears both confirm twice. **This app does not flash modules** — install them yourself in your module manager.

> This feature is "check + download + manage packages": it does not touch system partitions, does not call the module manager, and cannot guarantee third-party `updateJson` availability or authenticity.

## Module catalog

Opens on the category page showing index source and load progress; tapping a category pushes an iOS-style side transition to the module list (compact rows, download button at the right).

**Bundled index, manual refresh**: the APK ships a ready-to-use index (`modules/index.json`), available offline with no automatic networking; versions come from GitHub (silent failure shows "unavailable" rather than a network error). Tapping "Re-check all versions" manually refreshes the index + versions. The index lives at `modules/index.json` in the repo (the remote URL points at this repository too) — edit it to change content, no new release needed. Entry format:

```json
{ "id": "magisk", "name": "Magisk", "category": "root",
  "repo": "topjohnwu/Magisk", "description": "Classic systemless root and module manager" }
```

Versions come from the GitHub `releases` list, taking the latest **stable** release (falling back to pre-releases only if none exist), cached 6 hours to reduce API rate limiting; assets prefer the largest `.apk` (debug-named artifacts excluded), otherwise the largest `.zip`. Downloads are saved to `files/module-downloads/` and opened via FileProvider with `content://` grants to the system installer or a file viewer.

## dex2oat compilation

Compiles app-by-app via `cmd package compile -m quicken|speed-profile|speed -f <pkg>` (**without `--user`**: AOSP's `cmd package compile` does not support that flag — passing it fails every app with `unknown option`, so it was removed). Scope (user apps / all apps), mode (quicken / speed-profile / speed) and threads (system / 2 / 4 / 8 / all) are chosen with the library's segmented controls; the start button sits at the top with a summary of current settings. Scope, mode and thread choices persist and are restored on the next visit. Thread count takes effect via a temporary `setprop dalvik.vm.dex2oat-threads <n>`, restored afterwards (some ROMs ignore the property). The task queue, completed and failed packages are written to `files/dexopt/job.json`, so interruptions resume from the remaining apps (progress only counts this run's packages — "completed" can never exceed "to compile"), and failures are expanded with per-app reasons when done.

Each finished run writes a **compile report** (time, scope, mode, threads, success / failure counts, last 50 kept) viewable at the bottom of the compile page; while compiling or with an unfinished task, the home screen shows a progress card that opens the compile page.

During compilation a foreground service holds the progress notification (raised on start, re-created for second/continued runs). The notification is **purely standard** (title + text + progress bar): vendor extras like Xiaomi's `miui.focus.param` or OPPO's `com.oplus.notification.fluid.*` are deliberately omitted — hand-writing these fields easily references unregistered icons/actions and repeatedly crashes Xiaomi SystemUI (a pit this project hit). For Dynamic Island effects, install [1812z/HyperIsland](https://github.com/1812z/HyperIsland) (an LSPosed module) which converts standard notifications into island/focus notifications without app cooperation. Accessibility keep-alive is first enabled manually; if the system later disables it and root is available, the app re-enables it by writing `Settings.Secure` back. Settings also links to notification permission, battery-optimization whitelisting and the accessibility service.

## Known limitations and risks

- **Module catalog depends on the GitHub API**: 60 requests/hour unauthenticated; the first refresh queries every entry. Results are cached 6 hours; when rate-limited the page says to retry later.
- **dex2oat requires root**: both `cmd package compile` and `setprop` need root; whether thread control works depends on the ROM, and failures are recorded per-app in the task.
- **Key attestation depends on vendor support**: the device needs a working TEE / StrongBox and a Google attestation root; emulators, some devices without GMS certification, or certain ROMs only yield "unknown root / AOSP software root", and the home badge shows "Invalid" with the reason.
- **Revocation checks depend on the cache**: the first check after install fetches Google's list once (some networks may need a VPN); afterwards the cache is used for 24 hours. Past 24 hours an update is suggested but viewing verdicts is never blocked — you may just miss newly revoked keys. With no cache and no network, the badge shows "Unverified".
- **Boot state does not affect valid/invalid**: an unlocked bootloader can still produce a trusted chain; the details page flags it separately under "Bootloader".
- **Module load state is static evidence**: this app does not read the memory of running processes and cannot prove a module is injected right now; "Loaded" only means the module directory, marker files and keybox are consistent with no pending update.
- **Backups and rollback cannot cover every failure**: power loss, filesystem errors, or concurrent writes by third-party modules during the write can still corrupt configuration — keep your own offline backups.
- **Third-party index and update sources are not managed by this project**: the two third-party sites, module `updateJson` files and GitHub Releases may change their content, ratings and download URLs at any time; on failure only the reason is shown, never a guessed update.
- **"Open" depends on third-party apps on the device**: failure is reported when no app can handle a zip; this app bundles no file viewer and does not install modules.

## Disclaimer

- This project is provided for **technical learning and personal device research** only, "as is", without warranty of any kind, express or implied.
- The bundled online index points to **third-party sites** such as `evoker.qzz.io` and `keybox.kowx712.cc`. This project is not affiliated with them and does not host, generate, store, or distribute any `keybox.xml`, certificates, or private keys, nor make any guarantee about the authenticity, legality, origin, availability, or timeliness of their content. Users judge and bear full responsibility for legality and consequences.
- Keybox files typically involve third-party key material and terms of use. Use them only on devices and for purposes you are **legally authorized** for; do not use them to bypass others' security mechanisms, violate terms of service, commit fraud, or break any applicable laws or third-party rights.
- Root operations and modifying files under `/data/adb` can brick the device, lose data, void warranty, or introduce security risks. Back up fully first; the automated backup and rollback in the replacement flow cannot cover every failure.
- The authors and contributors are not liable for any direct or indirect loss arising from using or being unable to use this software. See [LICENSE](LICENSE) items 7 and 8.
- This project is not officially affiliated with Magisk, KernelSU, APatch, Tricky Store, Google, or any third-party site mentioned.

## Acknowledgements

- [p90rushb666/RootToolbox](https://github.com/p90rushb666/RootToolbox) — **the upstream of this project**; KitsuneBox is a rebrand and extension of RootToolbox.
- [mochi-compose](https://github.com/feice11/mochi-compose) / `mochi-icons` — the iOS-style Compose theme and component library.
- [vvb2060/KeyAttestation](https://github.com/vvb2060/KeyAttestation) — reference implementation for key attestation and the source of Google attestation roots / revocation list data.
- [google/android-key-attestation](https://github.com/google/android-key-attestation) — Google's official key attestation sample (Apache-2.0); the bundled attestation roots come from it.
- [PerformanC/ReZygisk](https://github.com/PerformanC/ReZygisk), [Hybrid-Mount/meta-hybrid_mount](https://github.com/Hybrid-Mount/meta-hybrid_mount) — excellent open-source modules listed in the catalog.
- Android Jetpack Compose, Kotlin, and all upstream open-source dependencies.

## Contributing

Issues and pull requests are welcome. Before submitting, make sure not to introduce any keys, certificates, account credentials, or local absolute paths. When adding a new language, please update the tables under `i18n/` as well.

## License

[Apache License 2.0](LICENSE) · Based on [RootToolbox](https://github.com/p90rushb666/RootToolbox)
