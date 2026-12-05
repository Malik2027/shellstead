# Shellstead

A secure SSH terminal and SFTP client for Android, built with Kotlin and Jetpack Compose.

## Features
- Interactive terminal (xterm-256color) over SSH
- SFTP browser with upload, download and cancellable transfers
- Password and public-key authentication; generate RSA, ECDSA or Ed25519 keys on device
- Trust-on-first-use host key verification; changed host keys are refused
- Private keys encrypted at rest with AES-GCM using the Android Keystore
- Modern-only algorithm policy (no SHA-1, CBC or 3DES)
- Foreground service keeps sessions alive in the background

## Download

Get the latest signed APK from the [Releases page](https://github.com/Malik2027/shellstead/releases/latest), or directly:
[Shellstead-1.0.0.apk](https://github.com/Malik2027/shellstead/releases/download/v1.0.0/Shellstead-1.0.0.apk).

1. Download the APK on your phone.
2. Open it and allow installs from unknown sources when Android asks.
3. Verify the download (optional): `sha256sum Shellstead-1.0.0.apk` should match the checksum in the release notes.

Requires Android 8.0 or newer. Ed25519 key generation needs Android 13 or newer.

## Requirements
- JDK 17 (a full JDK, not just a JRE)
- Android SDK with platform 34 and build-tools 34.0.0
- Android 8.0 (API 26) or newer; Ed25519 key generation needs Android 13 (API 33) or newer

## Build and test
```
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew testDebugUnitTest   # unit and embedded-SSH-server tests
./gradlew assembleDebug       # app/build/outputs/apk/debug/
```

## Security notes
- Passwords are never stored; you are prompted per connection.
- Host keys are stored in the local database after you approve their SHA-256 fingerprint.
- Auto Backup is disabled so keys and the host list are not copied off the device.

## Status
Not yet audited by a third party. Not yet published to an app store.

## License

Copyright 2026 Malik2027. Licensed under the Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
