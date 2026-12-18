# FreeBuds CaseSound

Desktop utility for setting custom charging case opening sounds on supported **HUAWEI FreeBuds** earbuds.

Built as a standalone native application — no external dependencies or `ffmpeg` installation required.

## Supported Devices

| Model | Status |
| :--- | :--- |
| **HUAWEI FreeBuds Pro 5** | Supported |

## Features

- Supports common audio formats (`.mp3`, `.wav`, `.ogg`, `.flac`, `.m4a`, `.aac`).
- Interactive waveform trimmer to select up to 6 seconds with instant audio preview.
- Automatic audio optimization for the case speaker.
- Real-time check to verify both earbuds are seated in the open case before uploading.
- Native builds for **Windows x64** and **Windows ARM64 (AArch64)**.

## Download

Standalone executables for **Windows (x64)** and **Windows (ARM64 / AArch64)** are available on the [Releases](../../releases) page.

## Building from Source

Requires the [Rust toolchain](https://rustup.rs/).

```bash
cargo build --release
```
