<div align="center">

<img width="100%" alt="Viewra" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=190&section=header&text=Viewra&fontColor=FFFFFF&fontSize=58&fontAlignY=36&desc=Video%20dan%20musik%2C%20tanpa%20iklan%20dan%20tanpa%20pelacak&descSize=18&descAlignY=60">

**Bahasa Indonesia** · [English](README.en.md)

<a href="https://github.com/heisyoga/Viewra/releases"><img alt="Rilis" src="https://img.shields.io/github/v/release/heisyoga/Viewra?include_prereleases&style=flat-square&label=Rilis&color=DC2626"></a>
<a href="https://github.com/heisyoga/Viewra/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/heisyoga/Viewra/ci.yml?branch=main&style=flat-square&logo=githubactions&logoColor=white&label=CI"></a>
<img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white">
<img alt="Kotlin 2.5" src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?style=flat-square&logo=kotlin&logoColor=white">

<img alt="Tonton. Dengarkan. Simpan.; Tanpa iklan, tanpa akun wajib; Ringan untuk Android 10 ke atas" src="https://readme-typing-svg.demolab.com?font=Inter&weight=600&size=20&duration=3200&pause=900&color=DC2626&center=true&vCenter=true&width=620&height=40&lines=Tonton.%20Dengarkan.%20Simpan.;Tanpa%20iklan%2C%20tanpa%20akun%20wajib;Ringan%20untuk%20Android%2010%20ke%20atas">

</div>

<sub>APLIKASI ANDROID</sub>

# Viewra

Pemutar video dan musik yang ringan untuk Android, untuk konten online dan file di ponsel Anda.

**Ketersediaan** Android 10+ · Versi 0.4.1-alpha · Bahasa Indonesia, Inggris

![Tiga layar Viewra: channel, beranda, dan pemutar](docs/images/hero.jpg)

## Ikhtisar

Viewra menampilkan video tanpa login atau kunci API, lalu memutarnya dengan pemutar native. Beranda dan saran channel mengikuti yang sering Anda tonton dan cari. Suka, ikuti, riwayat, dan playlist disimpan di perangkat Anda. Viewra tidak menambahkan iklan, ID iklan, atau analitik.

> [!IMPORTANT]
> Ini versi alfa. Pemutaran video online sudah dicoba di ponsel nyata; pengujian lainnya baru dilakukan di emulator Android 17. Lihat [status fitur](docs/STATUS-FR.md) sebelum mengandalkannya.

### Tampilan

<table>
<tr>
<td align="center" width="33%"><img src="docs/images/home.webp" alt="Video sesuai minat Anda" width="240"><br><b>Beranda</b><br><sub>Video sesuai minat Anda</sub></td>
<td align="center" width="33%"><img src="docs/images/player.webp" alt="Status memuat dan saran video" width="240"><br><b>Pemutar</b><br><sub>Status memuat dan saran video</sub></td>
<td align="center" width="33%"><img src="docs/images/explore.webp" alt="Bar cari di bawah, dekat jempol" width="240"><br><b>Cari</b><br><sub>Bar cari di bawah, dekat jempol</sub></td>
</tr>
<tr>
<td align="center" width="33%"><img src="docs/images/channels.webp" alt="Temukan dan ikuti channel" width="240"><br><b>Channel</b><br><sub>Temukan dan ikuti channel</sub></td>
<td align="center" width="33%"><img src="docs/images/channel.webp" alt="Video, playlist, dan info" width="240"><br><b>Halaman channel</b><br><sub>Video, playlist, dan info</sub></td>
<td align="center" width="33%"><img src="docs/images/library.webp" alt="Lanjutkan menonton dan playlist" width="240"><br><b>Koleksi</b><br><sub>Lanjutkan menonton dan playlist</sub></td>
</tr>
</table>

## Memulai

### Pasang aplikasi

1. Buka [Releases](https://github.com/heisyoga/Viewra/releases) dan unduh file `Viewra-v….apk`.
2. Buka file itu di ponsel. Jika diminta, izinkan browser atau pengelola file memasang aplikasi.
3. Buka Viewra. Tidak perlu membuat akun.

Mulai versi 0.3.0-alpha, Viewra memeriksa versi baru di GitHub dan memasangnya dari dalam aplikasi. Dari 0.1.0 atau 0.2.0, pasang versi ini secara manual satu kali.

Untuk memastikan unduhan utuh, unduh juga file `.sha256`, lalu jalankan di folder yang sama:

```bash
shasum -a 256 -c Viewra-v*.apk.sha256
```

Untuk memastikan APK dibuat oleh pemilik Viewra, periksa sertifikatnya dengan `apksigner` dari Android SDK:

```bash
apksigner verify --print-certs Viewra-v*.apk
```

Nilai SHA-256 sertifikat harus sama dengan ini:

```text
f288ae4feec2721a85296bc113ffd1d472ebe42c11ba88536a598901ef1a4ef2
```

Jika berbeda, jangan pasang APK itu.

### Bangun dari kode sumber

Anda memerlukan Android SDK 37. Gradle mengunduh JDK yang sesuai secara otomatis.

```bash
git clone https://github.com/heisyoga/Viewra.git
```

```bash
cd Viewra && ./gradlew :app:installDebug
```

## Topik

### Menonton dan mendengarkan

| Topik | Yang bisa dilakukan |
| --- | --- |
| Pemutar | Layar penuh, mini-player, gambar-dalam-gambar, dan putar di latar belakang |
| Kualitas | Profil Hemat, Seimbang, dan Kualitas, dengan batas terpisah untuk data seluler |
| Shorts | Video tegak pendek dalam satu geseran |
| Lanjutkan menonton | Kembali ke posisi terakhir |
| Tonton berikutnya | Saran video muncul menjelang akhir, lalu video berikutnya mulai dalam 5 detik; bisa dibatalkan atau dimatikan |
| Rekomendasi | Disusun di perangkat dari riwayat tontonan dan pencarian; bisa dimatikan |

### Menyimpan

| Topik | Yang bisa dilakukan |
| --- | --- |
| Playlist | Buat, ubah, dan urutkan di perangkat |
| File lokal | Buka video dan audio lewat pemilih file sistem |

### Sumber konten

| Sumber | Cara kerja |
| --- | --- |
| YouTube | Otomatis, tanpa pengaturan. Data diambil lewat [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), bukan API resmi. Jika YouTube menolak, Viewra menawarkan pemutar resminya. |
| File lokal | Dibuka lewat pemilih file sistem. |

### Privasi dan keamanan

- Semua koneksi memakai HTTPS.
- Permintaan video dikirim langsung ke YouTube, jadi YouTube tetap melihat alamat IP Anda.
- Rekomendasi dihitung di perangkat. Untuk mengisinya, Viewra mencari channel dan kata yang sering Anda pakai di sumber itu. Matikan **Rekomendasi personal** untuk menghentikannya.
- Viewra menghubungi GitHub untuk memeriksa versi baru. File pembaruan hanya dipasang jika checksum dan tanda tangannya cocok.
- Viewra tidak meminta akses ke seluruh penyimpanan, lokasi, kontak, atau overlay layar.
- Log crash mati secara bawaan. Jika dinyalakan, log tetap di perangkat.

### Batasan saat ini

- Belum ada login akun. Untuk menulis komentar, Viewra membuka halaman resmi video.
- Live chat belum tersedia di Viewra.
- Video online tidak bisa diunduh.
- YouTube kadang menolak permintaan atau mengubah layanannya. Pemutaran bisa gagal sampai Viewra diperbarui.
- Angka performa di ponsel nyata belum diukur.

## Dibuat dengan

<img alt="Kotlin, Android Studio, Gradle, SQLite, GitHub Actions" src="https://skillicons.dev/icons?i=kotlin,androidstudio,gradle,sqlite,githubactions">

<img alt="Media3 1.11.2" src="https://img.shields.io/badge/Media3-1.11.2-4285F4?style=flat-square&logo=android&logoColor=white"> <img alt="Room 2.8.5" src="https://img.shields.io/badge/Room-2.8.5-4285F4?style=flat-square&logo=sqlite&logoColor=white"> <img alt="OkHttp 5.5.1" src="https://img.shields.io/badge/OkHttp-5.5.1-3E4348?style=flat-square&logo=square&logoColor=white"> <img alt="Material 1.14.0" src="https://img.shields.io/badge/Material-1.14.0-757575?style=flat-square&logo=materialdesign&logoColor=white"> <img alt="NewPipeExtractor 0.27.2" src="https://img.shields.io/badge/NewPipeExtractor-0.27.2-CD201F?style=flat-square">

## Lihat Juga

- [Arsitektur](ARCHITECTURE.md): susunan kode, alur pemutaran, dan keputusan desain
- [Status fitur](docs/STATUS-FR.md): yang sudah diuji, sebagian, dan belum ada
- [Laporkan masalah](https://github.com/heisyoga/Viewra/issues)

<a href="https://github.com/heisyoga/Viewra"><img alt="GitHub" src="https://github-readme-stats.vercel.app/api/pin/?username=heisyoga&repo=Viewra&title_color=DC2626&icon_color=DC2626&bg_color=00000000&text_color=8B949E&border_color=30363D"></a>

### Lisensi dan atribusi

Viewra berlisensi [GPL-3.0](LICENSE), sama seperti NewPipeExtractor yang dipakainya. Lisensi pustaka pihak ketiga tersedia di **Pengaturan > Lisensi open source**.

Video, thumbnail, dan logo channel pada gambar tetap milik pembuatnya, termasuk [Blender](https://www.blender.org). Viewra tidak berafiliasi dengan mereka, NewPipe, YouTube, atau Google.

<img width="100%" alt="" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=90&section=footer">
