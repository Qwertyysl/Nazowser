# Nazowser

Browser Android yang laju: iklan disekat, muat turun sampai 16 sambungan, DNS sendiri, YouTube tanpa iklan. Android 9 ke atas.

## Apa yang ada

- **Sekat iklan dan penjejak** dengan enjin [adblock-rust](https://github.com/brave/adblock-rust) dan senarai uBlock Origin, EasyList, EasyPrivacy, ABPindo dan HaGeZi Light. Jumlah yang disekat ditunjuk untuk setiap laman dan keseluruhan.
- **YouTube**: iklan dibuang, intro / penaja dilangkau (data [SponsorBlock](https://sponsor.ajay.app)), audio terus main bila browser ditutup dari senarai app.
- **Muat turun** dengan suis Booster (16 sambungan), kelajuan asal + tambahan booster ditunjuk secara langsung, sambung semula sendiri bila rangkaian putus. Bila siap, tempohnya ditunjuk dengan butang Open.
- **DNS** sendiri (DoH, DoT atau biasa) dengan bacaan ms secara langsung; yang paling laju di atas.
- **Penjimat data** (ikon daun, berasingan daripada sekatan iklan): gambar dikecilkan, kualiti video dihadkan. Mampatan semua gambar dan ikon melalui [wsrv.nl](https://wsrv.nl) adalah pilihan dan ditutup sehingga dipersetujui; servis itu nampak alamat gambar dan IP, tanpa cookie atau alamat laman. Laman yang dilog masuk dan rangkaian sendiri tak dihantar.
- **Tab di belakang kekal hidup**: 2 hingga 12 tab disimpan dalam memori ikut RAM telefon.
- **Bahasa**: English secara lalai, Melayu dalam Settings › General and language.
- **Sistem kerja web**: papan nombor untuk medan kuantiti dan harga dengan butang tukar 123 / ABC, kotak yang ditekan bergerak ke tengah skrin (dan laman yang keluar kecil dibesarkan sekali), kod daripada scanner masuk tanpa diubah, teks yang selalu ditaip di satu ruang dicadangkan di situ, borang yang memulangkan fail, cetak atau simpan PDF, popup sebagai tetingkap terapung di atas laman asal, dialog laman ikut rupa app, mesej yang jelas bila pelayan hantar halaman kosong, dan laman yang melayan app lain daripada browser (teks kosong menggantikan dialog) dibuka seperti dalam browser.
- **Barang berganda**: di laman yang menyenaraikan barang, satu tekan menanda semua yang ada lebih dari sekali.
- **Kata laluan** disimpan bersulit dalam app sahaja: tiada akaun, tiada sandaran, dan autofill telefon tak digunakan. App tanya selepas log masuk, satu tekan untuk isi semula, dan senarainya dibuka dengan kunci skrin.
- **Kalkulator** terapung di tepi skrin, dengan formula sendiri seperti `untung = jual - kos`; jawapan boleh diisi terus ke laman.
- **Statistik**: apa dan berapa banyak yang disekat, data gambar dan masa video yang dijimatkan, dengan graf 7, 30 dan 90 hari. Disimpan dalam telefon sahaja.
- **Material 3**: bar alamat di atas atau bawah, senarai tab padat (jalur tab pilihan), seluruh app ikut warna tema (bar lembut, penuh atau ikut laman), dail besar di laman utama.

## Bagaimana ia dibina

| Bahagian | Tempat |
| --- | --- |
| Teras Rust `nazocore`: sekatan, DNS, proxy tempatan, muat turun, gambar, SponsorBlock | `rust/` |
| App Kotlin + Jetpack Compose | `app/src/main/kotlin/` |
| Skrip yang masuk ke laman web | `app/src/main/assets/js/` |
| Alat untuk kemas kini senarai sekatan dan uji skrip | `tools/` |

Laman web dipaparkan oleh **Android System WebView** (Chromium), yang dikemas kini oleh Play Store. Semua kebergantungan padanya ada dalam satu fail, `web/NazoWebView.kt`.

DNS yang dipilih digunakan melalui proxy di dalam telefon. Kalau DNS itu tak dapat dihubungi, laman gagal dibuka; ia tidak bertukar ke DNS sistem secara senyap. Bila DNS sendiri aktif, WebView tidak guna HTTP/3.

## Bina

Perlu: JDK 21, Android SDK 37 dan NDK 30.0.16248370, Rust stabil dengan `cargo-ndk` serta sasaran `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`.

```sh
./gradlew :app:assembleRelease                            # satu APK untuk setiap ABI
./gradlew :app:assembleDebug -Pnazo.abis=arm64-v8a        # satu ABI, lebih cepat
```

Nombor versi ialah tajuk pertama dalam `CHANGELOG.md`; naikkan sebelum bina APK baharu. APK ditandatangani dengan kunci dalam `NAZO_KEYSTORE` (laluan fail), atau kunci debug mesin itu kalau tiada. Telefon hanya terima kemas kini yang ditandatangani dengan kunci yang sama.

## Terbit

Sekali sahaja: simpan kunci (base64) sebagai secret `NAZO_KEYSTORE_BASE64` di Settings, Secrets and variables, Actions.

Setiap versi: naikkan `CHANGELOG.md`, kemudian buat release dengan tag `v<versi>` di GitHub. `.github/workflows/release.yml` membina APK, menyemak kuncinya, dan memasukkannya ke dalam release itu. App mencari versi baharu di situ (Settings, Updates).

## Uji

```sh
cd rust && NAZO_DUMP=/tmp/yt cargo test                   # teras
node tools/test-scripts.mjs /tmp/yt                       # skrip laman, perlu Playwright
tools/update-filters.sh                                   # ambil senarai sekatan terbaru
```

## Lesen dan kredit

GPL-3.0 (lihat `LICENSE`), kerana scriptlet dan senarai uBlock Origin disertakan.

- [uBlock Origin](https://github.com/gorhill/uBlock) dan [uAssets](https://github.com/uBlockOrigin/uAssets), GPL-3.0
- [EasyList dan EasyPrivacy](https://easylist.to), GPL-3.0 / CC BY-SA 3.0
- [ABPindo](https://github.com/ABPindo/indonesianadblockrules), GPL-3.0 / CC BY-SA
- [HaGeZi DNS Blocklists](https://github.com/hagezi/dns-blocklists) (Light), GPL-3.0
- [adblock-rust](https://github.com/brave/adblock-rust), MPL-2.0
- [SponsorBlock](https://github.com/ajayyy/SponsorBlock), data CC BY-NC-SA 4.0
- [Hickory DNS](https://github.com/hickory-dns/hickory-dns), [reqwest](https://github.com/seanmonstar/reqwest), [rustls](https://github.com/rustls/rustls), [Tokio](https://tokio.rs), Apache-2.0 / MIT
- [AndroidX dan Jetpack Compose](https://developer.android.com/jetpack), Apache-2.0
