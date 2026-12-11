# ShimejiFree

Aplikasi maskot layar Android (Shimeji) 100% orisinal, offline, **tanpa iklan**, **tanpa billing**, dan **tanpa proteksi lisensi**.

## Fitur Utama
- **Impor langsung `.shimeji` & `.zip`:** Mendukung file picker dari dalam aplikasi sekaligus membuka langsung file `.shimeji` / `.zip` dari File Manager atau Browser (`ImportShimejiAlias` via `ACTION_VIEW`).
- **Kompatibel Shimeji-ee:** Mendukung struktur sprite `shime1.png`–`shime46.png` (termasuk folder bersarang seperti `img/shime01.png`) dengan validasi ukuran aman & auto-downscale.
- **4 Maskot Orisinal Bawaan:** Aoi (Spirit Cat), Kumo (Cloud Fox), Mame (Matcha Frog), dan Hoshi (Star Ghost).
- **Fisika Interaktif Multi-Maskot:** Hingga 8 maskot sekaligus yang bisa berjalan, berlari, memanjat tepi layar, merayap di atas, diseret, dilempar, diketuk dua kali, saling berinteraksi, atau menggandakan diri.
- **Ramah Android Modern (API 26–36):** `FOREGROUND_SERVICE_SPECIAL_USE`, Keyboard Safe Floor, Ghost Mode (Touch Pass-Through yang mematuhi batas opasitas Android 12+), Quick Settings Tile, dan Auto-Start opsional.

## Cara Mendapatkan APK
Setiap commit ke branch `main` otomatis menjalankan unit test, Android Lint, dan kompilasi APK lewat GitHub Actions. Buka tab **Actions** → workflow **Build ShimejiFree APK** → unduh artifact **ShimejiFree-APK**.
