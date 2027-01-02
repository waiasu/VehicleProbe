# VehicleProbe

An experimental Android vehicle-data monitor built for my own Yamaha XMAX (LinkCard42 CCU) and Google Pixel 10a. This is a personal hobby / interoperability project. Other vehicles and phones have not been verified. It is not an official diagnostic tool or a replacement for the vehicle's instruments.

## Features

- Connects to the vehicle's CCU over Bluetooth using a vehicle already paired in Android. No separate OBD adapter or Y-Connect installation is required for monitoring.
- Live display of 19 fields, including engine speed, vehicle speed, throttle position, water temperature, battery voltage, manifold pressure, fuel-system status and odometer.
- Background monitoring and automatic reconnection to the remembered vehicle after a loss of connection. Start manually or enable AUTO START for automatic connection and meter mode on fresh task launches; the ongoing notification includes a STOP action.
- Selectable collection intervals: 1000, 500 or 100 ms.
- Local rolling vehicle log (128 MiB) and landscape graph viewer, with pinch zoom, panning and a sample cursor. The default view covers the latest 10 minutes.
- Full-screen landscape meter mode with a 480 × 234 reference layout, suitable for display projection using a separate compatible app such as [Pillion](https://github.com/waiasu/pillion). VehicleProbe itself does not implement projection. The right-hand details rotate through three data pages and an acceleration stopwatch with six speed splits and the five latest completed runs. Use the stopwatch only in a safe, controlled environment; results are estimates based on telemetry receipt times.
- Separate rolling diagnostic logs (16 MiB) and manual ZIP export.

The app does not change ECU settings or control the vehicle. It does send ordinary connection, authentication, notification, telemetry request and acknowledgement messages to communicate with the CCU. There is no direct Internet access or Yamaha cloud service integration.

## Usage

1. While parked, pair your own vehicle in Android's Bluetooth settings.
2. Open VehicleProbe, grant the requested Bluetooth and notification permissions, and press **START**. Choose the vehicle if prompted.
3. Adjust the collection interval, open **LOG VIEWER** or **METER MODE** as desired. After the vehicle is selected, enable **AUTO START** to enter meter mode and start monitoring (or reuse the running service) on the next fresh task launch. Existing tasks and their screens are left alone.
4. Press **STOP** in the app or its notification when finished.

No compatibility claim is made for any other vehicle or Android device. For safety, test while parked. Never interact with the app while riding; do not rely on it for vehicle safety or maintenance decisions. Some values, including injection time, ISC opening and fuel-trim conversions, are experimental estimates, not independently verified diagnostic measurements.

## Logs and privacy

Vehicle logs are stored locally in the app's private storage, with oldest segments removed when the 128 MiB limit is reached. Diagnostic logs are separate. **Diagnostic ZIPs can include Bluetooth addresses, CCU identifiers and vehicle data; review and redact them before sharing.** Nothing is automatically uploaded by VehicleProbe. Deleting the vehicle log does not delete the separate diagnostic logs.

## Build and tests

- Android SDK Platform 36, Android Build Tools 36.0.0, JDK 21 (or Eclipse Compiler for Java/ECJ with a Java runtime), and zip.
- Android minimum API 31; target API 36.
- The project uses the Android platform APIs directly; no external runtime libraries.

Set `ANDROID_JAR`, `BUILD_TOOLS`, `KEYSTORE`, `KEYSTORE_PASS` and optionally `KEY_ALIAS` (default `vehicleprobe`), then run:

```sh
./build.sh
./test.sh
```

Set `ECJ_JAR` to a local ECJ compiler JAR if javac is unavailable. The APK is written to `build/VehicleProbe.apk`. The tests exercise authentication, discovery, live monitoring, termination, telemetry logging, graph viewport and meter values without using Android hardware. Keep your signing key and passwords private; they are not part of this repository.

## License and disclaimer

[PolyForm Noncommercial License 1.0.0](LICENSE.md). Noncommercial use, modification and distribution are permitted under the license terms. Commercial use is not granted by this license.

VehicleProbe is an independent implementation for interoperability, not affiliated with, endorsed by or sponsored by Yamaha or Google. Yamaha, XMAX, Y-Connect, Google and Pixel are used only to identify the tested equipment or describe compatibility and belong to their respective owners. No Yamaha application source, proprietary SDK, assets or vehicle authentication credentials are bundled.

The software is provided as-is, without warranty. Use only with a vehicle you own or are explicitly authorized to access, in compliance with applicable law and agreements. See the license for its terms. Connection and compatibility may change with vehicle or Android updates.

---

## 日本語

自分の **Yamaha XMAX（LinkCard42 CCU）と Pixel 10a** のために作った実験用の車両データ表示アプリです。動作確認はこの組み合わせのみで、他車種・他端末での動作は未確認です。

- 19項目のリアルタイム表示、取得周期の切替（1000 / 500 / 100 ms）
- バックグラウンド取得と記憶した車両への自動再接続、任意のAUTO START（新規タスク起動時の自動接続・メーター表示）
- 最大128 MiBの車両ログと横画面グラフ（ピンチズーム、スクロール、サンプル確認）
- 480×234基準の全画面メーターモード（投影はPillion等の別アプリ）
- 診断ログのZIP出力（最大16 MiBのローリングログ）

停車中にAndroidで自分の車両をペアリングし、STARTから使用してください。終了時はSTOP。車両の設定変更・ECU書き換え・車両制御機能はありませんが、通信には通常の認証や配信要求等を伴います。

**非公式の実験アプリです。** 純正メーターや整備用診断機器の代替には使用しないでください。一部の表示項目・換算値は推定です。走行中の操作は行わないでください。診断ZIPにはBluetoothアドレスやCCUの識別情報等が含まれるため、公開・共有前に必ず確認してください。

ライセンスはPillionと同じ PolyForm Noncommercial 1.0.0 です。非商用での利用・改変・再配布が可能です（ライセンス条件に従ってください）。

## GitHub Actions

The included workflow runs host tests on pushes and pull requests. Signed APKs are generated by the canonical repository on its default branch (push or manual run) and on matching version tags. Tag builds require the commit to be on the default branch. APKs are uploaded as Actions artifacts for download; publishing a GitHub Release remains a separate, deliberate action.

The repository owner must configure these encrypted Actions secrets:
- `VEHICLEPROBE_KEYSTORE_BASE64`: Base64-encoded PKCS#12 signing keystore.
- `VEHICLEPROBE_KEYSTORE_PASS`: its password (same password used for the key).
  
The existing certificate SHA-256 is verified before artifact upload. Forks and pull requests do not receive the project's signing key. If building a personal fork with another signing key, adapt the workflow to that fork and certificate. Never commit keystores, passwords, or Base64 secrets; keep a separate encrypted backup of the private signing key.
