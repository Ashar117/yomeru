# Yomeru

One Android app for light novels, manga and manhwa.

- **Your own books:** import a PDF or EPUB. PDFs are rebuilt with real chapters, real paragraphs and their illustrations, so they read like an e-book and not like a picture of a page.
- **Online:** add extensions the way you do in Mihon or Tachiyomi, then browse, read and download novels and manga. LNReader plugins work too.
- **Reader:** scroll straight from one chapter into the next, auto-scroll, a night mode button, fonts, sizes and themes, read aloud, translation, and it remembers where you stopped. Page turning is there too, but still experimental.
- **Library:** categories, reading history, new chapter checks, trackers, and backups you can restore on another phone.

Needs Android 8.0 or later. Yomeru comes with no sources and hosts no content.

## Getting started

1. Open Yomeru and choose the folder where it keeps books, downloads and backups.
2. **Read a PDF or EPUB:** in **Library**, tap **Import PDF or EPUB** (in the menu once you have books). You can also open or share a file to Yomeru from any other app.
3. **Read online:** open **Browse**, then **Novel Extensions** or **Manga Extensions**, then **Extension stores**. Tap **+** and add the link of a store you trust. Yomeru takes the same links as LNReader, Mihon and Tachiyomi. Install an extension from it, then open it under **Novel Sources** or **Manga Sources**.
4. **Read offline:** tap the download arrow next to a chapter. Downloads wait for Wi-Fi unless you turn that off in **More**, **Settings**, **Downloads**. If the queue says it is paused, open it and tap **Resume**.
5. **Read at night:** tap the page, then the moon. To make the whole app dark, use **More**, **Settings**, **Appearance**.
6. **Mark many chapters at once:** on a book's page, hold a chapter and slide up or down, then use the bar at the bottom. To reach far, hold the first chapter, scroll, and hold the last one. The button at the top selects all.
7. **Back up:** Yomeru saves a backup into your folder every 12 hours and keeps the last four. It holds your library, read marks, history and settings, but not the books. For a new phone, copy the whole folder over, choose it there, then restore the newest file in `autobackup` under **More**, **Settings**, **Data and storage**.

Scanned PDFs, which are only pictures of pages, can't be converted.

## Versions

Each link opens the code exactly as it was at that point.

- **[1.0.1](https://github.com/Ashar117/yomeru/tree/aee084dc75c0b66ca4e358dcae042e1044785481)**, 24 December 2026: hold a chapter and slide to select many at once.
- **[1.0.0](https://github.com/Ashar117/yomeru/tree/73f07fdfa2699094282f138131f8d3119a48ae48)**, 24 December 2026: the next chapter follows the one you are reading by itself.
- **[First full build](https://github.com/Ashar117/yomeru/tree/43ae2d2bc751332d7682c481b690438d07ab3fe0)**, 24 December 2026: Tsundoku turned into Yomeru, with PDF import, the night mode button and the reader fixes.
- **[The base](https://github.com/Ashar117/yomeru/tree/1d5a1092c8c6df917f04a9c25c41504ad77b71d9)**, 23 December 2026: Tsundoku v0.3.4, unchanged.
- **[0.1.0](https://github.com/Ashar117/yomeru/tree/4dd485a76ce1f57066f984d3d81fbbcbd5f7de09)**, 23 December 2026: the first try, a PDF to EPUB converter that needed another app to read with.

## Build

With JDK 17 or later, the Android SDK installed and `ANDROID_HOME` set:

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

The apps are written to `app/build/outputs/apk/release/`.
They are signed with the debug key of the computer that built them, unless a `keystore.properties` file names another key.
Android only installs an update that has the same key as the app it replaces.

## Credits

Yomeru is a changed version of [Tsundoku](https://github.com/tsundoku-otaku/tsundoku) v0.3.4, which is built on [Mihon](https://github.com/mihonapp/mihon) and Tachiyomi.
Nearly everything here is their work. Yomeru adds PDF import, a night mode button and sliding to select chapters, fixes some bugs in the reader, and changes the name, icon, links and some defaults.
Please don't report problems with Yomeru to them.
Tracker logins still use the API registrations of those projects.

## License

Copyright © 2015 Javier Tomás<br>
Copyright © 2024 Mihon Open Source Project

Licensed under the [Apache License, Version 2.0](LICENSE).
