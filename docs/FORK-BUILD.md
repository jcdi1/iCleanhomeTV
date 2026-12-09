# Building and updating this fork

## Build

```sh
JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/android-sdk ./gradlew --no-daemon assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest
```

On Windows build in a path without non-ASCII characters (for example `C:\build\cleanhome`) and outside a synced
folder: OneDrive keeps locks on `app/build` and the build then fails on "unable to delete directory". Gradle also
refuses a project path with Cyrillic in it unless `android.overridePathCheck=true` is set in `gradle.properties`
(it is here), and the unit-test worker cannot load its classes from such a path at all, which is why a copy in
`C:\chbuild` was used for 4.12.

The fork build is signed with the standard debug keystore (`signingConfigs.debug`, as upstream does), so it is
installed over the release build only after uninstalling it once:

```sh
adb uninstall com.gathin.tvhome
adb install -r app-release.apk
```

Every later build with a higher `versionCode` installs over it with `adb install -r` and keeps the launcher's
data (including `order.txt`, the owner's tile order). If the data has to go (another signing key), put the
`launcher-backup.txt` from the theme folder back into
`/sdcard/Android/data/com.gathin.tvhome/files/` after installing: `SettingsRestore` applies it on the first
start.

## Updates

`app/src/main/res/values/config.xml` points `update_repo` at this fork (`jcdi1/iCleanhomeTV`), so the
launcher's own one-click update looks at this repository's releases, not upstream's. For an update to install:

1. keep the same signing key (the debug keystore used to build the installed APK);
2. raise `versionCode` in `app/build.gradle` before publishing;
3. publish a release with the built APK (any asset name; the updater checks size, SHA-256, package name and
   version).

If the fork is ever built with another key, in-app updates stop working: Android refuses an APK signed with a
different key, and the offer fails with an error instead of replacing the launcher.

## Updating the fork from upstream

```sh
git remote add upstream https://github.com/ungurenko/cleanhome-tv.git   # once
git fetch upstream
git merge upstream/main
```

Our changes sit in these files, so a conflict is usually local to them:

- `SceneHome.java`, `MainActivity.java`, `Config.java`, `WallpaperPlayer.java`,
  `WallpaperPickerActivity.java`, `WallpaperRotation.java`, `LauncherSettingsActivity.java`
- `OnlineWallpapers.java`, `SettingsRestore.java` (new files), `activity_launcher_settings.xml`, `strings.xml`,
  `values-ru/strings.xml`, `SceneHomeTest.java`, `OnlineWallpapersTest.java`, `SettingsRestoreTest.java`,
  `docs/FORK.md`
- `app/src/main/assets/theme/config.json` (the owner's defaults), `app/build.gradle` (fork version)

Current version: 4.12, versionCode 45. Then rebuild as above. The upstream release notes and `AGENTS.md` are
worth a read when the upstream moves.
