# Droply

Send a file between two nearby Android phones with a QR code. The sender starts a temporary Wi-Fi hotspot, so neither phone needs mobile data, a router, or an account.

**[Download the Android APK](https://github.com/YusufZahidKaraca/Droply/releases/latest/download/Droply.apk)** · Android 11 or newer · Experimental build

## Send your first file

1. Install the APK on both phones. If Android asks, allow installation from the app you used to download it.
2. Turn on Wi-Fi on both phones. On the sender, tap **Send a file** and choose one file.
3. On the receiver, tap **Scan to receive** and scan the code in Droply within three minutes.
4. Approve Android's Wi-Fi prompt. A warning about the network having no internet is expected.
5. Keep both apps in the foreground until the transfer finishes. Find the file under **Downloads → Droply**.

Only scan codes from people you trust. Scanning authorizes a download. Keep the QR code private because it includes the temporary Wi-Fi credentials and a random session secret.

## How it works

| Component | Technology and role |
| --- | --- |
| App | Native Java, Android Views and the system document picker |
| Pairing | ZXing Core 3.5.3 generates and reads QR codes locally |
| Connection | WiFiManager LocalOnlyHotspot and WifiNetworkSpecifier establish a local Wi-Fi link |
| Transport | TCP sockets stream the file in 64 KiB chunks |
| Protection | HMAC-SHA256 challenge response and AES-256-GCM authenticated encryption |
| Storage | MediaStore keeps the download pending until the complete file is written |

The app requests camera access to scan codes. Android may require Nearby devices, precise location permission and enabled location services to discover and join Wi-Fi networks. Droply does not collect coordinates. The Internet permission allows local TCP sockets. No cloud service receives your file.

## Limitations

This preview handles one file per session. Both phones must be nearby. If pairing fails, turn off any existing personal hotspot and start a fresh transfer. Interrupted transfers cannot resume. The protocol has not been independently audited. The release is development-signed. Camera, hotspot compatibility and storage still require testing on physical phones.

## Build and test on Linux

Install JDK 21 or later, Android SDK Platform 35, Build Tools 35.0.1, Bash, curl, coreutils and Python 3. Set ANDROID_HOME if the SDK is outside the default location.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./test.sh
./build.sh
```

The build downloads [ZXing Core](https://github.com/zxing/zxing) (Apache-2.0) from Maven Central, verifies its SHA-256 digest, and produces `dist/Droply.apk`. The local development key stays under `build/`. A different signing key requires uninstalling the previous build before installation.

The loopback tests compare received bytes for empty, single-byte, chunk-boundary and multi-chunk files. They also check that tampered ciphertext is rejected. These tests do not exercise Android hardware.
