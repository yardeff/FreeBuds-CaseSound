# FreeBuds CaseSound

**English** | [Русский](README.ru.md)

[![Release](https://img.shields.io/github/v/release/yardeff/FreeBuds-CaseSound?style=flat&label=Release&color=6C4DFF)](https://github.com/yardeff/FreeBuds-CaseSound/releases)
[![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-0078D6?style=flat)](https://github.com/yardeff/FreeBuds-CaseSound/releases)
[![Telegram](https://img.shields.io/badge/Telegram-@yardev__code-2CA5E0?style=flat&logo=telegram&logoColor=white)](https://t.me/yardev_code)

Upload custom charging case opening sounds to supported **HUAWEI FreeBuds** earbuds (up to **6 seconds** / ~187.5 KB).

## Supported Devices

| Model | Status |
| :--- | :--- |
| **HUAWEI FreeBuds Pro 5** | ✅️ |
| **HUAWEI FreeBuds 6** | ❓️ |
| **HUAWEI FreeBuds 7** | ❓️ |
| **HUAWEI FreeClip 2** | ✅️ |
| **HUAWEI FreeClip 2 S** | ❓️ |

## Features

- Upload custom sounds directly to the charging case from **Windows (x64 / ARM64)** or **Android (8.0+)**.
- Supports `.mp3`, `.wav`, `.ogg`, `.flac`, `.m4a`, `.aac` (up to **6 seconds**).
- Built-in waveform trimmer and audio preview.
- Automatic audio preparation (`16 kHz` mono PCM, up to `187.5 KB`, low-cut filter and loudness leveling for the case speaker).
- Automatic in-case detection for both earbuds before upload.
- Built-in update checker.

## How It Works & Safety

- **No bricking risk** — the app does not touch the bootloader, system partitions, or main earbud firmware. It only uploads a short audio clip into the dedicated case-opening sound slot using Huawei's standard protocol.
- **Everything stays stock** — ANC, codecs, touch controls, and official firmware updates continue to work normally. You can replace the sound at any time.
- **Close other earbud apps before connecting** — on PC, close official or third-party earbud apps (e.g., OpenFreebuds) before connecting to avoid Bluetooth conflicts; on Android, close other earbud companion apps as well.
- **Upload conditions** — both earbuds must remain inside the open charging case during transfer. Keep the lid open until the upload finishes.

## Download

Standalone binaries for **Windows (x64 / ARM64)** and the **Android (`.apk`)** package are available on the [Releases](../../releases) page.

## Building from Source

### Desktop (Windows / Linux)

Requires the [Rust toolchain](https://rustup.rs/).

```bash
cargo build --release -p freebuds-casesound
```

### Android

Requires the Rust toolchain, `cargo-ndk`, and Android NDK:

```bash
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o android/app/src/main/jniLibs build --release -p freebuds-casesound-core --features android
cd android && ./gradlew assembleDebug
```
