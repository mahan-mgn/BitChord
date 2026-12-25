<div align="center">

<br/>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="Logo-light.png" />
  <source media="(prefers-color-scheme: dark)" srcset="Logo.png" />
  <img src="Logo.png" alt="BitChord+ logo" width="460" />
</picture>

<br/>

**Personalized Android edition of BitChord — with native SoundCloud integration, performance tuning, and automated upstream sync.**

<br/>

[![Latest release](https://img.shields.io/github/v/release/mahan-mgn/BitChord?style=for-the-badge&color=ff5500&labelColor=0d1117)](https://github.com/mahan-mgn/BitChord/releases)
[![Downloads](https://img.shields.io/github/downloads/mahan-mgn/BitChord/total?style=for-the-badge&color=ff3b5c&labelColor=0d1117)](https://github.com/mahan-mgn/BitChord/releases)
[![License](https://img.shields.io/github/license/mahan-mgn/BitChord?style=for-the-badge&color=3b82f6&labelColor=0d1117)](LICENSE)
[![Upstream Sync](https://img.shields.io/github/actions/workflow/status/mahan-mgn/BitChord/upstream-sync.yml?label=upstream%20sync&style=for-the-badge&labelColor=0d1117)](https://github.com/mahan-mgn/BitChord/actions/workflows/upstream-sync.yml)

<br/>

[**What's Different**](#whats-different) · [**Download**](#download) · [**Core Features**](#core-features) · [**Attribution**](#attribution) · [**Disclaimer**](#disclaimer)

</div>

<br/>

<div align="center">
  <img src="Banner.png" alt="BitChord+ Android — SoundCloud Edition banner" width="100%" />
</div>

<br/>

> [!NOTE]
> **BitChord+** is a personalized, independently maintained fork of [TeamBitChord/BitChord](https://github.com/TeamBitChord/BitChord) by [@mahan-mgn](https://github.com/mahan-mgn). It is not affiliated with, endorsed by, or connected to Google, YouTube, SoundCloud, or the upstream BitChord team.

---

## <a id="whats-different"></a>What's Different in BitChord+

| Area | Additions & Enhancements |
| :--- | :--- |
| **Native SoundCloud Source** | First-class SoundCloud provider registered alongside YouTube Music — complete with in-app login & token management, SoundCloud Library screen, playlist picker integration, **Behind the Track** view, comments/info dialogs, autoplay continuation, and unified search/resolution. |
| **MP3 Tagging & Downloads** | Built-in `Mp3Tagger` and updated `MediaTagger` so downloaded SoundCloud tracks keep clean embedded metadata and artwork. |
| **Performance & Display Tuning** | High-refresh display support (`DisplayRefreshRates`), tuned liquid-glass / backdrop shaders (`HighlightModifier`, `ShadowModifier`, `Shaders`), improved `AudioCache` behavior, and smoother playback tracking. |
| **Automated Sync & Signed Releases** | Daily GitHub Actions workflow (`upstream-sync.yml`) checks for new upstream releases, merges them while preserving custom features, and triggers signed APK builds via `custom-release.yml` (with SHA-256 checksums and safe conflict reporting via GitHub Issues). |
| **In-App Fork Updater** | `AppUpdateChecker` targets this repository's releases so updates always keep your SoundCloud and performance changes intact. |

---

## <a id="download"></a>Download

Grab the latest signed APK from [**Releases**](https://github.com/mahan-mgn/BitChord/releases).

- **Universal & Split APKs** (`arm64-v8a`, `armeabi-v7a`, `x86_64`) are published with a `SHA256SUMS` file.
- Sideloading requires allowing **Install unknown apps** for your browser or file manager.
- Using Windows, macOS, or Linux? Get [**BitChord+ for PC**](https://github.com/mahan-mgn/BitChord-PC).

---

## <a id="core-features"></a>Core Features

Inherited from upstream BitChord and kept up to date automatically:

<table>
  <tr>
    <td width="50%" valign="top">

#### Playback & Audio
- **YouTube Music + SoundCloud** search, browse, and playback in one client.
- **Hi-Res lossless audio** (FLAC/ALAC) from configured module sources, with YouTube Music fallback.
- **Gapless playback & true crossfade** (0–12s).
- **Automix [Beta]** — beat-matched DJ transitions with tempo stretching.
- **Bit-perfect USB exclusive output** for supported USB DACs.
- **Offline downloads** with embedded tags and local library integration.
- **Playback speed (0.5×–2.0×)**, skip silence, sleep timer, and system equalizer integration.

    </td>
    <td width="50%" valign="top">

#### Experience & Connectivity
- **Word-synced lyrics** and Apple-style animation across multiple lyric providers.
- **Animated album canvas** and dynamic artwork-driven Material 3 theming.
- **Frosted-glass UI** with Haze translucent bars and tuned backdrop rendering.
- **Google & SoundCloud sign-in**, Spotify playlists/Liked Songs integration, and Discord Rich Presence.
- **Scrobbling** to Last.fm and ListenBrainz.
- **Pluggable sources** and per-source HTTP/SOCKS5 proxy support ([Proxy Docs](docs/PROXY.md)).
- **Stats for nerds** — codec, bit depth, sample rate, and stream details.

    </td>
  </tr>
</table>

---

## <a id="building"></a>Building from Source

Requires **JDK 17** and **Android SDK 36** (`minSdk 26`).

```bash
git clone https://github.com/mahan-mgn/BitChord.git
cd BitChord
./gradlew assembleDevDebug
```

See [CONTRIBUTING.md](CONTRIBUTING.md) and [ADDITIONAL.md](ADDITIONAL.md) for more build, test, and architecture notes.

---

## <a id="attribution"></a>Upstream Attribution & Credits

This fork builds directly on the open-source foundation of [**TeamBitChord/BitChord**](https://github.com/TeamBitChord/BitChord) created by [@kushagrasinghx](https://github.com/kushagrasinghx) and its [contributors](MAINTAINERS.md). All upstream work remains credited to its original authors under GPLv3.

Third-party inspirations and lyric/feature credits from upstream include [am-lyrics](https://github.com/binimum/am-lyrics), [BetterLyrics](https://github.com/better-lyrics/better-lyrics), [LyricsPlus](https://github.com/ibratabian17/YouLyPlus), [SimpMusic](https://github.com/maxrave-dev/SimpMusic), [LRCLIB](https://lrclib.net), [lrc.red](https://lrc.red), [Unison](https://unison.boidu.dev), [Mornye](https://github.com/mornyeapp/Mornye), and others.

---

## <a id="disclaimer"></a>Disclaimer & License

BitChord+ is an independent third-party audio client and is **not** affiliated with Google LLC, YouTube Music, SoundCloud, Spotify, Discord, or any of their parent companies.

- **No Media Hosting:** This app does not host or store copyrighted media. It plays local storage files or streams directly from public or user-authenticated third-party services.
- **User Responsibility:** Users are responsible for complying with local copyright laws and the Terms of Service of any connected platform.
- **Copyleft License:** Licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for full terms.
