# PRD — FocusGuard Browser (Anti-Detection WebView Shell)

**Versi:** 1.0 · **Status:** Draft · **Target rilis:** MVP
**Platform:** Android (output `.apk`) · **Repo:** `focusguard-browser`

---

## 1. Ringkasan

Aplikasi Android ringan berbasis WebView yang memuat halaman web (ujian/simulasi), lalu menyuntikkan skrip untuk memalsukan sinyal deteksi fokus dan visibilitas (`document.hidden`, `document.visibilityState`, `document.hasFocus()`, event `blur`/`visibilitychange`), sehingga halaman menganggap pengguna selalu aktif di jendela aplikasi.

**Catatan etika:** PRD ini ditujukan untuk riset keamanan web, pengujian simulasi anti-contek, dan pembelajaran. Tidak dirancang untuk menembus platform ujian resmi, dan **tidak akan efektif** terhadap lockdown browser native (Safe Exam Browser, Respondus LockDown Browser).

---

## 2. Tujuan & Non-Tujuan

### Tujuan
- Memuat URL halaman web apa pun di WebView dengan spoofing aktif.
- Memblokir/memalsukan Page Visibility API dan event fokus.
- Memberi kontrol pengguna (toggle per-situs, indikator status).
- Build otomatis via GitHub Actions → artifact `.apk`.

### Non-Tujuan
- Bukan pengganti Chrome (tanpa tab, sinkronisasi, ekstensi).
- Tidak menembus deteksi native/OS-level.
- Tidak menyimpan kredensial atau melakukan MITM pada HTTPS.

---

## 3. Persona & Use Case

| Persona | Use Case |
|---|---|
| Peneliti/QA | Menguji ketahanan skrip anti-contek miliknya sendiri |
| Pelajar (simulasi) | Mempelajari mekanisme deteksi di lingkungan latihan |
| Developer | Uji coba halaman yang bergantung pada `visibilitychange` |

---

## 4. Functional Requirements

### FR-1 Manajemen Sesi
- Input URL + tombol Go, history back/forward, reload.
- Simpan daftar URL terakhir (Room/DataStore).
- Toggle "Spoofing ON/OFF" per origin (persisten).

### FR-2 Spoofing Engine (inti)
Disuntikkan via `WebViewCompat.addDocumentStartJavaScript()` (AndroidX WebKit) agar berjalan sebelum skrip halaman dieksekusi, dengan fallback `WebViewClient.onPageStarted` + `evaluateJavascript`.

| Target | Perilaku saat Spoofing ON |
|---|---|
| `document.hidden` | selalu `false` |
| `document.visibilityState` | selalu `'visible'` |
| `document.hasFocus()` | selalu `true` |
| event `blur`, `visibilitychange`, `pagehide` | di-`stopImmediatePropagation()` + `preventDefault()` |
| `window.onblur` / `window.onfocus` | no-op |
| `requestFullscreen()` | di-approve otomatis (stub) |
| `navigator.userAgent` | opsi spoof UA (mis. Chrome Android terbaru) |
| WebRTC / `RTCPeerConnection` | opsional: disable (anti-leak) |

Tambahan: **MutationObserver** untuk memantau pemasangan listener `visibilitychange` setelah injeksi, lalu blokir.

### FR-3 Indikator Status
- Badge di toolbar: `SPOOF: ON` / `OFF` / `PARTIAL` (jika ada API yang gagal di-patch).
- Log ringan (bisa dimatikan) berisi event yang diintersep.

### FR-4 Keamanan & Privasi
- Tanpa analytics, tanpa telemetry.
- HTTPS-only mode (opsional toggle).
- Izin minimal: `INTERNET` saja.
- Tidak menyimpan cookie di luar `CookieManager` default.

### FR-5 Distribusi
- Build `debug` dan `release` (unsigned + signed via keystore rahasia GitHub).
- Artifact `.apk` diunduh dari tab Actions.

---

## 5. Arsitektur Teknis

```
app/
 ├─ ui/            (Compose: toolbar, webview container, settings)
 ├─ web/           (WebViewWrapper, WebViewClientFactory)
 ├─ spoof/         (InjectedScripts.kt, FocusSpoofer, VisibilitySpoofer)
 ├─ data/          (SettingsRepository — DataStore)
 └─ di/            (Hilt)
```

**Stack:**
- Kotlin 2.x, Jetpack Compose, Hilt
- `androidx.webkit:webkit` (WebViewClient modern + `addDocumentStartJavaScript`)
- `kotlinx.serialization` untuk config
- Min SDK 26, target SDK 34

**Kunci implementasi:** gunakan `WebViewCompat.addDocumentStartJavaScript()` agar injeksi berjalan **sebelum** skrip halaman dieksekusi.

---

## 6. Non-Functional Requirements

- APK release ≤ 8 MB.
- Cold start < 1,5 s di perangkat mid-range.
- Injeksi tidak memblokir main thread (< 50 ms).
- Crash-free rate ≥ 99% pada pengujian manual.

---

## 7. GitHub Actions — Build APK

**`.github/workflows/build-apk.yml`**

```yaml
name: Build APK

on:
  push:
    branches: [ main ]
    tags: [ 'v*' ]
  workflow_dispatch:

permissions:
  contents: read

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Setup Android SDK
        uses: android-actions/setup-android@v3

      - name: Cache Gradle
        uses: actions/cache@v4
        with:
          path: |
            ~/.gradle/caches
            ~/.gradle/wrapper
          key: gradle-${{ hashFiles('**/*.gradle*', '**/gradle-wrapper.properties') }}

      - name: Grant execute permission
        run: chmod +x ./gradlew

      - name: Build debug APK
        run: ./gradlew :app:assembleDebug --no-daemon

      - name: Decode keystore (release only)
        if: startsWith(github.ref, 'refs/tags/')
        env:
          KEYSTORE_B64: ${{ secrets.KEYSTORE_B64 }}
        run: echo "$KEYSTORE_B64" | base64 -d > release.keystore

      - name: Build release APK
        if: startsWith(github.ref, 'refs/tags/')
        env:
          KEYSTORE_PASS: ${{ secrets.KEYSTORE_PASS }}
          KEY_ALIAS: ${{ secrets.KEY_ALIAS }}
          KEY_PASS: ${{ secrets.KEY_PASS }}
        run: |
          ./gradlew :app:assembleRelease --no-daemon \
            -Pandroid.injected.signing.store.file=$PWD/release.keystore \
            -Pandroid.injected.signing.store.password=$KEYSTORE_PASS \
            -Pandroid.injected.signing.key.alias=$KEY_ALIAS \
            -Pandroid.injected.signing.key.password=$KEY_PASS

      - name: Upload debug artifact
        uses: actions/upload-artifact@v4
        with:
          name: app-debug-apk
          path: app/build/outputs/apk/debug/*.apk

      - name: Upload release artifact
        if: startsWith(github.ref, 'refs/tags/')
        uses: actions/upload-artifact@v4
        with:
          name: app-release-apk
          path: app/build/outputs/apk/release/*.apk
```

**Secrets yang perlu di-set di repo (Settings → Secrets and variables → Actions):**
`KEYSTORE_B64`, `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASS`.

---

## 8. Struktur Repo

```
focusguard-browser/
├─ .github/workflows/build-apk.yml
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/.../spoof/InjectedScripts.kt
│     └─ java/.../web/WebViewWrapper.kt
├─ gradle/wrapper/...
├─ build.gradle.kts
├─ settings.gradle.kts
├─ gradlew / gradlew.bat
└─ README.md
```

---

## 9. Milestone

| Fase | Deliverable | Estimasi |
|---|---|---|
| M0 | Repo + CI hijau, APK kosong ter-build | 1 hari |
| M1 | WebView + URL bar + injeksi `hasFocus`/`visibilityState` | 3 hari |
| M2 | Toggle per-origin + indikator status + log | 2 hari |
| M3 | Hardening (MutationObserver, WebRTC toggle, UA spoof) | 3 hari |
| M4 | Release signing via tags | 1 hari |

---

## 10. Acceptance Criteria (MVP)

- [ ] Build di GitHub Actions menghasilkan `app-debug.apk` tanpa error.
- [ ] Membuka halaman uji (HTML simulasi anti-contek) → skrip tidak mendeteksi `blur`/`hidden`.
- [ ] Toggle ON/OFF langsung berefek tanpa reload.
- [ ] Tidak ada crash saat pindah app lalu kembali.
- [ ] APK ≤ 8 MB.

---

## 11. Risiko & Keterbatasan

| Risiko | Mitigasi |
|---|---|
| Skrip halaman mendeteksi WebView (UA, fingerprint) | Opsi UA spoof + tuning `WebSettings` |
| Injeksi gagal di API lama | `WebViewCompat` + fallback `evaluateJavascript` |
| Tidak efektif vs SEB/LockDown | Dinyatakan eksplisit di README & UI |
| `hasFocus()` dipatch ulang oleh skrip halaman | MutationObserver + `Object.defineProperty` non-configurable |
| Kualitas WebView bawaan OEM buruk | Min SDK 26, uji di emulator + 2 device nyata |

---

## 12. Catatan Hukum/Etika (wajib di README)

Aplikasi ini untuk **riset dan simulasi**. Menggunakannya untuk menembus ujian resmi berpotensi melanggar aturan akademik dan, di banyak yurisdiksi, peraturan anti-kecurangan. Tidak ada jaminan lolos dari deteksi platform native. Penulis tidak bertanggung jawab atas penyalahgunaan.
