# Lab

Eksperimen manual untuk FocusGuard.

- `docs/test-page.html` — halaman simulasi deteksi fokus/visibilitas.
- Buka halaman itu di Chrome dan di FocusGuard, lalu bandingkan angka
  `hidden`, `visibilityState`, `hasFocus`, dan hitungan event.
- Untuk memicu `blur` di Chrome: pindah tab/aplikasi. Di FocusGuard dengan
  spoofing ON, hitungan event harus tetap 0 dan `hidden` tetap `false`.
