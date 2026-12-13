# Delete.f

Android app that scans the whole phone and shows **everything stored on it**: videos, files, hidden files and temporary files, even ones buried deep in folders. You can then open, share or delete them.

By **Saleh Khaled Saleh Alzhrani** · [github.com/1324Sa](https://github.com/1324Sa)

## Sections
| Section | What it shows |
|---|---|
| **Home** | Storage used/free, totals for every category, and the biggest folders on the phone |
| **Videos** | Every video file (mp4, mkv, 3gp, mov, webm …) with thumbnails and length. Filters: All · Hidden · Large |
| **Files** | Every file. Filters: All · Documents · Images · Audio · APKs · Archives · Other · Large (100 MB+) |
| **Hidden** | Files Android normally hides: names starting with a dot, files inside hidden folders, and media hidden from the Gallery by a `.nomedia` file. Filters: Hidden videos · Hidden images · by reason |
| **Temp** | Temporary files (.tmp, .log, .bak, unfinished downloads), cache/thumbnail/trash folders, empty files and empty folders. Includes **Clean all** |

Every file shows its **full location**, so you can see exactly where it is. Tap a file for details: why it is hidden or temporary, size, date, full path (tap to copy), plus **Open**, **Share**, **Folder** (shows everything in that folder) and **Delete**.

Long-press a file to start selecting, tap **All** to select everything in the current list, then **Delete**. Deleting always asks you first and is permanent.

Search by name or path and sort by largest, smallest, newest, oldest or name. English / Arabic.

## What it can and can't see
- It scans **all of your shared storage**: internal storage and the SD card, including every hidden folder.
- Android itself blocks **every** app from reading `Android/data`, `Android/obb` and other apps' private storage unless the phone is rooted. Delete.f can't get around that, and no app from the Play Store can either.
- Everything stays on the phone. The app works offline and never uploads anything.

## Permission
On first launch the app asks for **"All files access"** (Android 11+) and opens the settings page. Turn on **Allow access to manage all files** for Delete.f, then go back. On Android 10 and older it asks for normal storage permission.

## Build the APK (GitHub Actions)
1. Create a new GitHub repo, for example `delete-f`.
2. Upload **the contents** of this folder to the `main` branch (not the folder itself), **including the hidden `.github` folder**.
   - If `.github` doesn't upload (some computers hide folders starting with a dot): in the repo click **Add file → Create new file**, name it `.github/workflows/build-apk.yml`, paste in the contents of that file, and commit.
3. GitHub Actions builds the APK automatically (about 5 minutes). Check the **Actions** tab.
4. On your phone, download `Delete.f.apk` from the repo's **Releases** page (or from the Actions run's artifacts) and install it.

## Project layout
```
www/index.html                  the app screen (HTML/CSS/JS)
native/StoragePlugin.java       native scanner: walks storage, finds hidden/temp files, deletes, opens, thumbnails
native/MainActivity.java        registers the scanner
native/file_paths.xml           lets Open/Share work for any file, including SD card
icons/                          launcher icons
capacitor.config.json           app id (com.saleh1324.deletef) and name
.github/workflows/build-apk.yml APK build (adds the native code and storage permissions)
```
