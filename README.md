<div align="center">

<img src="docs/icon.png" width="96" alt="CZ Deck icon">

# CZ Deck

**Manage your M5Stack Cardputer Zero from your Android phone, over Wi-Fi, Bluetooth or USB.**

[![Downloads](https://img.shields.io/github/downloads/Kostadinosk/cz-deck/total?logo=github)](https://github.com/Kostadinosk/cz-deck/releases)
[![Release](https://img.shields.io/github/v/release/Kostadinosk/cz-deck)](https://github.com/Kostadinosk/cz-deck/releases/latest)
[![Stars](https://img.shields.io/github/stars/Kostadinosk/cz-deck?style=flat&logo=github)](https://github.com/Kostadinosk/cz-deck/stargazers)
[![Forks](https://img.shields.io/github/forks/Kostadinosk/cz-deck?style=flat)](https://github.com/Kostadinosk/cz-deck/forks)
[![Issues](https://img.shields.io/github/issues/Kostadinosk/cz-deck)](https://github.com/Kostadinosk/cz-deck/issues)
[![Last commit](https://img.shields.io/github/last-commit/Kostadinosk/cz-deck)](https://github.com/Kostadinosk/cz-deck/commits/main)

![Version](https://img.shields.io/badge/version-1.0-brightgreen)
[![Android CI](https://github.com/Kostadinosk/cz-deck/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Kostadinosk/cz-deck/actions/workflows/android-ci.yml)
![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![Licence](https://img.shields.io/badge/licence-all%20rights%20reserved-lightgrey)

</div>

An independent community project, not made or endorsed by M5Stack.

## Screenshots

<p align="center">
<img src="docs/screenshots/apps.png" width="260" alt="Apps tab with ten apps selected">
<img src="docs/screenshots/device.png" width="260" alt="Device tab with storage and system information">
<img src="docs/screenshots/review.png" width="260" alt="Review of changes before installing">
</p>

<p align="center"><sub>Taken on an Android emulator connected to a Linux test computer, not a real Cardputer.</sub></p>

## Contents

[Screenshots](#screenshots) · [Features](#what-it-does) · [Install](#install) · [Connecting](#connecting) · [Finding your Cardputer](#finding-your-cardputer) · [Testing status](#tested-and-not-tested) · [Build](#build)

## What it does

- **Device:** battery, SD card, memory, system info, reboot and shut down.
- **Apps:** the official store catalog with search, share codes, categories, batch install, update and remove. Every change is simulated first, and extra removals or less than 512 MB of free space need your confirmation.
- **Ten at a time:** **Select 10 more** marks the next ten new apps in the list you are viewing.
- **Reconnects itself:** if the link drops, the app reconnects, then carries on downloads and running installs.
- **Your own repositories:** add or remove APT repositories and install from them. This uses [CZ Batch Store](https://github.com/Kostadinosk/cz-batch-store) on the Cardputer; the app offers to install it.
- **Setup file:** save your apps and repositories to one file, and restore them on a new card.
- **Update alerts:** an optional daily notification. It compares the store catalog with what was installed when you last connected, and does not cover added repositories.
- **Folders:** upload or download a whole folder. A cut-off file upload resumes; after closing the app, pick the same file again.
- **Files:** browse, upload, download, delete and create folders. A cut-off or paused download resumes where it stopped, even after restarting the app, and is checked against the device's SHA-256.
- **Resume during installs:** `apt` on the device continues a cut-off package download, on retry or when you install again. 
- **Tools:** remote screen and keyboard, `.deb` sideload, app list backup and restore.

## Install

1. Download the APK from [Releases](https://github.com/Kostadinosk/cz-deck/releases).
2. Open it on a phone with Android 10 or newer and allow the install.
3. Optional, on the Cardputer: install [CZ Deck Link](https://github.com/Kostadinosk/cz-deck-link) for Bluetooth, USB and automatic Wi-Fi search.

## Connecting

| Method | Needed on the Cardputer |
|---|---|
| Wi-Fi | SSH enabled. Nothing else. |
| Bluetooth | A bridge service. Connect over Wi-Fi once, run **Tools → Set up Bluetooth**, then pair in Android's Bluetooth settings within 3 minutes. |
| USB cable | A USB network gadget. Run **Tools → Set up USB**, reboot, then plug into the right-hand USB-C port. |

Installs need the Cardputer itself to have internet access, whichever method the phone uses.

The sudo password is your login password unless you enter a different one.

## Finding your Cardputer

The first screen searches by itself and lists Cardputers under **Nearby**. Other devices are left out. A Cardputer is recognised when its name contains "cardputer", or, once paired over Bluetooth, when it offers the CZ Deck bridge.

Over Wi-Fi it needs the Cardputer to announce itself: open CZ Deck Link there and press `s`. For a Bluetooth device you have not paired, press `p` in CZ Deck Link, then tap it in the list. If you renamed your Cardputer and it does not show up, add it over Wi-Fi by typing its address.

## Tested and not tested

Tested in a Linux container and a software-emulated Android 14: SSH, host key pinning, install planning and detached jobs against real `apt`, the screen mirror protocol against a fake framebuffer, and the Bluetooth byte bridge over a local socket.

**Not tested on hardware:** the Cardputer's screen and keyboard, Bluetooth pairing and connection, USB gadget mode, the Android 17 permission prompt, and mDNS discovery. Treat these as unproven until you have run them.

## Build

JDK 17 or newer and the Android SDK (platform 37.1).

```
./gradlew testDebugUnitTest assembleRelease
```

The release APK is signed with your local debug key. To install a build made on another machine over an older one, uninstall the app first, or set up your own signing key.

`tests/test-device.sh` starts a throwaway SSH "device" for the integration tests. It creates a user with a known password and a sudo rule, so run it only in a disposable container. Without it those tests are skipped.

## Related projects

| Project | What it does | Runs on |
|---|---|---|
| [CZ Batch Store](https://github.com/Kostadinosk/cz-batch-store) | Install, upgrade and remove many Store apps at once | Cardputer Zero |
| **CZ Deck** (this one) | Manage your Cardputer from your phone | Android |
| [CZ Deck Link](https://github.com/Kostadinosk/cz-deck-link) | Gets the Cardputer ready for CZ Deck | Cardputer Zero |

## Licence

Copyright (C) 2026 Konstantinos Kourtis. All rights reserved.
