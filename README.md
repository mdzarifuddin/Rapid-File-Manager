# File Manager Pro

An Android file manager with the everyday features and look of ES File Explorer Premium.
Icons and logo are drawn for this app; none of ES's own files are used.

- Version 0.1.0, Android 11 and newer (made for Android 13)
- Native Kotlin and Jetpack Compose, APK about 2.8 MB
- No ads, no internet permission, no tracking

Last updated: 21 December 2026

## Done

**Home**
- Images, Movies, Documents, Music and Apps buttons
- Storage cards for the phone and SD card
- Space Analyzer, Cleaner, Recycle bin, Downloads, All tools (opens the side menu)
- New files list (the eye button hides it) and Bookmarks

**Tabs**
- Each place opened from Home gets its own tab, shown in the top bar
- Swipe sideways or tap to switch, cross to close, "Open in new tab" for folders

**Files**
- Copy, cut, paste, rename, delete with undo, share, details, new folder, new text file
- Hide and unhide (adds a dot to the name; this is not a lock or encryption)
- When a name is taken: keep both, replace or skip
- Progress with cancel; long jobs continue in the background
- Search, sorting, grid and list views, dark mode
- Recycle bin with restore. Files stay there until the bin is emptied

**Tools**
- Space Analyzer: space per file type and the largest files
- Cleaner: old temporary files, empty folders, APK installers, recycle bin. Only ticked items are removed, after a confirmation, and they are deleted for good
- Apps: open, app info, uninstall

**File safety and security**
- Moving to another drive copies first, checks the copy, and only then removes the original
- Leftovers from an interrupted copy are removed at the next start
- No internet permission, app backup off, other apps get read access only to the files you open or share

## Not done yet

**Step 3**
- Rename many files at once
- Open and create ZIP archives
- Built-in image, video, music and text viewers (files open in other apps for now)

**Step 4**
- Duplicate file finder
- Private vault with encryption
- App lock (PIN or fingerprint)
- Clearing other apps' cache: Android doesn't let an app do this directly, so Apps links to each app's own settings page

**Decision needed**
- Should the recycle bin delete files by itself after 30 days? Today it doesn't.

**Left out on purpose:** FTP, LAN, cloud, root and Play Store release.

## Known limits

- If the SD card is pulled out during a move, Android closes the app. In the test the original file was intact.
- USB drives appear only if Android gives them a normal folder path. Not tested.
- `Android/data` and `Android/obb` are blocked by Android itself.
- Open tabs are not remembered after the app is fully closed.

## Tests

| What | Where | Result |
|---|---|---|
| File engine (copy, move, bin, search, cleaner) | PC, 30 automatic tests | Pass |
| Move and copy to SD card, keep both | Android 16 emulator | Pass |
| Cancel, app killed mid-move, move in background | Android 16 emulator | Pass |
| Cleaner, analyzer, bookmarks, tabs | Android 16 emulator | Pass |
| Move, delete, restore | Android 13 emulator | Pass |
| SD card pulled out mid-move, search, share | Android 16 emulator, earlier build | Pass |
| Folder with 10,000 files | Android 16 emulator, earlier build | Opens in about 0.3 s |
| Battery use, USB drive | - | Not tested |

<!-- PHONE -->

## Signing key: keep a backup

`signing/` holds the app's private key and its password. It is not in git.

- Copy the whole folder somewhere safe, such as a USB drive.
- If it is lost, new versions can't be installed over the old app.
- Never share it: anyone who has it can make a fake update.
- This project is inside OneDrive, so the folder may also be uploaded to your OneDrive account.

## Build

In Git Bash, from this folder:

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :engine:test :app:assembleRelease
```

The APK is written to `%LOCALAPPDATA%\FileManagerPro-build\app\outputs\apk\release\app-release.apk`
(outside OneDrive, which locks files during a build).

| Folder | Contents |
|---|---|
| `engine/` | File work without any Android code, with its tests |
| `app/` | The Android app: screens, tabs, background service |
| `design-review/` | Screenshots and the logo |
| `signing/` | Private signing key (not in git) |
