# Changes in this fork of CleanHome

This fork keeps everything the upstream launcher does and adds a few things its owner asked for on a real TV
(Xiaomi TV S Mini LED 85 2026, Android 14; TCL 65C835, Android 11). Each change is small and self-contained.

## 1. Scene row: the focus walks to the middle, then the row follows

**Problem.** With the Scene look (`scene_home`), `SceneHome.anchorDx()` parked the focused card on the left
anchor on every key press, so the whole row slid left under it and the screen never stood still. That reads as
constant motion, and the stock Android TV launcher does not do it: the focus moves through the cells that are on
screen, and only then the row follows.

**Change.** `SceneHome.followDx(cellLeft, cellWidth, viewportLeft, viewportRight)` and its caller in
`MainActivity.requestChildRectangleOnScreen()`: the row stands still while the focus moves up to the middle of
the visible cells, and from there the row scrolls with the focus, keeping the focused cell on that pivot. The
pivot index is `(visible - 1) / 2`, so four visible cells give the second and five or six give the third.
`SceneHomeTest` covers 4, 5 and 6 visible cells, the cells before the pivot and the degenerate cases.

## 2. Bing pictures as their own wallpaper source, refreshed on an interval

**Problem.** The launcher could only rotate pictures shipped with it. The owner wanted fresh photos from the
internet, like Bing's picture of the day, as a choice of their own and not mixed into the bundled rotation. The
first version of this feature fetched once per calendar day at or after `online_wallpapers_hour` (06:00) and kept
eight pictures; on a TV that only ever wakes from standby nobody saw it run, and the same eight photos stayed in
the rotation for days.

**Change.** `OnlineWallpapers` now:

- downloads `https://www.bing.com/HPImageArchive.aspx` pictures into `wallpapers-online/` beside the theme files
  (`getExternalFilesDir`). The launcher creates that folder itself, so it can list it on Android 11 and later —
  a folder made by `adb push` is not readable by the app there;
- decides by a timestamp, not by a calendar day: a fetch is due when `online_wallpapers_every_hours` (default 3)
  have passed since the last success, whatever the time of day, so a night in standby counts as elapsed time and
  the first moment the TV is awake is enough. A failed attempt waits ten minutes before trying again, so an
  offline TV does not hammer the network on every resume and every minute;
- is asked for from Home's start, from every return to Home (`onResume`), from the minute tick and from
  `ACTION_SCREEN_ON` — the last one for firmware that keeps the launcher resumed while the panel is off, where
  `onResume` never runs;
- reads several regional feeds (default `ru-RU,en-US,de-DE,fr-FR,ja-JP,zh-CN,it-IT,en-GB`) plus the archive page
  behind the newest eight while the collection is still filling up; Bing publishes one photo per day per region
  under a per-region id (`OHR.LaplandTree_ROW…`, `OHR.LaplandTree_EN-US…`, `…_1920x1080`), so the file is named
  after the subject (`bing-LaplandTree.jpg`) and one photo cannot fill the rotation eight times;
- keeps `online_wallpapers_keep` pictures (default 24, 1..60) and deletes the rest oldest-first, so the cache
  stays bounded;
- hands new files to the running rotation (`WallpaperPlayer.reloadCollection`) instead of recreating Home, so the
  picture simply changes without a flash; the rotation state is reset for the new set, so the next picture comes
  from it.

Config keys (all optional, `.json` in the theme folder):

```json
"online_wallpapers": "bing",                              // any other value or no key: nothing is fetched
"online_wallpapers_keep": 24,                             // 1..60
"online_wallpapers_every_hours": 3,                       // 1..24
"online_wallpapers_markets": "ru-RU,en-US,de-DE,fr-FR"    // empty: the built-in list
```

`Config` reads them (`onlineWallpapersShown` says whether Home plays them), `WallpaperPickerActivity` shows a
"Bing: picture of the day" tile (thumbnail: the newest download) and stores the choice as `bing`. With online
pictures switched on and no choice made yet, Home shows them; the "All pictures" tile stores `theme` so the
bundled rotation can be chosen explicitly. Strings are added in English and Russian.

## 3. Colour wash switch in Launcher settings

The `ambient_glow` colour wash (the whole screen tinted in the focused app's colour) could only be set from
`config.xml`, and the Scene preset forced it on. Now:

- `Config` reads `ambient_glow` from the theme even with `scene_home`, and an on-TV choice
  (`Config.AMBIENT_GLOW_KEY` in SharedPreferences) overrides it;
- Launcher settings has a "Colour wash" card (layout `ambientRow`, `ambientChoice`) that toggles it and bumps
  `settings_revision`, so Home rebuilds with the new look.

## 4. Crossfade between wallpapers

`WallpaperPlayer` had a single `ImageView`. It now has two full-screen layers: the next picture fades in over
450 ms while the previous one fades out, so no frame shows the plain background in between. Reduced motion or
animations off keeps the old instant change.

## 5. App library: no squeezed pill, and a working way in

`app_library` and `library_button` can now be switched on (they were off by default). Two fixes came with it:

- the full-width "App library" pill is made for the grid below the dock; in the single-row Scene it landed in one
  dock cell, where its label wrapped and focusing it broke the sideways scroll. `Config` now drops that pill when
  `single_row` is on (`if (singleRow) showLibraryPill = false`) — the top-bar library button is the way in;
- the settings backup (below) comes with the same build.

The app library itself is upstream code (`AppLibraryDialog`, `LibraryApps`); this fork only enables it and
removes the broken pill.

## 6. Export of the owner's layout for backup, and its restore

`order.txt` (the owner's own tile order, set with the reorder button) lives in the app's private storage and
cannot be pulled over ADB. On every Home resume the launcher writes `launcher-backup.txt` into its external
folder with the encoded order and the on-TV SharedPreferences choices; each `pref` line carries its type, because
SharedPreferences hands a value back as the type it was written with.

Android deletes that private storage on uninstall, and an APK signed with another key can only be installed after
one. `SettingsRestore` therefore reads the file back on the first start of a fresh install, writes the order and
the choices into the new process, and leaves a `restore_done` marker so later starts do not undo what was chosen
on the TV afterwards. The theme signature is deliberately not restored: `Config` compares it with the current
`config.json` and would clear the very choices that were just put back.

## Build and install

Same as upstream: JDK 17, Android SDK 34, build-tools 34.0.0,
`./gradlew --no-daemon assembleRelease`, unit tests `./gradlew testDebugUnitTest` (385 tests). On Windows build in
a path without non-ASCII characters and outside OneDrive, which keeps file locks on `app/build` (`C:\chbuild` in
this session).

Current build: versionCode 45, versionName 4.12.

The fork is installed over the release build only after uninstalling it: both are signed with different keys.
Every later fork build with a higher `versionCode` installs over it with `adb install -r` and keeps the data;
`launcher-backup.txt` covers the case when even that is not possible.
