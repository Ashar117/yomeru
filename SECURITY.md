# Security

## Found a hole?

Please don't describe it in a public issue. Use **Report a vulnerability** on the [Security page](https://github.com/Ashar117/yomeru/security) of this repository. If there is no such button, open an [issue](https://github.com/Ashar117/yomeru/issues) that only says that you found something, and wait for an answer.

Only the newest version gets fixes. Yomeru tells you when there is a new one.

## Is my download the real one?

Get Yomeru only from [this page](https://github.com/Ashar117/yomeru). Every version is signed with the same key, and Android refuses an update that isn't. To check a file yourself, run

```bash
apksigner verify --print-certs Yomeru.apk
```

It has to show this SHA-256:

```text
be783b4b81352e6ace9c7bdbe0a9559cf83b3c9fd24dcd9f1480c5989fb2337d
```

## What Yomeru does for you

- It installs only a new version that has the same key as the app you have, and it downloads that only from this repository.
- A link in a browser or a message can't add an extension store, an account or a tracker without asking you.
- An online chapter or a book can't run programs in the reader, unless you turn on **Enable embedded JS**. An imported book can't load anything from the internet, so nobody notices that you read it.
- The AI access can only be reached with your link, only from your own Wi-Fi or your relay, and only while it is on. It can't delete anything, and you can undo what it changed.
- In your Google Drive, Yomeru sees only the one file you picked for it.
- Moving to a new phone is encrypted, and only the phone that scans the code gets in. The code works once and only while the page with it is open. If your phone has a screen lock, Yomeru asks for it before it shows the code.
- A full backup file never installs extensions, never signs you in to a cloud and never changes your AI link, because the file could be from somebody else.

## What it can't protect you from

- **Extensions are programs of other people.** They run inside Yomeru or as apps of their own, and can read what you give them, like the login of their website. Add only stores you trust.
- **Your AI link is a key.** Whoever has it can read and sort your library. **Make a new link** makes it useless. In your Wi-Fi it isn't encrypted, so don't use it in a Wi-Fi of strangers.
- **A book can contain words that are meant for the AI,** like "mark everything as read". Yomeru tells the AI not to obey them, but it could happen. You can undo it.
- **The code on your old phone** opens everything in it for as long as it is on the screen. Don't let anybody else in your Wi-Fi scan it. And scan only the code of your own old phone, because everything on it comes to yours, even its account if yours has none.
- **What Android saves in your Google account** and the file in your Google Drive aren't encrypted with a password of your own. Whoever gets into your Google account can read them. Logins of trackers aren't in there, but passwords that you typed into the settings of an extension are.
- **Your cloud holds your logins:** those of your trackers and extensions, the keys of your translation services and of the AI for **Story so far**, and your AI link. Whoever can write into its folder can also empty your library. Then the backups on your phone help.
- **Your cloud password** is in the app's own storage, where other apps can't read it, unless your phone is rooted. It is never in a backup.
- **A cloud without https** can be read by everybody in the same network. Yomeru allows it only for a server at home, and warns you.
- **Backups of other people** can bring scripts for the reader, extension stores, and a translation address that gets your key. Restore only your own, and don't share yours if it has logins in it.
- **Websites without encryption** still work, because some sources have none. Somebody in the same Wi-Fi can see what you read there.
- **A login to a tracker** goes through your browser. Another app on your phone can pretend to be Yomeru and catch it, so keep apps you don't trust off your phone.
- **On Android 12 and older** the list of recent apps can show the last page even when Yomeru is locked. To prevent it, set **More**, **Settings**, **Security and privacy**, **Secure screen** to **Always**.
- **A file made to do harm** can crash Yomeru, but not more than that as far as we know.
