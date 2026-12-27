# KDroid

Editor teks Android untuk bahasa K (klang-1.2).

- APK: halaman Releases, file `KDroid.apk`
- Di aplikasi: tekan **Transpiler** (unduh/perbarui), lalu **Run**
- Transpiler: `transpiler/transpiler.js`

## Aturan bahasa
- Baris pertama `using screenio`; variabel butuh `using variable`
- Komentar pakai `#`
- Fungsi: `fn banner() { ... }`, dipanggil `banner();` (belum ada parameter)
- Output `textout!("...") nl;`, input `ichar(nama);`
- Berhenti di error pertama
