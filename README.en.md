<div align="center">

<img width="100%" alt="Viewra" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=190&section=header&text=Viewra&fontColor=FFFFFF&fontSize=58&fontAlignY=36&desc=Video%20and%20music%2C%20without%20ads%20or%20trackers&descSize=18&descAlignY=60">

[Bahasa Indonesia](README.md) · **English**

<a href="https://github.com/heisyoga/Viewra/releases"><img alt="Release" src="https://img.shields.io/github/v/release/heisyoga/Viewra?include_prereleases&style=flat-square&label=Release&color=DC2626"></a>
<a href="https://github.com/heisyoga/Viewra/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/heisyoga/Viewra/ci.yml?branch=main&style=flat-square&logo=githubactions&logoColor=white&label=CI"></a>
<img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white">
<img alt="Kotlin 2.5" src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?style=flat-square&logo=kotlin&logoColor=white">

<img alt="Watch. Listen. Keep.; No ads, no account required; Light on Android 10 and later" src="https://readme-typing-svg.demolab.com?font=Inter&weight=600&size=20&duration=3200&pause=900&color=DC2626&center=true&vCenter=true&width=620&height=40&lines=Watch.%20Listen.%20Keep.;No%20ads%2C%20no%20account%20required;Light%20on%20Android%2010%20and%20later">

</div>

<sub>ANDROID APP</sub>

# Viewra

A light video and music player for Android, for online content and files on your phone.

**Availability** Android 10+ · Version 0.4.0-alpha · Indonesian, English

![Three Viewra screens: a channel, Home, and the player](docs/images/hero.jpg)

## Overview

Viewra shows videos with no sign-in or API key and plays them in a native player. Home and channel suggestions follow what you often watch and search for. Likes, follows, history, and playlists stay on your device. Viewra adds no ads, advertising IDs, or analytics.

> [!IMPORTANT]
> This is an alpha. Online video playback has been tried on a physical phone; other testing has been done only on an Android 17 emulator. Check the [feature status](docs/STATUS-FR.md) (in Indonesian) before you rely on it.

### Screens

The app follows your phone’s language. These screens show it in Indonesian.

<table>
<tr>
<td align="center" width="33%"><img src="docs/images/home.webp" alt="Videos that match your interests" width="240"><br><b>Home</b><br><sub>Videos that match your interests</sub></td>
<td align="center" width="33%"><img src="docs/images/player.webp" alt="Loading state and suggested videos" width="240"><br><b>Player</b><br><sub>Loading state and suggested videos</sub></td>
<td align="center" width="33%"><img src="docs/images/explore.webp" alt="A search bar at the bottom, near your thumb" width="240"><br><b>Search</b><br><sub>A search bar at the bottom, near your thumb</sub></td>
</tr>
<tr>
<td align="center" width="33%"><img src="docs/images/channels.webp" alt="Find and follow channels" width="240"><br><b>Channels</b><br><sub>Find and follow channels</sub></td>
<td align="center" width="33%"><img src="docs/images/channel.webp" alt="Videos, playlists, and details" width="240"><br><b>Channel page</b><br><sub>Videos, playlists, and details</sub></td>
<td align="center" width="33%"><img src="docs/images/library.webp" alt="Continue watching and playlists" width="240"><br><b>Library</b><br><sub>Continue watching and playlists</sub></td>
</tr>
</table>

## Get Started

### Install the app

1. Open [Releases](https://github.com/heisyoga/Viewra/releases) and download the `Viewra-v….apk` file.
2. Open the file on your phone. If asked, allow your browser or file manager to install apps.
3. Open Viewra. You don’t need an account.

From version 0.3.0-alpha, Viewra checks GitHub for new versions and installs them from inside the app. Coming from 0.1.0 or 0.2.0, install this version by hand once.

To check that the download is intact, also download the `.sha256` file and run this in the same folder:

```bash
shasum -a 256 -c Viewra-v*.apk.sha256
```

To check that an APK was made by Viewra’s owner, inspect its certificate with `apksigner` from the Android SDK:

```bash
apksigner verify --print-certs Viewra-v*.apk
```

The certificate’s SHA-256 value must match this:

```text
f288ae4feec2721a85296bc113ffd1d472ebe42c11ba88536a598901ef1a4ef2
```

If it differs, don’t install that APK.

### Build from source

You need Android SDK 37. Gradle downloads a suitable JDK automatically.

```bash
git clone https://github.com/heisyoga/Viewra.git
```

```bash
cd Viewra && ./gradlew :app:installDebug
```

## Topics

### Watch and listen

| Topic | What you can do |
| --- | --- |
| Player | Full screen, mini player, picture in picture, and background playback |
| Quality | Efficiency, Balanced, and Quality profiles, with a separate limit for mobile data |
| Shorts | Short vertical videos, one swipe at a time |
| Continue watching | Return to where you stopped |
| Watch next | Suggestions appear near the end of a video, then the next one starts in 5 seconds; you can cancel this or turn it off |
| Recommendations | Built on your device from watch and search history; you can turn them off |

### Keep

| Topic | What you can do |
| --- | --- |
| Playlists | Create, edit, and reorder them on your device |
| Local files | Open video and audio with the system file picker |

### Content sources

| Source | How it works |
| --- | --- |
| YouTube | Automatic, with nothing to set up. Data comes through [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), not the official API. If YouTube refuses, Viewra offers its official player. |
| Local files | Opened with the system file picker. |

### Privacy and security

- Every connection uses HTTPS.
- Video requests go straight to YouTube, so YouTube still sees your IP address.
- Recommendations are worked out on your device. To fill them, Viewra looks up channels and words you often use on that source. Turn off personal recommendations in Settings to stop this.
- Viewra contacts GitHub to check for new versions. An update is installed only if its checksum and signature match.
- Viewra doesn’t ask for access to all your storage, location, contacts, or screen overlays.
- Crash logs are off by default. If you turn them on, they stay on the device.

### Current limits

- There is no account sign-in yet. To write a comment, Viewra opens the video’s official page.
- Live chat isn’t available in Viewra yet.
- Online videos can’t be downloaded.
- YouTube sometimes refuses requests or changes its service. Playback can fail until Viewra is updated.
- Performance on physical phones hasn’t been measured.

## Built With

<img alt="Kotlin, Android Studio, Gradle, SQLite, GitHub Actions" src="https://skillicons.dev/icons?i=kotlin,androidstudio,gradle,sqlite,githubactions">

<img alt="Media3 1.11.2" src="https://img.shields.io/badge/Media3-1.11.2-4285F4?style=flat-square&logo=android&logoColor=white"> <img alt="Room 2.8.5" src="https://img.shields.io/badge/Room-2.8.5-4285F4?style=flat-square&logo=sqlite&logoColor=white"> <img alt="OkHttp 5.5.1" src="https://img.shields.io/badge/OkHttp-5.5.1-3E4348?style=flat-square&logo=square&logoColor=white"> <img alt="Material 1.14.0" src="https://img.shields.io/badge/Material-1.14.0-757575?style=flat-square&logo=materialdesign&logoColor=white"> <img alt="NewPipeExtractor 0.27.2" src="https://img.shields.io/badge/NewPipeExtractor-0.27.2-CD201F?style=flat-square">

## See Also

- [Architecture](ARCHITECTURE.en.md): code layout, playback flow, and design decisions
- [Feature status](docs/STATUS-FR.md) (in Indonesian): what is tested, partial, or missing
- [Report an issue](https://github.com/heisyoga/Viewra/issues)

<a href="https://github.com/heisyoga/Viewra"><img alt="GitHub" src="https://github-readme-stats.vercel.app/api/pin/?username=heisyoga&repo=Viewra&title_color=DC2626&icon_color=DC2626&bg_color=00000000&text_color=8B949E&border_color=30363D"></a>

### License and credits

Viewra is licensed under [GPL-3.0](LICENSE), the same license as NewPipeExtractor, which it uses. Third-party library licenses are in **Settings > Open-source licences**.

The videos, thumbnails, and channel logos shown belong to their creators, including [Blender](https://www.blender.org). Viewra is not affiliated with them, NewPipe, YouTube, or Google.

<img width="100%" alt="" src="https://capsule-render.vercel.app/api?type=waving&color=0:7F1D1D,100:DC2626&height=90&section=footer">
