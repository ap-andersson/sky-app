# Sky App

An Android client for my own ADS-B (tar1090/ultrafeeder), airband-hub and sky-history
services. See [PLAN.md](PLAN.md) for scope, decisions and progress.

## Build and install (local, no CI yet)

You need the Android SDK in `~/Android/Sdk`, which Android Studio installs. `local.properties`
points to it and is not committed.

```bash
export JAVA_HOME=~/.local/share/JetBrains/Toolbox/apps/android-studio/jbr
./gradlew assembleDebug
~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To install, connect the phone with USB debugging enabled, or pair over Wi-Fi with
`adb pair` / `adb connect`. Android 16 (API 36) or newer is required.
