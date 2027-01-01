# Changelog

## 0.11.4-test2

- Based on the first 430×188 on-vehicle fit check: shift the tachometer group down 5 reference px and rightmost elements left 5 reference px to clear CCU overlay decoration.
- Use a pure black background to blend with the Pillion margins; retain the nominal text sizes and lower-left layout.

## 0.11.4-test1

- Test XMAX Pillion projection meter at 430×188 (480×234 less 50px left and 46px bottom).
- Full-window fixed layout without cutout padding; consistent 25px water/voltage/odometer readings, no ODO label, simplified dividers.
- Provisional 8,400 rpm red zone with red RPM number and active over-redline segment, no blinking or threshold label.
- Acquisition, data conversion, recording and log viewer unchanged. On-vehicle verification required.

## 0.11.3

- Moved the app title and package version to About at the bottom of the main screen. Added a source link and unofficial-project notice.
- Prepared GitHub Actions host tests and signed APK builds using encrypted repository secrets.
- Package name and data format remain unchanged.

## 0.11.2

- First public-release preparation.
- Removed the unused exploratory additional-data scan, single-record probes, alternative legacy live modes and unused all-characteristic read mode.
- Kept normal CCU discovery, authentication, notification subscriptions, ID 1 / ID 72 periodic monitoring, diagnostic export, graph and meter behavior.
- Added the PolyForm Noncommercial License 1.0.0 and updated README.

Host regression tests and Android build verified. This revision still requires on-vehicle verification.
