# Yomeru

Turns light novel PDFs into EPUBs that read properly on a phone: real chapters, real paragraphs, and illustrations kept.

Pick a PDF, or share one to Yomeru. The book is saved in Downloads and opens in your EPUB reader.
[Tsundoku](https://github.com/tsundoku-otaku/tsundoku) works well for both novels and manga.
Open Tsundoku once and finish its setup first, or it shows the setup instead of your book.

Needs Android 10 or later. Scanned PDFs aren't supported.

## Build

With the Android SDK installed and `ANDROID_HOME` set:

```bash
./gradlew testDebugUnitTest assembleRelease
```

The app is written to `build/outputs/apk/release/yomeru-release.apk`.
It is signed with the debug key of the computer that built it, so uninstall a copy built elsewhere first.
Your books stay in Downloads.
