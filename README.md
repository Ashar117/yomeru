<img src=".github/logo.svg" width="96" alt="">

# Yomeru

One Android app for light novels, manga and manhwa.

- **Your own books:** import a PDF, EPUB, HTML or text file. PDFs are rebuilt with real chapters, real paragraphs and their illustrations, so they read like an e-book and not like a picture of a page.
- **Online:** add extensions the way you do in Mihon or Tachiyomi, then browse, read and download novels and manga. LNReader plugins work too.
- **Reader:** scroll straight from one chapter into the next, auto-scroll, a night mode button, highlights, time left in the chapter and the book, twelve fonts with OpenDyslexic among them, sizes and themes, read aloud with a sleep timer, translation, and it remembers where you stopped. Page turning is there too, but still experimental.
- **Library:** categories, reading history, new chapter checks, trackers and backups.
- **Account:** sign in once, and after a new install or on a new phone everything is back. It lives in your own Google Drive or another cloud of yours, not on a server of ours.
- **AI access:** let Claude, or an AI that runs on your own computer, see what you read, sort your books and answer questions about them.

**[Download Yomeru 1.1.2](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.1.2.apk)** (72 MB)

Needs Android 8.0 or later. Yomeru comes with no sources and hosts no content.

## Getting started

1. Open Yomeru. The first page asks where you want to start: sign in, read a book you have, or find something online. Nothing on it is a must. **More**, **Help** tells you where everything is later.
2. **Read a file:** in **Library**, tap **Import books** (in the menu once you have some). You can also open or share a file to Yomeru from any other app. The import goes on when you leave the app, and a notification tells you when the book is ready.
3. **Read online:** open **Browse**, then **Novel Extensions** or **Manga Extensions**, then **Extension stores**. Tap **+** and add the link of a store you trust. Yomeru takes the same links as LNReader, Mihon and Tachiyomi. Install an extension from it, then open it under **Novel Sources** or **Manga Sources**.
4. **Read offline:** tap the download arrow next to a chapter. Downloads wait for Wi-Fi unless you turn that off in **More**, **Settings**, **Downloads**. If the queue says it is paused, open it and tap **Resume**.
5. **Read at night:** tap the page, then the moon. To make the whole app dark, use **More**, **Settings**, **Appearance**.
6. **Change the font:** open **More**, **Settings**, **Novel Reader**, **Font family**. **+** adds your own font or one from Google Fonts.
7. **Highlight:** hold a word, pull the ends to where you want them, and tap **Highlight** (it can be behind the three dots). Do the same on a highlight to remove it. The quotes button lists everything you highlighted in the book.
8. **Time left:** tap the page to see how long the chapter and the book still take. It learns your speed while you read.
9. **Listen:** tap the page, then the speaker. Play reads the chapter from its beginning, the eye reads from the page you are on. It reads on when the phone is locked. The moon next to the play button is a sleep timer.
10. **Mark many chapters at once:** on a book's page, hold a chapter and slide up or down, then use the bar at the bottom. To reach far, hold the first chapter, scroll or jump, and hold the last one. The button at the top selects all. Sliding works in the library and in **Updates** too.
11. **Jump to a chapter:** tap **#** at the top of a book's page and type the number.
12. **Keep everything:** sign in on the first page, or later under **More**, **Account and AI**. [More about it](#account-and-sync)
13. **Without an account:** your library is only on this phone, and if you delete the app, Android deletes it too, unless you tick that it should keep the app's data (Android 10 and later). To be safe, choose a folder of your own under **More**, **Settings**, **Data and storage**, best before you add books. Yomeru saves a backup into its folder every 12 hours and keeps the last four. It holds your library, read marks, history, highlights and settings, but not the books. For a new phone, copy the whole folder over, choose it there, then restore the newest file in `autobackup` on the same page.

A PDF that has its own list of chapters keeps it. Otherwise Yomeru looks for the titles in the text. Scanned PDFs, which are only pictures of pages, can't be converted.

Web pages work as `.html` and as `.mhtml`, which is what Chrome on a phone saves with **Download page**. Yomeru takes the text out of the page and cuts it at its chapter titles. Pictures come along if they are inside the file, as in `.mhtml`. If you saved a page per chapter, name them like `My Novel Chapter 1.html` and pick them all at once, and they become one book.

## Account and sync

Sign in under **More**, **Account and AI**. From then on your cloud has your library, categories, read marks and reading places, history, highlights, settings, and the books you imported.

- **New phone, or you deleted the app:** install Yomeru and sign in on the first page. Do this before you add books.
- **Two phones:** sign in on both. Changes from both come together, and if you read the same book on both, the farther place counts.
- **When:** whenever you open or leave the app. Books wait for Wi-Fi, unless you tap **Sync now**.
- **Something went wrong:** the last ten states of the library stay in the folder `Yomeru/library` of your cloud. They are ordinary backups, which you can download and restore under **Data and storage**.

These don't come along: extension apps (install them again, the links of your stores are still there), downloaded online chapters, translations, and covers you chose by hand for online books.

Don't share the folder `Yomeru` of your cloud with anybody. The logins of your trackers are in it.

There are two kinds of account:

- **Google:** pick your account, done. Yomeru can only see the files it made itself. Google first wants to know the app, see [Google sign-in](#google-sign-in).
- **E-mail and password:** works right away with [Koofr](https://koofr.eu), which has 10 GB for free. Yomeru shows you the three steps: make an account, create an [app password](https://app.koofr.net/app/admin/preferences/password), and fill it in together with your e-mail. Nextcloud, your own server and every other cloud that speaks WebDAV work too, with **I use another cloud or my own server**.

### Google sign-in

Google only signs people in to apps that somebody has registered. One person has to do this once, then it works for everybody who installs this app:

1. Create a project in the [Google Cloud console](https://console.cloud.google.com/projectcreate). The name doesn't matter, and it costs nothing.
2. Turn on the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) for it.
3. Fill in the [Google Auth Platform](https://console.cloud.google.com/auth/overview) form: any name, your e-mail, and **External** as audience. If it asks for a privacy page, use `https://github.com/Ashar117/yomeru/blob/main/PRIVACY.md`. Then press **Publish app** under **Audience**. Without that, everybody has to sign in again every week.
4. Under [Clients](https://console.cloud.google.com/auth/clients), create a client of the type **Android** with this package name and this SHA-1:

```text
app.yomeru
```

```text
66:4E:0E:94:63:13:93:E8:29:88:08:23:A1:1F:11:49:90:7B:56:B1
```

Nothing has to be copied into the app. It can take some minutes until Google knows about it. If you build Yomeru yourself, use the SHA-1 of your own key.

## AI access

Turn it on under **More**, **Account and AI**. An AI with your link can list your books and chapters, read them, search in them, see your highlights and history, create categories, move books, mark chapters and write notes. It can't delete anything. Everything it changes is listed on the same page, where you can undo it.

Ask things like "Which books did I stop halfway?", "Sort my library by genre", "Mark everything up to chapter 120 as read" or "What happened in the last five chapters I read?"

**With an AI on your computer,** in the same Wi-Fi as your phone, use the **Link for this Wi-Fi**.

- [LM Studio](https://lmstudio.ai/docs/app/mcp), for models that run on your own computer: open **Program**, **Install**, **Edit mcp.json** and add

  ```json
  {
    "mcpServers": {
      "yomeru": { "url": "YOUR LINK" }
    }
  }
  ```

- Claude Code:

  ```bash
  claude mcp add --transport http yomeru "YOUR LINK"
  ```

**With Claude on the web, on the computer and on the phone** you need a link that works from the internet. A small relay makes one. It runs in your own free Cloudflare account and passes on what Claude and your phone say to each other. Your library isn't stored there.

1. Press this button and follow it. It asks for a Cloudflare and a GitHub account.

   [![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/Ashar117/yomeru/tree/main/server)

2. Open the address you get, which ends in `workers.dev`. Type what it says into Yomeru as **Address of your relay**.
3. Copy the **Link for anywhere** from Yomeru. In [Claude](https://claude.ai/customize/connectors), add a custom connector with it. The free plan of Claude has room for one.

Good to know:

- Whoever has the link can use your library. **New links** locks everybody out.
- A relay doesn't update itself. One you made before 1.1.2 still works, but press the button again to get the safer one, and type its address into Yomeru.
- What an AI reads goes to the company that runs it, and stays at home only with a model on your own computer.
- It works while the notification **AI access is on** is there. After a long time with the screen off, a phone falls asleep. Then turn the screen on and ask again.

## Privacy and security

No ads, no tracking, no server of ours. [Privacy](PRIVACY.md) says what leaves your phone and where it goes. [Security](SECURITY.md) says how you check a download, what Yomeru protects you from and what not, and how to report a hole.

## Versions

Every version stays here, as an app to install and as the code it was built from.

- **1.1.2**, 25 December 2026: the first start is one simple page, PDF chapters in the right order, HTML and text files become books, nine more fonts with OpenDyslexic among them, a message when a new version is out, a help page, and many security fixes. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.1.2.apk), [code](https://github.com/Ashar117/yomeru/tree/d0bd79ae98acabe2b3b202821688b8dc97466530)
- **1.1.1**, 25 December 2026: a new logo, an open book in front of a golden moon. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.1.1.apk), [code](https://github.com/Ashar117/yomeru/tree/872cc2b2b94f2ef5bfff9fae6b022745bf102f67)
- **1.1.0**, 25 December 2026: sign in with Google or another cloud of yours and get everything back on a new phone, sync between phones, AI access, and a new logo. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.1.0.apk), [code](https://github.com/Ashar117/yomeru/tree/2944e3850c33c302ff77c02507661ed1face8fca)
- **1.0.3**, 24 December 2026: highlights, time left in the chapter and the book, a sleep timer for reading aloud, reading aloud goes on when the phone is locked, slide to select in the library and in Updates. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.0.3.apk), [code](https://github.com/Ashar117/yomeru/tree/1393ddd22478d7fd285c32f214b8e5ef04f8c92a)
- **1.0.2**, 24 December 2026: imports go on in the background, imported books start with chapter 1, jump to a chapter by its number. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.0.2.apk), [code](https://github.com/Ashar117/yomeru/tree/ce8d673a5fc2e6a3ee9988a1cc5e714f9a5224f8)
- **1.0.1**, 24 December 2026: hold a chapter and slide to select many at once. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.0.1.apk), [code](https://github.com/Ashar117/yomeru/tree/aee084dc75c0b66ca4e358dcae042e1044785481)
- **1.0.0**, 24 December 2026: the next chapter follows the one you are reading by itself. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-1.0.0.apk), [code](https://github.com/Ashar117/yomeru/tree/73f07fdfa2699094282f138131f8d3119a48ae48)
- **First full build**, 24 December 2026: Tsundoku turned into Yomeru, with PDF import, the night mode button and the reader fixes. [Code](https://github.com/Ashar117/yomeru/tree/43ae2d2bc751332d7682c481b690438d07ab3fe0)
- **The base**, 23 December 2026: Tsundoku v0.3.4, unchanged. [Code](https://github.com/Ashar117/yomeru/tree/1d5a1092c8c6df917f04a9c25c41504ad77b71d9)
- **0.1.0**, 23 December 2026: the first try, a PDF to EPUB converter that needed another app to read with. [App](https://github.com/Ashar117/yomeru/raw/downloads/Yomeru-0.1.0.apk), [code](https://github.com/Ashar117/yomeru/tree/4dd485a76ce1f57066f984d3d81fbbcbd5f7de09)

From 1.1.2 on, Yomeru tells you when there is a newer version and installs it if you want. It installs over the older one and keeps everything. To go back to an older one, make a backup, remove Yomeru, install the old version, choose a folder and restore the backup.

## Build

With JDK 17 or later, the Android SDK installed and `ANDROID_HOME` set:

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

The apps are written to `app/build/outputs/apk/release/`.
They are signed with the debug key of the computer that built them, unless a `keystore.properties` file names another key.
Android only installs an update that has the same key as the app it replaces.

The accounts are in `app/src/main/java/app/yomeru/cloud`. To add another kind, implement `CloudStorage` and put it into the list in `CloudAccount`. The AI access is in `app/src/main/java/app/yomeru/ai`, its tools in `LibraryTools`, and the relay in [`server`](server).

## Credits

Yomeru is a changed version of [Tsundoku](https://github.com/tsundoku-otaku/tsundoku) v0.3.4, which is built on [Mihon](https://github.com/mihonapp/mihon) and Tachiyomi.
Nearly everything here is their work. Yomeru adds PDF import, a night mode button, highlights in the text, time left, a sleep timer, sliding to select, the account with its sync and AI access, closes some security holes, fixes some bugs in the reader, and changes the name, icon, links and some defaults.
Please don't report problems with Yomeru to them.
Tracker logins still use the API registrations of those projects.

The fonts in the app are free for everybody under the SIL Open Font License: [OpenDyslexic](https://opendyslexic.org), and Atkinson Hyperlegible, Comic Neue, EB Garamond, Gelasio, Lexend, Libre Baskerville, Literata and Lora from [Google Fonts](https://fonts.google.com). Their authors are named in [OFL.txt](app/src/main/assets/fonts/OFL.txt).

## License

Copyright © 2015 Javier Tomás<br>
Copyright © 2024 Mihon Open Source Project

Licensed under the [Apache License, Version 2.0](LICENSE).
