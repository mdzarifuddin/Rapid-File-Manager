# Rapid File Manager

An Android file manager with tabs, a private vault, archives, a cleaner and built-in readers for PDF and Office files.
All icons and the logo were drawn for this app.

- Version 0.5.0, Android 11 and newer (made for Android 13)
- Native Kotlin and Jetpack Compose, APK about 17 MB, mostly the PDF engine, document fonts, archive reader and player
- No ads, no tracking. The internet is used only to look for and download new versions
- Download: the APK of each version is on the [Releases](https://github.com/mdzarifuddin/Rapid-File-Manager/releases) page

Last updated: 22 December 2026

## Done

**Home**
- Images, Videos, Documents, Music and Apps buttons
- Storage cards for the phone and SD card
- Space Analyzer, Cleaner, Recycle bin, Downloads, All tools (opens the side menu)
- New files list (the eye button hides it) and Favorites
- Back on Home asks before closing the app ("Don't ask again" turns this off)

**Tabs**
- Each place opened from Home gets its own tab, shown in the top bar. Home stays fixed at the start; the other tabs scroll
- The page follows your finger while you swipe, slides to the next tab and gives a small vibration. Swipe or tap to switch, cross to close, "Open in new tab" for folders
- Open folders come back after the app is closed (up to 8). The vault, archives and searches do not

**Files**
- Copy, cut, paste, rename, delete with undo, share, details, new folder, new text file
- Hide and unhide (adds a dot to the name; this is not a lock or encryption)
- When a name is taken: keep both, replace or skip
- Progress with cancel; long jobs continue in the background
- Search, sorting, dark mode
- Grid and list views on every file screen, switched from the top bar (in folders: from the menu)
- Folder icons show what is mostly inside: photos, videos, music, PDF, Word, Excel, slides, ZIP, apps or mixed. An empty folder has no paper in it
- Images, Videos and Music are grouped by folder, like a gallery. Tap a folder name to fold its files away; the app remembers it
- List view shows how many items a folder holds
- Rename many files at once: number them, replace text or add text, with a preview. Extensions stay and nothing is overwritten
- Pictures open in the phone's own gallery
- Favorites: hold files or folders, More, Add to favorites. Remove them with the cross or by holding one. Missing files say so
- After copy or cut, a small floating button group shows how many files are waiting, with Paste and a cross to forget them
- Open as: hold a file, More, Open as. Opens it as text, video, music, picture, PDF, document, archive or in another app, whatever its name says. "Always open .ext files this way" makes it the default; Open as, Clear default undoes it
- Text editor for notes, lists, code and settings files up to 512 kB (hold a file, More, Edit text; a new text file opens in it). Unsaved text survives if Android closes the app, and changes made by another app are never overwritten
- Tap an APK to install it. The first time, Android asks to allow installs from this app. APKS and XAPK bundles are not supported
- Recycle bin with restore. Files stay there until the bin is emptied

**Side menu**
- Only what Home doesn't show: storage, Downloads, Favorites, archives, APK files, the tools, the vault, app lock, hidden files and Check for updates

**Messages**
- One message at a time. Tapping the same thing again doesn't line the same message up again

**Player**
- Videos and music play inside the app, one after another through the folder, and keep playing after Back: a small player at the bottom of the app shows them, with pause, next and close
- Double tap left or right: 10 seconds back or forward. Swipe up and down on the right for volume, on the left for brightness
- Only one player shows at a time: while the video or its floating window is open, the small player at the bottom of the app hides
- Floating video window: drag to move; pull any edge or corner to make it wide, tall or square; pinch to scale; tap for play, full screen and close. It needs "Display over other apps", asked the first time (without it, Android's own small window is used)
- Top bar: floating window, rotate, lock (touches do nothing until you tap the screen and then the unlock button), speed (− and + in steps of 0.05, from 0.25x to 4x; tap the number for normal speed) and a menu with Share, Open with another app and Details
- Long videos continue where you left them. The notification has a Close button
- Songs get shuffle and repeat

**Tools**
- Space Analyzer: a ring with a color per file type, then each type with its size and share, and the largest files
- Cleaner: scans folders in parallel and shows folders checked and space found while it works. Groups (temporary files, empty folders, APK installers, recycle bin) each have their own color, can be opened to tick single files, and the Clean button shows how much goes. Only ticked items are removed, after a confirmation, and they are deleted for good. Afterwards it says how much was freed
- Apps: tap or hold an app for Open, Share APK (named after the app and version), Save APK to Downloads/APKs, App info and Uninstall. Apps split into parts are shared as one .apks file

- Duplicate files: finds copies by their contents, never by name. One copy of each always stays; the others go to the recycle bin

**Updates**
- The app looks for a new version on this project's GitHub releases at most every 6 hours, and on demand from the side menu (About, Check for updates)
- It shows what changed, downloads the APK and checks that it is this app, newer, and signed with the same key. Android then asks once to install it. Files and settings stay
- "Later" asks again the next day. Without internet nothing happens and nothing is shown
- Versions before 0.3.0 can't update themselves: install 0.3.0 once by hand

**Privacy**
- Private vault: files are encrypted (AES-256) and leave the gallery and other apps. Hold files, More, Move to vault
  - Opens with its own PIN and locks a minute after you leave the app. After 5 wrong PINs you have to wait, longer each time
  - The original is deleted only after the encrypted copy has been read back and matches
  - **Write down the recovery key.** It is shown once. It is needed after a forgotten PIN, a reinstall or a new phone. Without PIN and key the files are lost for good
  - The files stay in the hidden folder `.fmp-vault` on the phone. Don't delete it with another app
  - Files from the vault open only inside the app: pictures in their own viewer, videos and music in the player, documents in the readers. Other files have to be taken out first, because another app could keep a copy
  - The wait after wrong PINs can't be skipped by changing the phone's date
- App lock: asks for the phone's own fingerprint, face or screen lock after 30 seconds away. Turn it on in the side menu

**Documents (the readers of Rapid Office Pro, built in)**
- PDF, Word, Excel, PowerPoint, OpenDocument, CSV, e-books, web pages, text and code open inside the app
- Same tools as Rapid Office Pro: search, zoom, night mode, slide show, PDF drawing and page editing
- Its home screen and its own updater are left out
- "Open with another app" is in the More menu
- Office files can be read, not edited

**Archives**
- ZIP, RAR, 7z and TAR (also .tar.gz, .tar.bz2, .tar.xz): look inside and extract. New archives are always ZIP
- Tap an archive to look inside and open single files without extracting everything
- Extract to a new folder or next to the archive
- Compress files and folders, with an optional password (AES-256)
- Names that try to write outside the folder are blocked, and a failed extract leaves no partial files

**File safety and security**
- Moving to another drive copies first, checks the copy, and only then removes the original
- Leftovers from an interrupted copy are removed at the next start
- App backup off, other apps get read access only to the files you open or share, never to the app's own storage
- Release builds write nothing to the system log, so no file names end up there

## Not done yet

- Password-protected RAR and 7z, and archives split into several parts. The app says so when you open one
- Editing Office files (Word, Excel, PowerPoint)
- Clearing other apps' cache: Android doesn't let an app do this directly, so Apps links to each app's own settings page

**Decision needed**
- Should the recycle bin delete files by itself after 30 days? Today it doesn't.
- Rapid Office Pro itself (the separate app) has a bug on Android 13: its header covers the first lines. It is fixed here, not there.

**Left out on purpose:** FTP, LAN, cloud, root and Play Store release.

## Known limits

- If the SD card is pulled out during a move, Android closes the app. In the test the original file was intact.
- USB drives appear only if Android gives them a normal folder path. Not tested.
- `Android/data` and `Android/obb` are closed to file managers since Android 11. With the free Shizuku app installed and running, tap "Use Shizuku" there to browse, open, copy, move and delete. Deleting there is permanent (no recycle bin)
- A file opened from the vault is decrypted for a while in the app's private storage and removed when the vault locks. If you open it in another app, such as the gallery, that app may keep its own copy.
- Deleting a file after encrypting it doesn't physically erase it from the phone's memory chip. No app can guarantee that.

## Tests

| What | Where | Result |
|---|---|---|
| File engine (copy, move, bin, search, cleaner, ZIP, rename, duplicates, text, vault) | PC, 57 automatic tests | Pass |
| Move and copy to SD card, keep both | Android 16 emulator | Pass |
| Cancel, app killed mid-move, move in background | Android 16 emulator | Pass |
| Cleaner, analyzer, bookmarks, tabs | Android 16 emulator | Pass |
| ZIP: compress with password, look inside, wrong password, extract | Android 16 emulator | Pass |
| Open PDF, Word, CSV, text | Android 13 emulator | Pass |
| Open Excel and PowerPoint | Android 13 emulator, one simple file each | Pass |
| Share one, several and mixed files | Android 13 emulator | Pass |
| Move, delete, restore | Android 13 emulator | Pass |
| SD card pulled out mid-move, search, share | Android 16 emulator, earlier build | Pass |
| Folder with 10,000 files | Android 16 emulator, earlier build | Opens in about 0.3 s |
| Scrolling 1,500 folders | Android 13 emulator | 0-4% slow frames, same as plain files (one unexplained slow spell right after installing) |
| Tab swipe, grid screens, folder icons, picture opens in gallery | Android 13 emulator | Pass |
| Hold an app to uninstall, tap an APK to install | Android 13 emulator | Pass |
| Switching list and grid on every screen (this closed the app in 0.1.0) | Android 13 emulator | Pass |
| 7z, TAR.GZ, RAR 4 and RAR 5: look inside, extract, compare contents | Android 13 emulator | Pass |
| Batch rename, text editor, duplicates | Android 13 emulator | Pass |
| Video, music in the background, next song | Android 13 emulator | Pass |
| Vault: add, open, wrong PIN, automatic lock, take out, recovery key after a reinstall, no traces of a PDF | Android 13 emulator | Pass |
| App lock with the phone's PIN | Android 13 emulator | Pass; fingerprint and face not tested |
| Battery use, USB drive | - | Not tested |
| 0.3.0: updates, picture viewer for the vault, review fixes | PC: builds, 57 engine tests pass | Not yet tested on a phone or emulator |
| 0.4.0: Cleaner scan and clean, Analyzer, Home, player lock, rotate, speed, menu, details, floating window | Android 13 emulator (Pixel 6) | Pass |
| 0.4.1: name changed to Rapid File Manager | Android 13 emulator (Pixel 6) | Pass |
| 0.5.0: Android/data through Shizuku, floating window resize and close, small player video and close, folder sections | Android 13 emulator (Pixel 6) | Pass |
| 0.5.0: copy, move and delete inside Android/data | - | Builds; not yet tried |
| 0.4.0: Apps sheet and share APK, favorites, paste bar, exit question, Open as, mini player, notification Close | - | Builds; not yet tried on the emulator |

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

**Publishing a new version.** Raise `versionCode` and `versionName` in `app/build.gradle.kts`, commit, then:

```bash
scripts/release.sh "What changed, in a few lines"
```

It runs the tests, builds the signed APK, pushes and creates the GitHub release. Installed apps then offer the update.
Needs the GitHub CLI (`winget install GitHub.cli`, then `gh auth login`). A release must be signed with the key in `signing/`, or phones refuse it.

The APK is written to `%LOCALAPPDATA%\FileManagerPro-build\app\outputs\apk\release\app-release.apk`
(outside OneDrive, which locks files during a build).

| Folder | Contents |
|---|---|
| `engine/` | File work without any Android code, with its tests |
| `office/` | Document readers from Rapid Office Pro v1.3, the author's own reader app (that project is unchanged) |
| `app/` | The Android app: screens, tabs, background service |
| `scripts/` | `release.sh`, which publishes a new version |
| `design-review/` | Screenshots and the logo |
| `signing/` | Private signing key (not in git) |

## Changelog

### v0.5.1 (2026-12-25)
- Security: the Shizuku helper runs as the shell user and previously accepted any path;
  it is now confined to `/storage/` inside the privileged process (canonicalised, so
  `..` traversal cannot escape), backing the UI’s Android/data gate server-side.
- Vault minimum PIN raised from 4 to 6 digits.
- UI: Home "kind" buttons changed from a white-icon-on-gradient chip to one calm tonal
  pill per kind (the gradient the earlier review missed).
