# Marketplace for Android

The Capacitor app shares the Vue storefront and Spring Boot API. The Android project lives in `mobile/android/`, and the web build for Capacitor goes to `mobile/www/`.

## Run a debug build

Install Java 21, Android Studio, Android SDK 36, and Android Platform Tools. Start the API and the [local Nginx entry point](../README.md#nginx-and-android). Confirm the storefront loads at [localhost:8088](http://127.0.0.1:8088/) on your computer.

From the repository root:

```bash
npm ci --prefix frontend
npm ci --prefix mobile
cd mobile
MARKETPLACE_MOBILE_DEV_URL=http://127.0.0.1:8088 npm run android:debug
```

With an emulator running or a USB-debugging-enabled Android device attached, run from `mobile/`:

```bash
adb reverse tcp:8088 tcp:8088
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

Open **Marketplace**. The debug app loads the storefront through ADB and uses the same origin for API calls. Re-run `adb reverse` after reconnecting or restarting the device.

If Gradle cannot find the Android SDK, set `ANDROID_HOME` or open `mobile/android/` in Android Studio to configure the SDK path.

## Bundle the storefront

Run `npm run android:sync` with `MARKETPLACE_MOBILE_DEV_URL` unset to bundle the Vue build inside the app. Use `npm run android:open` to open the project in Android Studio. A distributed build needs an API endpoint reachable from the device.
