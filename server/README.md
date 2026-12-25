# Yomeru relay

Lets Claude and other AI apps on the internet reach the [Yomeru](https://github.com/Ashar117/yomeru) app on your phone. The phone calls the relay and keeps the line open, because nobody can call a phone directly. The relay stores nothing of your library, only the list of things an AI can do, so that Claude doesn't lose Yomeru while the phone is off.

One relay is enough for all your phones and friends, because every phone has its own secret link.

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/Ashar117/yomeru/tree/main/server)

Or with [Node.js](https://nodejs.org), in this folder:

```bash
npm install && npx wrangler deploy
```

Then open the address it prints and type what it says into Yomeru, under **More**, **Backup, account and AI**, **AI access**.

Test it on your computer:

```bash
npm install && npm test
```
