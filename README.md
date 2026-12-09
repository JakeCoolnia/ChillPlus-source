# Chill+ (source)

Source code for **Chill+**, a free, unofficial Android app for ENGEL Bluetooth fridge-freezers.

**Downloads and the user guide are at [JakeCoolnia/ChillPlus](https://github.com/JakeCoolnia/ChillPlus)**
([website on JC Labs](https://jclabs.pages.dev/chillplus/)).

- [PROTOCOL.md](PROTOCOL.md): how the fridge's Bluetooth protocol works, and what was confirmed on a real ENGEL MT45J.
- Licence: [GPL-3.0](LICENSE).

## Stack

Kotlin · Jetpack Compose (Material 3) · coroutines/Flow · [Nordic Android-BLE-Library](https://github.com/NordicSemiconductor/Android-BLE-Library) ·
minSdk 26, compileSdk 37.2. Tests run on the JVM: JUnit, kotlinx-coroutines-test, Robolectric + Roborazzi for screenshots.

## Layout

```
app/src/main/java/com/chillplus/app/
  update/    UpdateChecker (GitHub releases API, download + SHA-256 check), UpdateInstaller (PackageInstaller)
  protocol/  FrameCodec, FrameAssembler (byte-stream parser), FridgeCommand, StatusFrame   ← pure Kotlin
  link/      FridgeLink (interface), FridgeSession (commands, confirm + resend), FakeFridge(+Link) demo
  ble/       FridgeScanner, BleFridgeLink (Nordic), FridgePrefs
  ui/        MainViewModel, Dashboard / Connect / Scan / Log screens, PIN dialog, theme
app/src/test/  protocol, session and UI-logic tests, screenshot tests (images in app/screenshots)
```

## Build

Needs JDK 21 and the Android SDK (platform 37.2).

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.12"   # or any JDK 21
.\gradlew.bat testDebugUnitTest          # all unit tests
.\gradlew.bat recordRoborazziDebug       # re-record screenshots into app/screenshots
.\gradlew.bat assembleDebug              # "Chill+ dev" (com.chillplus.app.debug), installs next to the release
.\gradlew.bat assembleRelease            # minified release; signed only if a key is configured (below)
```

Build output goes to `%LOCALAPPDATA%\ChillPlus\build` (keeps it out of synced folders).

### In-app updates

Release builds check `JakeCoolnia/ChillPlus` releases (asset must be named `ChillPlus.apk`) about once a day.
To test the whole flow before a release goes public: publish it as a GitHub **pre-release**, then install a build made
with `.\gradlew.bat assembleRelease -PupdaterTest` (version "0.0.1-test", one version code lower, also reads
pre-releases) and tap Update. Debug builds never update themselves.

### Release signing

Release builds are signed with a key that is **not** in this repository. `app/build.gradle.kts` reads
`~/.chillplus/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); without it the
release APK is built unsigned. Forks should create their own key, and must use their own application ID if they
publish builds.

## Contributing

Bug reports and results from other ENGEL models are very welcome:
[open an issue](https://github.com/JakeCoolnia/ChillPlus/issues). When sharing a log from the app's Log screen
(Share), the PIN is masked automatically, but the fridge's Bluetooth address and your phone's make and model are
included; remove them if you prefer.

## Unofficial

Not made, endorsed or supported by ENGEL or by the makers of the official app. ENGEL is a trademark of its owner.
The protocol notes were worked out for interoperability by reading how the official Android app talks to the fridge;
no code from that app is included here.
