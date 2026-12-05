# Shellstead

A secure SSH terminal and SFTP client for Android, built with Kotlin and Jetpack Compose.

## Features

**Terminal**
- Interactive terminal (xterm-256color) over SSH, with an extra-keys row (Esc, Tab, Ctrl, arrows, symbols)
- Scrollback you can scroll through and search; copy and paste (long-press to select lines, double-tap to select a word); pinch to zoom
- Six colour themes, including a high-contrast one
- Snippets: saved commands with `{{variable}}` placeholders, inserted or run with one tap

**Connections**
- Multiple sessions with tabs; sessions keep running when you leave the screen
- Auto-reconnect with backoff after a network drop, and a quick retry when the network returns
- Jump hosts (one hop, like `ssh -J`) with separate credentials
- Port forwarding: local (`-L`), remote (`-R`) and SOCKS5 (`-D`); local listeners are loopback-only
- Groups and tags, with search across name, host, user, group and tags
- Optional agent forwarding for key-based connections (off by default, with a warning)
- Works in landscape and on tablets: side navigation rail and centred, width-limited forms

**Files**
- SFTP browser with cancellable transfers
- Upload several files at once; one failure does not stop the rest
- Resume an interrupted upload or download (only when the file has not changed meanwhile)
- Whole-folder download (links are never followed)
- Edit small text files in place (up to 256 KB, UTF-8 only; refuses to overwrite a file that changed on the server)

**Security**
- Password and public-key authentication; generate RSA, ECDSA or Ed25519 keys, or import existing ones
- Trust-on-first-use host key verification; changed host keys are refused; a screen to review and forget trusted hosts
- Private keys encrypted at rest with AES-GCM using the Android Keystore
- Modern-only algorithm policy (no SHA-1, CBC or 3DES)
- Optional app lock using the device screen lock, and screenshot blocking
- Encrypted backup and restore (AES-256-GCM, passphrase-derived key) of connections, keys, forwards, snippets and trusted hosts
- Foreground service keeps sessions alive in the background

## Download

Get the latest signed APK from the [Releases page](https://github.com/Malik2027/shellstead/releases/latest), or directly:
[Shellstead-1.2.0.apk](https://github.com/Malik2027/shellstead/releases/download/v1.2.0/Shellstead-1.2.0.apk).

1. Download the APK on your phone.
2. Open it and allow installs from unknown sources when Android asks.
3. Verify the download (optional): `sha256sum Shellstead-1.2.0.apk` should match the checksum in the release notes.

Requires Android 8.0 or newer. Ed25519 key generation needs Android 13 or newer.

## Requirements
- JDK 17 or newer (a full JDK, not just a JRE)
- Android SDK with platform 36 and build-tools 36.0.0
- Android 8.0 (API 26) or newer (built against Android 16, API 36); Ed25519 key generation needs Android 13 (API 33) or newer

## Build and test
```
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew testDebugUnitTest   # unit and embedded-SSH-server tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/
```

## Security notes
- Passwords are never stored; you are prompted per connection (and for the jump host, if you use one).
- Host keys are stored in the local database after you approve their SHA-256 fingerprint.
- Auto Backup is disabled so keys and the host list are not copied off the device. Use Settings \u2192 Backup to make an encrypted backup yourself; keep its passphrase safe, because it cannot be recovered.

## Privacy
Shellstead collects no data and has no analytics or accounts. See [PRIVACY.md](PRIVACY.md).

## Status
Not yet audited by a third party. Not yet published to an app store.

## License

Copyright 2026 Malik2027. Licensed under the Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
