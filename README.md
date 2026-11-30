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
- **Multi-tab browsing** with a tab strip, per-tab title/loading state, up to 8
  tabs, and session restore (open tabs and the active tab come back after the
  app restarts).
- **Persistent login sessions**: cookies, `localStorage`, and form data stay in
  the WebView. A "Hapus data login & data situs" action clears them on demand.
- **Google login fallback**: Google blocks OAuth inside embedded WebViews
  (`disallowed_useragent`). FocusGuard detects `accounts.google.com`, explains
  the restriction, and offers to open the page in Chrome Custom Tabs instead of
  trying to disguise the WebView.
- `target="_blank"` links and `window.open()` open in a new FocusGuard tab.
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

- Not a full Chrome replacement (no sync, extensions, or password manager).
- Does not defeat native/OS-level proctoring or lockdown browsers.
- Does not store account passwords or perform HTTPS MITM.
- Cannot complete Google OAuth inside the WebView: Google blocks it by design.
  Custom Tabs opens the login in a real browser, but the resulting Google
  session is **not** transferred back into FocusGuard's WebView. Sites that
  require Google SSO may still reject the embedded session.

## Project layout

```
app/src/main/java/com/focusguard/browser/
├─ ui/       Compose screen, tab strip, toolbar, settings sheet, ViewModel
├─ web/      TabManager, WebViewWrapper, WebViewClient, URL helpers
├─ spoof/    InjectedScripts.kt, SpoofConfig, SpoofStatus
├─ data/     DataStore-backed settings/history/session repository
└─ di/       Hilt DataStore module
```

## Build locally

Requirements: JDK 17 and Android SDK 34.

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/` and named after the
version, for example `FocusGuard-1.1.0-debug.apk`. Release builds use
`FocusGuard-1.1.0-release.apk`.

## Build with GitHub Actions

Push to `main` or run the workflow manually:

1. Open the **Actions** tab.
2. Select **Build APK** → **Run workflow**.
3. Download `app-debug-apk` from the run summary.

Release builds run on tags such as `v1.1.0`. Add these repository secrets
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
git tag v1.1.0
git push origin v1.1.0
```

## Manual test page

Open `docs/test-page.html` in a browser or serve it locally and load it in
FocusGuard. It displays the current `hidden`, `visibilityState`, `hasFocus`,
and counts `blur`/`visibilitychange` events so you can compare normal Chrome
with FocusGuard.

## Limitations

- Background tabs are detached from the view hierarchy and paused to save
  memory/CPU. Audio or video in a background tab may pause until you return to
  it.
- Google OAuth cannot complete inside the WebView. The Custom Tabs fallback
  opens the real browser, but that browser session is separate from FocusGuard,
  so the site may still ask you to sign in again.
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
