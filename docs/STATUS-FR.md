# Status kebutuhan

Diperiksa 26 Desember 2026 pada emulator Android 17 (API 37, x86_64).
**Diuji** = dijalankan di emulator atau oleh tes otomatis. **Dibuat** = ada di kode, belum dijalankan. **Sebagian** = ada bagian kebutuhan produk yang tidak terpenuhi.

| FR | Status | Catatan |
| --- | --- | --- |
| 01 Home | Diuji | Feed, memuat, offline; urutannya mengikuti riwayat tontonan dan pencarian |
| 02 Search | Diuji | Bar cari di bawah, di atas keyboard; pembatalan permintaan lama dicakup unit test |
| 03 Detail dan channel | Diuji | Banner memakai rasio banner YouTube |
| 04 Playback | Diuji | Pemutaran YouTube 0.3.0-alpha dicoba pemilik di ponsel nyata dan berhasil. Di jaringan emulator, YouTube menolak semua video yang dicoba, jadi tampilan memuat dan saran akhir video di sana diuji dengan klip lokal. Beralih ke decoder software bila decoder perangkat gagal |
| 05 Kualitas adaptif | Diuji | Aturan batas lewat unit test; perpindahan jaringan belum |
| 06 Layar penuh, mini-player | Diuji | |
| 07 Kecepatan, subtitle | Dibuat | |
| 08 Riwayat, resume | Diuji | |
| 09 Playlist | Diuji | Urut ulang lewat tes database, bukan gestur |
| 10 Bagikan, deep link | Diuji | Tautan tiruan ditolak; tombol bagikan belum ditekan |
| 11 Tema, pengaturan | Diuji | Reset dan hapus cache belum ditekan |
| 12 Following | Diuji | |
| 13 Media lokal | Dibuat | Pemilih file belum dicoba |
| 14 Latar belakang, Music Mode | Diuji | Music Mode belum dicoba |
| 15 PiP | Diuji | |
| 16 Akun tersinkron | **Tidak ada** | Tidak ada login YouTube |
| 17 Komentar | Sebagian | Baca dan balasan; menulis lewat halaman resmi |
| 18 Antrean | Dibuat | |
| 19 Offline berizin | **Tidak ada** | Video YouTube tidak bisa diunduh; berkas unduhan lama masih bisa diputar |
| 20 Multi-provider | Dihapus | YouTube satu-satunya sumber, atas permintaan pemilik |
| 21 Shorts, Live | Sebagian | Shorts diuji dengan YouTube; dua siaran live yang dicoba ditolak YouTube di pemutar Viewra, satu lalu diputar di pemutar resmi; live chat belum ada |
| 22 Interaksi | Sebagian | Suka, ikuti, blokir disimpan lokal; laporan membuka halaman resmi |
| 23 Kontrol lanjutan | Dibuat | |
| 24 Kualitas lanjutan | Dibuat | 4K/HDR/60 fps butuh perangkat yang mendukung |
| 25 Autoplay, preview | Sebagian diuji | Hitung mundur 5 detik, pindah otomatis, dan Batal diuji di emulator dengan klip lokal; default nyala. Preview belum dicoba; default mati |
| 26 Notifikasi, akses cepat | Sebagian | Notifikasi pemutaran diuji; notifikasi video baru belum |
| 27 Browser | Diuji | |
| 28 Bantuan, privasi | Sebagian | Formulir masukan belum ada; perlu alamat tujuan |
| 29 Diagnostik | Dibuat | Default mati, hanya di perangkat; isi log dicakup unit test |
| 30 Rekomendasi personal | Sebagian | Beranda, tab Channel, dan "Mungkin Anda suka" mengikuti riwayat; dihitung di perangkat dan bisa dimatikan; aturannya dicakup unit test |
| Pembaruan aplikasi | Sebagian diuji | Cek GitHub, unduh, checksum, dan penolakan file yang salah tanda tangan diuji. Penyerahan ke pemasang Android diuji sampai permintaan izin; pemasangan akhirnya belum. Versi 0.3.0 dan 0.4.0 menolak pembaruan yang sah di Android 10 dan 13; diperbaiki di 0.4.1, belum dicoba di kedua versi itu |

Sengaja tidak dibuat (marketplace, iklan, game, hadiah, promosi): tidak ada layar, layanan, atau dependensinya.

## Angka performa

Selain ukuran APK dan waktu Beranda, angka di bawah berasal dari versi sebelum YouTube menjadi satu-satunya sumber. Angka emulator hanya petunjuk; targetnya diukur pada perangkat Helio P35 fisik.

| Ukuran | Hasil emulator | Target |
| --- | --- | --- |
| APK teroptimasi | 6,4 MB | ≤ 20 MiB |
| Beranda terisi, setelah aplikasi dibuka | 8–10 dtk di emulator yang sedang lambat, 0.3.0-alpha | belum ditetapkan |
| Cold start, 12 kali | 0,7–1,7 dtk (tampilan pertama) | p90 ≤ 2,0 dtk |
| Memori setelah menggulir | 62 MiB PSS | p95 ≤ 150 MiB |
| Frame tersendat saat menggulir | 12% | ≤ 5%, **belum tercapai di emulator** |

Belum diukur: memori pemutaran 30 menit, frame terbuang, baterai, sesi 60 menit, TalkBack, ukuran huruf 200%, tablet, dan Android 10–16.

## Tes

39 unit test dan 11 tes instrumentasi lolos. Lint: 0 error, 20 peringatan.
