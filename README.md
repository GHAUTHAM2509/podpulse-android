# PodPulse — AirPods Pro 2 Controller for Android

Native Android companion app (Kotlin + Jetpack Compose + Material 3) for **Apple AirPods Pro (2nd gen)** on stock Android.

## Features
- **Live Battery Levels:** Left, Right & Case battery percentages + charging states via Apple Continuity BLE (`0x004C`) Proximity Pairing beacons, with automatic Bluetooth HFP battery fallback (`BluetoothDevice.getBatteryLevel`) and exact 1% AAP reporting when connected.
- **Bidirectional Audio & Volume Sync:** Real-time two-way synchronization between the app slider / play-pause button and Android's hardware volume buttons, system settings, and Bluetooth Absolute Volume.
- **Ear Detection Auto Play/Pause & Lid-Open Popup Card:** Automatically pauses media when earbuds are removed and shows a battery popup when opening the case.
- **Noise Control (AAP L2CAP `0x1001`):** Supports Off, Transparency, Adaptive, Active Noise Cancellation, and Conversation Awareness over Bluetooth Classic L2CAP PSM `0x1001` via `HiddenApiBypass` on Android builds whose Bluetooth stack allows Classic L2CAP connections (cleanly falls back to BLE mode on stock Android ≤15 stacks that reject `0x1001`).
- **Home Screen Widget, Persistent Battery Notification & Quick Settings Tile.**
- **In-App GitHub Updater:** Check and install new GitHub Release APKs directly in-place without uninstalling.

## Building
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
gradle assembleRelease
```
