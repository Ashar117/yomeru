# Privacy

Yomeru has no ads, no tracking and no server of its own. Nobody who works on Yomeru can see who you are or what you read.

## What stays on your phone

Your library, books, reading places, history, highlights, settings and backups. They are in the app's own storage, or in the folder you chose. The camera only looks for the code of your old phone, and only while you scan it. No picture is kept.

## What leaves your phone

Only this, and only when you use it:

| When | What is sent | To whom |
| --- | --- | --- |
| You browse, read or download online, or Yomeru looks for new chapters | The request for that page | The website the extension belongs to |
| You add an extension store | The request for its list and its extensions | That store |
| The backup of your phone is on, and **Keep my library in my Google account** is too, which it is at first | Your library, reading places, history, highlights and settings. They don't include the logins of trackers, but if you typed a password into the settings of an extension, that is part of them | Your own Google account, by Android itself |
| You turn on **Save everything to Google Drive** | The same, and your books | The place you picked, like your own Google Drive |
| You move to a new phone | Everything, with your logins and the way into your cloud | Your new phone, encrypted and only through your Wi-Fi |
| You sign in to a cloud | Your library, reading places, history, highlights, settings and the books you imported. The settings include the logins of your trackers and extensions, the keys of your translation services and of the AI for **Story so far**, and your AI link | Your own Google Drive, or the cloud you typed in |
| You turn on AI access | What the AI asks for, like your list of books, chapters, highlights and history | The AI you gave the link to, and your own relay if you set one up |
| You ask for **Story so far** or **Who is this?** | The part of the novel you have read, up to 200,000 letters, and its title | The AI you chose, with your own key. If it runs on your own computer, the text stays at home |
| You connect a tracker | The titles you track and how far you are | That tracker |
| You translate a chapter | Its text | The translation service you chose |
| You let a chapter be read aloud | Its text | The speech app of your phone. Some of them work online |
| Yomeru looks for a new version, once a day | The request for the page with the versions, with nothing about you | GitHub |
| You open a page in the browser inside Yomeru | The request for that page. Android also checks the address against Google's list of dangerous sites | That website, and Google |
| You download a font | The request for that font | Google Fonts |

Like every website you visit, each of them sees the internet address of your phone.

## Google Drive

This is about signing in with Google. The file that **Save everything to Google Drive** makes needs no permission: you pick it yourself, and Yomeru sees nothing else.

Yomeru asks for the permission to see and change only the files it made itself. It uses them for one thing: to keep your library and give it back to you. It also reads your e-mail address, to show you which account is in use. Nothing from your Google account is shared, sold, or used for ads or to train an AI.

## Delete everything

1. In the app: **More**, **Backup, account and AI**. Turn off **Keep my library in my Google account**, stop **Save everything to Google Drive**, tap **Log out**, and turn **AI access** off.
2. In your cloud: delete the folder `Yomeru` and the file `Yomeru.zip`. What Android saved is in Google Drive under **Storage**, **Backups**. For Google you can also remove Yomeru from [your connections](https://myaccount.google.com/connections).
3. On your phone: remove the app. If you chose a folder for it, delete that too.

## Questions

Ask in the [issues](https://github.com/Ashar117/yomeru/issues). Everything there is public, so write nothing private. When this page changes, GitHub keeps the [older versions](https://github.com/Ashar117/yomeru/commits/main/PRIVACY.md).
