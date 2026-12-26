<div align="center">

<img width="100%" alt="Architecture" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=190&section=header&text=Architecture&fontColor=FFFFFF&fontSize=58&fontAlignY=36&desc=How%20Viewra%20is%20put%20together&descSize=18&descAlignY=60">

[Bahasa Indonesia](ARCHITECTURE.md) · **English**

<img alt="Modules 1" src="https://img.shields.io/badge/Modules-1-DC2626?style=flat-square"> <img alt="Pattern MVVM" src="https://img.shields.io/badge/Pattern-MVVM-7F52FF?style=flat-square&logo=kotlin&logoColor=white"> <img alt="minSdk 29" src="https://img.shields.io/badge/minSdk-29-3DDC84?style=flat-square&logo=android&logoColor=white"> <img alt="targetSdk 37" src="https://img.shields.io/badge/targetSdk-37-3DDC84?style=flat-square&logo=android&logoColor=white">

</div>

<sub>ARTICLE</sub>

# Viewra Architecture

Understand how the screens, the content sources, and a single player work together.

## Overview

Viewra is one Gradle module with three layers. Screens talk only to the core layer, and the content source sits behind one interface.

```mermaid
flowchart TB
    subgraph UI["Interface · ui"]
        Home["Home, Search, Channels, Library"]
        Player["PlayerSheet, Shorts"]
        Official["OfficialPlayerActivity"]
    end
    subgraph Core["Core · core"]
        Content["ContentRepository"]
        Library["LibraryRepository"]
        Coord["PlaybackCoordinator"]
        Settings["SettingsRepository"]
        Update["Updater"]
    end
    subgraph Edge["Sources and system"]
        YT["YouTubeProvider · NewPipeExtractor"]
        Service["PlaybackService · ExoPlayer"]
        DB[("Room")]
        Store[("DataStore")]
        GH["GitHub Releases"]
    end
    Home --> Content
    Home --> Library
    Player --> Coord
    Player -- "if the source refuses" --> Official
    Content --> YT
    Content --> Library
    Coord --> Content
    Coord --> Library
    Coord --> Service
    Library --> DB
    Settings --> Store
    Update --> GH
```

| Package | Responsibility |
| --- | --- |
| `core/provider` | The `ContentProvider` interface and the content source’s implementation |
| `core/playback` | One player session, quality rules, and earlier downloaded files |
| `core/data` | Room, DataStore, and the local crash log |
| `core/update` | Checks for, downloads, and installs new versions |
| `core/net` | Link validation |
| `ui` | Fragments, view models, and visual components |

`AppContainer` in `ViewraApp.kt` creates all of these objects. There is no dependency injection framework.

## Topics

### Playing a video

There is only one ExoPlayer, inside `PlaybackService`. The mini player, full screen, picture in picture, and the notification share that session, so the position is kept when you move between them.

```mermaid
sequenceDiagram
    actor U as User
    participant P as PlayerSheet
    participant C as PlaybackCoordinator
    participant S as Content source
    participant X as PlaybackService
    U->>P: Tap a video
    P->>C: play(item)
    C->>S: details(id)
    S-->>C: PlaybackDescriptor.Native
    C->>X: Item and last position
    X-->>P: Picture and state
    opt Device decoder fails
        X->>X: Retry with the software decoder
    end
```

`PlaybackDescriptor` decides the route:

| Value | Result |
| --- | --- |
| `Native` | Played by ExoPlayer over HLS or MP4 |
| `OfficialLink` | Offers the source’s official player, when playback in Viewra is refused |
| `Unavailable` | Shows the reason: private, processing, or removed |

### Choosing quality

`QualityPolicy` holds plain rules with no Android dependency, so it is easy to test. A manual choice beats the profile, and the mobile data limit can only lower quality.

| Profile | Limit | Cache | Buffer |
| --- | --- | --- | --- |
| Efficiency | 480p | 64 MB | 10–20 s |
| Balanced (default) | 720p | 128 MB | 15–30 s |
| Quality | 1080p | 256 MB | 20–40 s |

### Loading lists

Every list uses `Pager`. A new request cancels the old one, so stale results never replace newer ones. An error keeps what is already loaded.

Home and Search combine several searches and lists from the content source. The queue fetches a video’s details only when it is about to play, which keeps requests to the source few.

### Building recommendations

`Taste` reads watch history, play counts, searches, likes, and followed channels. The weight of each event halves every 21 days.

1. The channels and words with the most weight become requests to the content source.
2. The results are ranked on the device. One channel can’t pile up, and one place in five goes to an unfamiliar channel.
3. The Channels tab uses the same weights.

These rules are plain Kotlin and covered by unit tests. With personal recommendations off, Viewra doesn’t use your history.

### Updating the app

`Updater` checks the list of releases on GitHub at most every 6 hours, or when asked from Settings. Its dialog is mandatory. A way to skip it appears only after an update fails, so nobody is locked out.

| Check | If it doesn’t match |
| --- | --- |
| SHA-256 from GitHub | The file is deleted |
| Package name, signing key, and a higher `versionCode` | The file is deleted |
| The user’s approval in Android’s dialog | The update is offered again |

### Storing data

Room stores metadata, history, searches, playlists, follows, likes, blocks, and earlier downloads.

```mermaid
erDiagram
    CONTENT ||--o| HISTORY : played
    CONTENT ||--o| REACTION : liked
    CONTENT ||--o| OFFLINE : downloaded
    PLAYLIST ||--o{ PLAYLIST_ITEM : contains
    CONTENT ||--o{ PLAYLIST_ITEM : referenced
```

### Staying secure

| Protection | How |
| --- | --- |
| Network | HTTPS only, with system certificates only |
| Incoming links | Host, port, and ID are checked before use; IP addresses and local networks are refused |
| Media session | Only Viewra and trusted system controllers may connect |
| Backup | Turned off, so history doesn’t leave the device |

### Building and releasing

```mermaid
flowchart LR
    PR["Push or PR"] --> CI["Unit tests, lint, debug APK"]
    Tag["Tag v*"] --> Match["Match version"] --> Test["Unit tests, lint"] --> Sign["Signed APK"] --> Verify["Verify and SHA-256"] --> Rel["GitHub Releases"]
```

To release a new version:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, then commit to `main`.
2. Push a tag that matches `versionName`, such as `v0.3.0`. A tag with a hyphen, such as `v0.3.0-beta`, becomes a pre-release.

The signing key exists only in GitHub Secrets (`VIEWRA_KEYSTORE_BASE64`, `VIEWRA_KEYSTORE_PASSWORD`) and on the owner’s computer. Instrumented tests need an emulator and run locally:

```bash
./gradlew :app:connectedDebugAndroidTest
```

### Design decisions

| Decision | Reason |
| --- | --- |
| YouTube through NewPipeExtractor | Needs no sign-in or API key. It isn’t an official YouTube route and can break when YouTube changes |
| Bot checks aren’t bypassed | When the source refuses, Viewra offers the official player |
| Updates through GitHub Releases | Viewra isn’t on the Play Store |
| Likes and follows stay local | No account sign-in needed |
| XML views, not Compose | Aimed at entry-level phones |
| One module | Enough for the current size of the code |

## See Also

- [README](README.en.md)
- [Feature status](docs/STATUS-FR.md) (in Indonesian)
- [Database schema](app/schemas)

<img width="100%" alt="" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=90&section=footer">
