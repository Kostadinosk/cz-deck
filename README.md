# CZ Deck

An Android companion app for the M5Stack Cardputer Zero. It is an independent community project, not made or endorsed by M5Stack.

## What it does

- **Device:** battery, SD card, memory, system info, reboot and shut down.
- **Apps:** the official store catalog with search, share codes, categories, batch install, update and remove. Every change is simulated first, and extra removals or less than 512 MB of free space need your confirmation.
- **Files:** browse, upload, download, delete and create folders. A cut-off or paused download resumes where it stopped, even after restarting the app, and is checked against the device's SHA-256.
- **Resume during installs:** `apt` on the device continues a cut-off package download, on retry or when you install again. Uploads do not resume.
- **Tools:** remote screen and keyboard, `.deb` sideload, app list backup and restore.

## Connecting

| Method | Needed on the Cardputer |
|---|---|
| Wi-Fi | SSH enabled. Nothing else. |
| Bluetooth | A bridge service. Connect over Wi-Fi once, run **Tools → Set up Bluetooth**, then pair in Android's Bluetooth settings within 3 minutes. |
| USB cable | A USB network gadget. Run **Tools → Set up USB**, reboot, then plug into the right-hand USB-C port. |

Installs need the Cardputer itself to have internet access, whichever method the phone uses.

The sudo password is your login password unless you enter a different one.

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

## CZ Deck Link (on the Cardputer)

`device-link/` is the program that runs on the Cardputer and gets it ready for this app. See [its README](device-link/README.md).
Build: `bash device-link/packaging/build_deb.sh`. Tests: `cd device-link && python3 -B -m unittest discover -s tests`.

## Finding your Cardputer

The first screen searches by itself and lists what it finds under **Nearby**. Over Wi-Fi it needs the Cardputer to announce itself: open CZ Deck Link there and press `s`. For a Bluetooth device you have not paired, press `p` in CZ Deck Link, then tap it in the list.
