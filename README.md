# FreeBuds CaseSound

Customize the charging case opening sound on supported **HUAWEI FreeBuds** earbuds directly from your PC.

Built in Rust as a single lightweight binary — **no external `ffmpeg` or runtime dependencies required**.

## Features
- **Any audio format**: drop in `.mp3`, `.wav`, `.ogg`, `.flac`, or `.m4a`/`.aac`.
- **Interactive waveform trimmer**: drag the range handles to select up to **6 seconds** and preview the result before uploading.
- **Tuned for the case speaker**: automatic `16 kHz` mono conversion with high-pass filtering, presence boost, and a non-clipping limiter so the tiny case speaker plays loud and clear.
- **Live in-case check**: verifies in real time that both earbuds are sitting inside the open case before uploading.
- **Cross-platform**: native Bluetooth SPP on **Windows** (`Winsock AF_BTH`) and **Linux / Arch** (`BlueZ RFCOMM`).

## Usage
1. Download the latest build for **Windows** or **Linux** from [Releases](../../releases).
2. Drop an audio file, trim up to 6 seconds, and click **Next**.
3. Pair/connect your FreeBuds via Bluetooth, make sure both earbuds are inside the open case, and click **Flash**.

*(You can also explore the UI without hardware using the **DEMO** toggle in the top bar or `--demo`.)*

## Build from source
```bash
cargo build --release
```

### Linux (Arch) build dependencies
```bash
sudo pacman -S --needed base-devel alsa-lib gtk3 libxkbcommon wayland pkgconf
```
