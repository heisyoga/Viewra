<div align="center">

<img width="100%" alt="Arsitektur" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=190&section=header&text=Arsitektur&fontColor=FFFFFF&fontSize=58&fontAlignY=36&desc=Cara%20Viewra%20disusun&descSize=18&descAlignY=60">

**Bahasa Indonesia** · [English](ARCHITECTURE.en.md)

<img alt="Modul 1" src="https://img.shields.io/badge/Modul-1-DC2626?style=flat-square"> <img alt="Pola MVVM" src="https://img.shields.io/badge/Pola-MVVM-7F52FF?style=flat-square&logo=kotlin&logoColor=white"> <img alt="minSdk 29" src="https://img.shields.io/badge/minSdk-29-3DDC84?style=flat-square&logo=android&logoColor=white"> <img alt="targetSdk 37" src="https://img.shields.io/badge/targetSdk-37-3DDC84?style=flat-square&logo=android&logoColor=white">

</div>

<sub>ARTIKEL</sub>

# Arsitektur Viewra

Pahami bagaimana layar, sumber konten, dan satu pemutar bekerja bersama.

## Ikhtisar

Viewra adalah satu modul Gradle dengan tiga lapisan. Layar hanya berbicara dengan lapisan inti, dan setiap sumber konten berada di balik satu antarmuka.

```mermaid
flowchart TB
    subgraph UI["Antarmuka · ui"]
        Home["Beranda, Jelajah, Channel, Koleksi"]
        Player["PlayerSheet, Shorts"]
        Official["OfficialPlayerActivity"]
    end
    subgraph Core["Inti · core"]
        Content["ContentRepository"]
        Library["LibraryRepository"]
        Coord["PlaybackCoordinator"]
        Settings["SettingsRepository"]
    end
    subgraph Edge["Sumber dan sistem"]
        PT["PeerTubeProvider"]
        YT["YouTubeProvider"]
        Service["PlaybackService · ExoPlayer"]
        DB[("Room")]
        Store[("DataStore")]
    end
    Home --> Content
    Home --> Library
    Player --> Coord
    Home -- "tautan YouTube" --> Official
    Content --> PT
    Content --> YT
    Content --> Library
    Coord --> Content
    Coord --> Library
    Coord --> Service
    Library --> DB
    Settings --> Store
```

| Paket | Tanggung jawab |
| --- | --- |
| `core/provider` | Antarmuka `ContentProvider`, dan penerapan PeerTube serta YouTube |
| `core/playback` | Satu sesi pemutar, aturan kualitas, dan unduhan |
| `core/data` | Room, DataStore, kunci terenkripsi, dan log crash lokal |
| `core/net` | HTTP, klasifikasi galat, dan validasi tautan |
| `ui` | Fragment, ViewModel, dan komponen tampilan |

`AppContainer` di `ViewraApp.kt` membuat semua objek ini. Tidak ada kerangka dependency injection.

## Topik

### Memutar video

Hanya ada satu ExoPlayer, di dalam `PlaybackService`. Mini-player, layar penuh, gambar-dalam-gambar, dan notifikasi memakai sesi yang sama, sehingga posisi tidak hilang saat berpindah.

```mermaid
sequenceDiagram
    actor U as Pengguna
    participant P as PlayerSheet
    participant C as PlaybackCoordinator
    participant S as Sumber konten
    participant X as PlaybackService
    U->>P: Ketuk video
    P->>C: play(item)
    C->>S: details(id)
    S-->>C: PlaybackDescriptor.Native
    C->>X: Item dan posisi terakhir
    X-->>P: Gambar dan status
    opt Decoder perangkat gagal
        X->>X: Ulangi dengan decoder software
    end
```

`PlaybackDescriptor` menentukan jalurnya:

| Nilai | Hasil |
| --- | --- |
| `Native` | Diputar oleh ExoPlayer melalui HLS atau MP4 |
| `OfficialPlayer` | Dibuka di pemutar resmi YouTube |
| `OfficialLink` | Dibuka di halaman resmi |
| `Unavailable` | Menampilkan alasan: privat, sedang diproses, atau dihapus |

### Memilih kualitas

`QualityPolicy` berisi aturan murni tanpa dependensi Android, sehingga mudah diuji. Pilihan manual mengalahkan profil, dan batas data seluler hanya bisa menurunkan kualitas.

| Profil | Batas | Cache | Buffer |
| --- | --- | --- | --- |
| Hemat | 480p | 64 MB | 10–20 detik |
| Seimbang (bawaan) | 720p | 128 MB | 15–30 detik |
| Kualitas | 1080p | 256 MB | 20–40 detik |

### Memuat daftar

Semua daftar memakai `Pager`. Permintaan baru membatalkan yang lama, sehingga hasil lama tidak menimpa hasil baru. Galat mempertahankan isi yang sudah dimuat.

Saat sumber diganti, layar menunggu `sourceChanges`. Aliran ini baru memancarkan nilai setelah permintaan berikutnya pasti memakai server baru.

### Menyimpan data

Room menyimpan metadata, riwayat, playlist, ikuti, suka, blokir, dan unduhan. Metadata YouTube yang lebih tua dari 30 hari dihapus.

```mermaid
erDiagram
    CONTENT ||--o| HISTORY : diputar
    CONTENT ||--o| REACTION : disukai
    CONTENT ||--o| OFFLINE : diunduh
    PLAYLIST ||--o{ PLAYLIST_ITEM : berisi
    CONTENT ||--o{ PLAYLIST_ITEM : dirujuk
```

### Menjaga keamanan

| Perlindungan | Cara |
| --- | --- |
| Jaringan | HTTPS saja, dengan sertifikat sistem saja |
| Tautan masuk | Host, port, dan ID diperiksa sebelum dipakai; alamat IP dan jaringan lokal ditolak |
| Kunci API | AES-GCM dengan Android Keystore; dikirim di header, bukan URL |
| Sesi media | Hanya Viewra dan pengendali sistem tepercaya yang boleh terhubung |
| Cadangan | Dimatikan, agar riwayat tidak keluar dari perangkat |

### Membangun dan merilis

```mermaid
flowchart LR
    PR["Push atau PR"] --> CI["Unit test, lint, APK debug"]
    Tag["Tag v*"] --> Match["Cocokkan versi"] --> Test["Unit test, lint"] --> Sign["APK bertanda tangan"] --> Verify["Verifikasi dan SHA-256"] --> Rel["GitHub Releases"]
```

Untuk merilis versi baru:

1. Naikkan `versionCode` dan `versionName` di `app/build.gradle.kts`, lalu commit ke `main`.
2. Push tag yang sama dengan `versionName`, misalnya `v0.2.0`. Tag berisi tanda hubung, seperti `v0.2.0-beta`, menjadi pra-rilis.

Kunci tanda tangan hanya ada di GitHub Secrets (`VIEWRA_KEYSTORE_BASE64`, `VIEWRA_KEYSTORE_PASSWORD`) dan di komputer pemilik. Tes instrumentasi memerlukan emulator dan dijalankan secara lokal:

```bash
./gradlew :app:connectedDebugAndroidTest
```

### Keputusan desain

| Keputusan | Alasan |
| --- | --- |
| YouTube hanya lewat pemutar resmi | Mengikuti aturan YouTube; tidak ada scraping atau pemblokiran iklan |
| Suka dan ikuti disimpan lokal | Tidak perlu meminta kata sandi akun PeerTube |
| XML View, bukan Compose | Ditujukan untuk ponsel kelas bawah |
| Satu modul | Cukup untuk ukuran kode saat ini |

## Lihat Juga

- [README](README.md)
- [Status fitur](docs/STATUS-FR.md)
- [Skema database](app/schemas)

<img width="100%" alt="" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=90&section=footer">
