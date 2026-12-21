# FreeBuds CaseSound

[English](README.md) | **Русский**

[![Release](https://img.shields.io/github/v/release/yardeff/FreeBuds-CaseSound?style=flat&label=Release&color=6C4DFF)](https://github.com/yardeff/FreeBuds-CaseSound/releases)
[![Platform](https://img.shields.io/badge/Platform-Windows%20%7C%20Android-0078D6?style=flat)](https://github.com/yardeff/FreeBuds-CaseSound/releases)
[![Telegram](https://img.shields.io/badge/Telegram-@yardev__code-2CA5E0?style=flat&logo=telegram&logoColor=white)](https://t.me/yardev_code)

Загрузка собственного звука открытия зарядного кейса для поддерживаемых наушников **HUAWEI FreeBuds** (до **6 секунд** / ~187.5 КБ).

## Поддерживаемые устройства

| Модель | Статус |
| :--- | :--- |
| **HUAWEI FreeBuds Pro 5** | ✅️ |
| **HUAWEI FreeBuds 6** | ❓️ |
| **HUAWEI FreeBuds 5** | ❓️ |
| **HUAWEI FreeClip 2** | ✅️ |
| **HUAWEI FreeClip 2 S** | ❓️ |

## Возможности

- Загрузка своего звука прямо в зарядный кейс с **Windows (x64 / ARM64)** или **Android (8.0+)**.
- Поддержка `.mp3`, `.wav`, `.ogg`, `.flac`, `.m4a`, `.aac` (до **6 секунд**).
- Встроенная обрезка по волне и предпрослушивание.
- Автоматическая подготовка аудио (`16 kHz` моно PCM до `187.5 КБ`, срез лишних низов и выравнивание громкости под динамик кейса).
- Проверка наличия обоих наушников в открытом кейсе перед записью.
- Встроенная проверка обновлений.

## Как это работает и безопасность

- **Никакого риска кирпича** — приложение не перепрошивает загрузчик и не затрагивает основную прошивку наушников. Оно лишь записывает короткий аудиофайл в штатный слот звука открытия кейса по стандартному протоколу Huawei.
- **Всё остаётся стоковым** — шумоподавление, кодеки, жесты и официальные обновления прошивки продолжают работать как обычно. Звук можно в любой момент перезаписать на другой.
- **Закройте другие приложения перед подключением** — перед подключением закройте официальные и сторонние приложения для наушников (на ПК — например, OpenFreebuds), чтобы избежать конфликта Bluetooth.
- **Условия загрузки** — во время записи оба наушника должны лежать внутри открытого кейса. Не закрывайте крышку до завершения загрузки.

## Скачать

Готовые сборки для **Windows (x64 / ARM64)** и установочный **Android (`.apk`)** доступны на странице [Releases](../../releases).

## Сборка из исходников

### ПК (Windows / Linux)

Требуется установленный [Rust toolchain](https://rustup.rs/).

```bash
cargo build --release -p freebuds-casesound
```

### Android

Требуется Rust toolchain, `cargo-ndk` и Android NDK:

```bash
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o android/app/src/main/jniLibs build --release -p freebuds-casesound-core --features android
cd android && ./gradlew assembleDebug
```
