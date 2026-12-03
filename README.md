# Vehicle GPS Tracker (Android)

A small, sideloadable Android GPS logger written in native Kotlin.

## What it does

- Runs GPS collection in an Android location foreground service.
- Requests location updates at a 60-second interval (Android may deliver them later).
- Shows recorded positions in a scrollable list while the app is open.
- Displays latitude, longitude, altitude, speed, bearing, GPS accuracy and timestamp.
- Ignores a new point when it is less than 10 metres from the last recorded point.
- Keeps the point list in memory only. There is no GPS database, no upload code and no Internet permission.
- Remembers only whether tracking was enabled, using a small SharedPreferences setting, so the boot receiver can attempt to resume tracking after reboot.

## Important data behaviour

The GPS list is intentionally not persisted. It is lost if Android kills the app process or the phone restarts. After reboot, tracking may resume, but the list will be empty. The 10-metre filter is measured from the most recently recorded point, not from every raw GPS fix.

## Build with GitHub Actions

1. Create a new GitHub repository.
2. Upload the contents of this folder to the repository root (the `.github` folder must also be included).
3. Push to `main` or `master`, or open **Actions → Build Android APK → Run workflow**.
4. Open the completed workflow run.
5. Under **Artifacts**, download `vehicle-gps-tracker-debug-apk`.
6. Extract the ZIP and install `app-debug.apk` on your Android phone. You may need to allow installation from your browser or file manager.

The workflow uses JDK 17 and Gradle 8.13. It builds a debug APK suitable for personal sideloading. A release-signed APK can be added later if desired.

## First run on the phone

1. Open Vehicle GPS Tracker.
2. Grant precise location permission. Approximate location is not suitable for a vehicle tracker.
3. Tap **START TRACKING**.
4. Android displays an ongoing tracking notification. The service continues when the screen is off while Android permits it.
5. To allow automatic restart after reboot, tap **SET BACKGROUND LOCATION ACCESS**, open app settings, then choose **Allow all the time** under Location if your Android version offers that option.
6. Connect the phone to vehicle power and test it with the screen locked.

## Android behaviour and limitations

- The app targets Android 15 (API 35), declares the location foreground-service type and its required permission.
- Android and device manufacturers can still restrict background execution. Battery optimisation settings may need adjustment.
- Boot recovery is best-effort. It requires the user to have enabled tracking previously and granted background location access. Some manufacturer power-management features can still delay or prevent restart.
- Android may not deliver location updates exactly every 60 seconds. GPS reception, power management and device settings affect the cadence.
- If the user force-stops the app from Android Settings, Android prevents normal automatic restart until the app is opened again.
- The app does not send location data anywhere.

## Project layout

- `LocationService.kt` — foreground GPS service
- `LocationStore.kt` — in-memory list and 10 m duplicate filter
- `MainActivity.kt` — controls and scrolling list
- `BootReceiver.kt` — best-effort restart after boot
- `TrackingPrefs.kt` — remembers the tracking enabled flag only
- `.github/workflows/build-apk.yml` — GitHub Actions APK build
