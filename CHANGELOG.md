# Changelog

## 0.11.6

- Add three detail pages and a fourth acceleration page to meter mode, leaving the tachometer, TPS, water temperature, voltage and odometer fixed.
- Measure 20–120 km/h splits from monotonic ID1 receipt times after START and a zero-speed sample; end on two consecutive samples below peak speed. Incomplete runs are discarded on loss of valid data or a stream interruption.
- Retain the five latest completed runs, elapsed time, split times and 01–99 run numbers across restarts; no additional history files or changes to the existing vehicle data logger.

## 0.11.5

- Add optional AUTO START (off by default): on a fresh task, start monitoring the remembered vehicle if needed and open meter mode. Restore existing tasks without automatic navigation or restarting monitoring. Keep the main screen available for initial setup and the notification shortcut.
- Darken the unfilled redline track to #5A2024 without changing the active red.
- Place LOG VIEWER and METER MODE on one row; use matching rounded action buttons on the main and log-viewer settings screens. Shorten the About notice.

## 0.11.4

- Optimize meter mode for the XMAX Pillion projection area (430×188, with 50px left and 46px bottom margins on the 480×234 display).
- Remove cutout padding and simplify the dividers. Align the water temperature, voltage and odometer readings at a nominal 25px; omit the ODO label.
- Use a pure black background and shift the tachometer group down 5 reference px and rightmost elements left 5 reference px to avoid physical CCU overlays.
- Display a provisional 8,400 rpm red zone, with red RPM digits and active over-redline fill above the threshold; no threshold label or blinking.
- Preserve acquisition, monitor conversions, recording and the log viewer. Projection fit and seamless margin blending confirmed on the user's XMAX; redline activation remains unverified on the vehicle.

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
