import { DurableObject } from "cloudflare:workers";

const MAX_BODY = 1_000_000;
/** AI apps wait for about a minute. */
const TIMEOUT_MS = 55_000;
/** What is kept for the time the phone is away. The longest answer, the list of tools, has about 10 000 letters. */
const MAX_LETTERS = 30_000;
const MAX_ANSWERS = 20;
const KEPT_MS = 60 * 24 * 60 * 60 * 1000;
/** As many as the phone answers at once, and as many again that wait. */
const MAX_WAITING = 32;
const FORWARDED = ["mcp-protocol-version", "mcp-method", "mcp-name", "origin", "host"];

const ASLEEP =
  "The phone can't be reached. Ask the user to turn it on and open Yomeru. AI access must be on there, under More, " +
  "Backup, account and AI.";
const NO_ANSWER =
  "The phone was reached but didn't answer in time. If this was a change, it may have happened anyway. " +
  "yomeru_list_changes shows it.";

/**
 * Lets AI apps reach a phone from anywhere. The phone calls /phone with its secret key and keeps the line open. AI apps
 * use /mcp/ and the first 32 digits of the key's SHA-256, so who has the link can't pretend to be the phone.
 */
export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/phone") {
      const key = /^Bearer ([0-9a-f]{64})$/.exec(request.headers.get("Authorization"))?.[1];
      if (!key) return new Response(null, { status: 401 });
      if (request.headers.get("Upgrade") !== "websocket") return new Response(null, { status: 426 });
      const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(key)));
      const link = [...hash.slice(0, 16)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
      return env.PHONES.getByName(link).fetch(request);
    }
    const link = /^\/mcp\/([0-9a-f]{32})$/.exec(url.pathname)?.[1];
    if (link) {
      if (request.method !== "POST") return new Response(null, { status: 405, headers: { Allow: "POST" } });
      return env.PHONES.getByName(link).fetch(request);
    }
    if (url.pathname !== "/") return new Response(null, { status: 404 });
    return new Response(`The relay works. Type this address into Yomeru: ${url.origin}\n`);
  },
};

/** One phone. Of the library nothing is stored here, only what an AI app asks before it can use one. */
export class Phone extends DurableObject {
  waiting = new Map();

  async fetch(request) {
    // By the path and not by a header, because /phone is the only one that has checked the key.
    return new URL(request.url).pathname === "/phone" ? this.connect() : this.ask(request);
  }

  connect() {
    for (const other of this.ctx.getWebSockets()) other.close(4000, "Another phone took over");
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  async ask(request) {
    const body = await read(request);
    if (body === undefined) return new Response(null, { status: 413 });
    let message;
    try {
      message = JSON.parse(body) ?? {};
    } catch {
      message = {};
    }

    if (this.waiting.size >= MAX_WAITING) return new Response(null, { status: 429 });
    const phone = this.ctx.getWebSockets().find((socket) => socket.readyState === WebSocket.OPEN);
    const answer = phone && (await this.send(phone, request, body));

    // An AI app that asks while the phone is away would drop Yomeru altogether. With the last answer it stays, and the
    // AI can tell the user what to do.
    const { method, params } = message;
    const version = request.headers.get("mcp-protocol-version") ?? params?.protocolVersion;
    const key = `${method} ${version}`;
    if (["initialize", "server/discover", "tools/list"].includes(method)) {
      if (answer?.status === 200) {
        // Without it only the help for the time without the phone is missing.
        await this.keep(key, answer.body).catch(() => undefined);
      } else if (!answer) {
        const last = await this.ctx.storage.get(key);
        if (last) return json({ ...JSON.parse(last), id: message.id });
      }
    }

    if (answer) {
      return new Response(answer.body, {
        status: answer.status,
        headers: answer.body ? { "Content-Type": "application/json" } : {},
      });
    }
    if (message.id === undefined) return new Response(null, { status: 202 });
    const text = phone ? NO_ANSWER : ASLEEP;
    if (method === "tools/call") {
      const result = { resultType: "complete", content: [{ type: "text", text }], isError: true };
      return json({ jsonrpc: "2.0", id: message.id, result });
    }
    return json({ jsonrpc: "2.0", id: message.id, error: { code: -32000, message: text } }, 503);
  }

  /** Anybody can connect a phone of his own here, so what is stored in the owner's account needs a limit. */
  async keep(key, body) {
    if (key.length > 100 || body.length > MAX_LETTERS) return;
    // shortcut: forgets every answer when there are too many, better the oldest one if AI apps ever use 20 versions.
    if ((await this.ctx.storage.list({ limit: MAX_ANSWERS })).size === MAX_ANSWERS) await this.ctx.storage.deleteAll();
    await this.ctx.storage.put(key, body);
    await this.ctx.storage.setAlarm(Date.now() + KEPT_MS);
  }

  /** Nobody has used this phone for a long time. */
  alarm() {
    return this.ctx.storage.deleteAll();
  }

  /** Returns nothing if the phone hangs up or takes too long. */
  send(phone, request, body) {
    const id = crypto.randomUUID();
    const headers = Object.fromEntries([...request.headers].filter(([name]) => FORWARDED.includes(name)));
    let timer;
    return new Promise((resolve) => {
      timer = setTimeout(resolve, TIMEOUT_MS);
      this.waiting.set(id, { phone, resolve });
      phone.send(JSON.stringify({ id, method: request.method, headers, body }));
    })
      .catch(() => undefined)
      .finally(() => {
        clearTimeout(timer);
        this.waiting.delete(id);
      });
  }

  webSocketMessage(phone, text) {
    const answer = JSON.parse(text);
    this.waiting.get(answer.id)?.resolve(answer);
  }

  webSocketClose(phone) {
    this.hangUp(phone);
  }

  webSocketError(phone) {
    this.hangUp(phone);
  }

  hangUp(phone) {
    phone.close();
    for (const question of this.waiting.values()) if (question.phone === phone) question.resolve();
  }
}

/** The body as text, or nothing if it is too big. It stops there, because a phone here has only little memory. */
async function read(request) {
  const decoder = new TextDecoder();
  let size = 0;
  let text = "";
  for await (const part of request.body ?? []) {
    size += part.length;
    if (size > MAX_BODY) return undefined;
    text += decoder.decode(part, { stream: true });
  }
  return text + decoder.decode();
}

function json(value, status = 200) {
  return new Response(JSON.stringify(value), { status, headers: { "Content-Type": "application/json" } });
}
