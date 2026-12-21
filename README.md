# File Manager Pro

An Android file manager with the everyday features and look of ES File Explorer Premium.
Icons and logo are drawn for this app; none of ES's own files are used.

- Version 0.1.0, Android 11 and newer (made for Android 13)
- Native Kotlin and Jetpack Compose, APK about 13 MB, mostly the PDF engine and document fonts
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
- The page follows your finger while you swipe, slides to the next tab and gives a small vibration. Swipe or tap to switch, cross to close, "Open in new tab" for folders

**Files**
- Copy, cut, paste, rename, delete with undo, share, details, new folder, new text file
- Hide and unhide (adds a dot to the name; this is not a lock or encryption)
- When a name is taken: keep both, replace or skip
- Progress with cancel; long jobs continue in the background
- Search, sorting, dark mode
- Grid and list views on every file screen, switched from the top bar (in folders: from the menu)
- Folder icons show what is mostly inside: photos, videos, music, PDF, Word, Excel, slides, ZIP, apps or mixed. An empty folder has no paper in it
- List view shows how many items a folder holds
- Pictures open in the phone's own gallery
- Tap an APK to install it. The first time, Android asks to allow installs from this app. APKS and XAPK bundles are not supported
- Recycle bin with restore. Files stay there until the bin is emptied

**Tools**
- Space Analyzer: space per file type and the largest files
- Cleaner: old temporary files, empty folders, APK installers, recycle bin. Only ticked items are removed, after a confirmation, and they are deleted for good
- Apps: tap for open, app info and uninstall; hold an app to uninstall it directly. Android always asks first

**Documents (the readers of Rapid Office Pro, built in)**
- PDF, Word, Excel, PowerPoint, OpenDocument, CSV, e-books, web pages, text and code open inside the app
- Same tools as Rapid Office Pro: search, zoom, night mode, slide show, PDF drawing and page editing
- Its home screen and updater are left out, so the app still needs no internet permission
- "Open with another app" is in the More menu
- Office and text files can be read, not edited

**ZIP**
- Tap a ZIP to look inside and open single files without extracting everything
- Extract to a new folder or next to the ZIP
- Compress files and folders, with an optional password (AES-256)
- Names that try to write outside the folder are blocked, and a failed extract leaves no partial files

**File safety and security**
- Moving to another drive copies first, checks the copy, and only then removes the original
- Leftovers from an interrupted copy are removed at the next start
- No internet permission, app backup off, other apps get read access only to the files you open or share

## Not done yet

**Step 3**
- Rename many files at once
- RAR and 7z files (they open in other apps for now)
- Built-in video and music players (these open in other apps for now)
- Editing text files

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
| File engine (copy, move, bin, search, cleaner, ZIP) | PC, 40 automatic tests | Pass |
| Move and copy to SD card, keep both | Android 16 emulator | Pass |
| Cancel, app killed mid-move, move in background | Android 16 emulator | Pass |
| Cleaner, analyzer, bookmarks, tabs | Android 16 emulator | Pass |
| ZIP: compress with password, look inside, wrong password, extract | Android 16 emulator | Pass |
| Open PDF, Word, CSV, text | Android 13 emulator | Pass |
| Open Excel and PowerPoint | - | Not tested in this app yet |
| Share one, several and mixed files | Android 13 emulator | Pass |
| Move, delete, restore | Android 13 emulator | Pass |
| SD card pulled out mid-move, search, share | Android 16 emulator, earlier build | Pass |
| Folder with 10,000 files | Android 16 emulator, earlier build | Opens in about 0.3 s |
| Scrolling 1,500 folders | Android 13 emulator | 0-4% slow frames, same as plain files (one unexplained slow spell right after installing) |
| Tab swipe, grid screens, folder icons, picture opens in gallery | Android 13 emulator | Pass |
| Hold an app to uninstall, tap an APK to install | Android 13 emulator | Pass |
| Battery use, USB drive | - | Not tested |

On the real phone (Xiaomi, Android 13) the app is installed and starts. Its features have not been tested there yet.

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

This APK is for phones (arm64). For the emulator, add `-Pemulator`.

The APK is written to `%LOCALAPPDATA%\FileManagerPro-build\app\outputs\apk\release\app-release.apk`
(outside OneDrive, which locks files during a build).

| Folder | Contents |
|---|---|
| `engine/` | File work without any Android code, with its tests |
| `office/` | Document readers copied from Rapid Office Pro v1.3 (the original project is unchanged) |
| `app/` | The Android app: screens, tabs, background service |
| `design-review/` | Screenshots and the logo |
| `signing/` | Private signing key (not in git) |
