# FocusGuard Browser

A lightweight Android WebView shell for **web security research, QA, and anti-cheat
simulation**. It injects a document-start script that makes a page believe the
window is focused and visible, so you can test how your own detection logic
behaves when Page Visibility and focus signals are spoofed.

> **Ethics & legal notice — read this first.**
> FocusGuard is for research and simulation only. Using it to bypass official
> exams may violate academic rules and, in many jurisdictions, anti-cheating
> laws. It does **not** defeat native lockdown browsers such as Safe Exam
> Browser or Respondus LockDown Browser, and it cannot hide OS-level signals.
> The authors are not responsible for misuse.

---

## Features

- Load any URL in a WebView with back/forward/reload controls.
- Document-start injection through
  `WebViewCompat.addDocumentStartJavaScript()` (AndroidX WebKit), with an
  `onPageStarted` + `evaluateJavascript` fallback for older WebViews.
- Spoofs:
  - `document.hidden` → `false`
  - `document.visibilityState` → `"visible"`
  - `document.hasFocus()` → `true`
  - legacy `webkitHidden` / `webkitVisibilityState`
  - `blur`, `visibilitychange`, and `pagehide` events are blocked with
    `stopImmediatePropagation()` + `preventDefault()`
  - `window.onblur` / `window.onfocus` handlers are suppressed while active
  - `requestFullscreen()` is stubbed/auto-approved
  - optional User-Agent spoof and WebRTC disable
- Toggle per origin. The toggle takes effect immediately without a reload.
- Status badge: `SPOOF: ON`, `OFF`, or `PARTIAL` (some API failed to patch or
  the fallback injection path is in use).
- Local history, per-origin overrides, and an in-memory event log.
- No analytics, no telemetry, no extra Android permissions beyond `INTERNET`.
- Debug and release APKs built by GitHub Actions.

## Non-goals

- Not a Chrome replacement (no tabs, sync, or extensions).
- Does not defeat native/OS-level proctoring or lockdown browsers.
- Does not store credentials or perform HTTPS MITM.

## Project layout

```
app/src/main/java/com/focusguard/browser/
├─ ui/       Compose screen, toolbar, settings sheet, ViewModel
├─ web/      WebViewWrapper, WebViewClient, URL helpers
├─ spoof/    InjectedScripts.kt, SpoofConfig, SpoofStatus
├─ data/     DataStore-backed settings/history repository
└─ di/       Hilt DataStore module
```

## Build locally

Requirements: JDK 17 and Android SDK 34.

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`.

## Build with GitHub Actions

Push to `main` or run the workflow manually:

1. Open the **Actions** tab.
2. Select **Build APK** → **Run workflow**.
3. Download `app-debug-apk` from the run summary.

Release builds run on tags such as `v1.0.0`. Add these repository secrets
first (Settings → Secrets and variables → Actions):

| Secret | Purpose |
|---|---|
| `KEYSTORE_B64` | Base64-encoded release keystore |
| `KEYSTORE_PASS` | Keystore password |
| `KEY_ALIAS` | Key alias |
| `KEY_PASS` | Key password |

Create the keystore and encode it with:

```bash
keytool -genkeypair -v -keystore release.keystore -alias focusguard \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 release.keystore > keystore.b64
```

Then create a tag:

```bash
git tag v1.0.0
git push origin v1.0.0
```

## Manual test page

Open `docs/test-page.html` in a browser or serve it locally and load it in
FocusGuard. It displays the current `hidden`, `visibilityState`, `hasFocus`,
and counts `blur`/`visibilitychange` events so you can compare normal Chrome
with FocusGuard.

## Limitations

- A page can still fingerprint the WebView (UA client hints, canvas, WebGL,
  missing Chrome APIs, etc.). The optional UA spoof only changes
  `navigator.userAgent` and the HTTP User-Agent header.
- The document-start API requires a modern WebView. On older devices the
  fallback injection may run after some page scripts, hence `PARTIAL`.
- If a page installs a capture listener before ours (rare, since injection is at
  document start), it may observe an event. Native/OS-level focus changes are
  outside the WebView's control.
- The app intentionally allows cleartext HTTP so the HTTPS-only toggle can be
  turned off. Keep HTTPS-only enabled for normal use.

## License

MIT. See `LICENSE`.
