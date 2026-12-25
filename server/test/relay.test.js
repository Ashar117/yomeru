import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { after, before, test } from "node:test";
import { fileURLToPath } from "node:url";
import { unstable_startWorker } from "wrangler";

const key = "ab".repeat(32);
const link = "/mcp/" + createHash("sha256").update(key).digest("hex").slice(0, 32);
let relay;
let url;

before(async () => {
  const config = fileURLToPath(new URL("../wrangler.jsonc", import.meta.url));
  relay = await unstable_startWorker({ config, dev: { server: { port: 0 }, persist: false } });
  url = (await relay.url).origin;
});

after(() => relay.dispose());

/** A phone that answers every question with what it was asked, and with [padding] letters more. */
async function phone(phoneKey = key, padding = 0) {
  const socket = new WebSocket(url.replace("http", "ws") + "/phone", { headers: { Authorization: `Bearer ${phoneKey}` } });
  const closed = new Promise((resolve) => socket.addEventListener("close", resolve));
  socket.addEventListener("message", ({ data }) => {
    const { id, method, headers, body } = JSON.parse(data);
    const message = JSON.parse(body);
    if (message.method === "sleep") return;
    if (message.id === undefined) return socket.send(JSON.stringify({ id, status: 202 }));
    const result = { method, asked: message.method, name: headers["mcp-name"], cookie: headers.cookie };
    if (padding) result.padding = "x".repeat(padding);
    socket.send(JSON.stringify({ id, status: 200, body: JSON.stringify({ jsonrpc: "2.0", id: message.id, result }) }));
  });
  await new Promise((resolve, reject) => {
    socket.addEventListener("open", resolve);
    socket.addEventListener("error", reject);
  });
  return { socket, closed };
}

const ask = (message, headers = {}) =>
  fetch(url + link, { method: "POST", headers, body: JSON.stringify({ jsonrpc: "2.0", ...message }) });

test("passes questions to the phone and helps while it is away", async () => {
  const nothingYet = await ask({ id: 1, method: "tools/list" });
  assert.equal(nothingYet.status, 503);

  const { socket, closed } = await phone();
  const answer = await ask({ id: 1, method: "tools/list" }, { "Mcp-Name": "x", Cookie: "secret" });
  assert.equal(answer.headers.get("content-type"), "application/json");
  assert.deepEqual(await answer.json(), { jsonrpc: "2.0", id: 1, result: { method: "POST", asked: "tools/list", name: "x" } });
  const many = await Promise.all([2, 3, 4].map((id) => ask({ id, method: `m${id}` }).then((r) => r.json())));
  assert.deepEqual(many.map((it) => [it.id, it.result.asked]), [[2, "m2"], [3, "m3"], [4, "m4"]]);
  assert.equal((await ask({ method: "notifications/initialized" })).status, 202);

  const interrupted = ask({ id: 5, method: "sleep" });
  await new Promise((resolve) => setTimeout(resolve, 300));
  socket.close();
  assert.match((await (await interrupted).json()).error.message, /didn't answer in time/);
  await closed;

  assert.equal((await (await ask({ id: "later", method: "tools/list" })).json()).id, "later");
  const call = await (await ask({ id: 6, method: "tools/call", params: { name: "x" } })).json();
  assert.equal(call.result.isError, true);
  assert.match(call.result.content[0].text, /open Yomeru/);
  assert.equal((await ask({ method: "notifications/cancelled" })).status, 202);
});

test("the newest phone wins, and other keys lead nowhere", async () => {
  const old = await phone();
  const other = await phone("cd".repeat(32));
  const current = await phone();
  assert.equal((await old.closed).code, 4000);
  assert.equal((await ask({ id: 1, method: "ping" })).status, 200);
  current.socket.close();
  await current.closed;
  assert.equal((await ask({ id: 1, method: "ping" })).status, 503);
  other.socket.close();

  assert.equal((await fetch(url + "/phone")).status, 401);
  assert.equal((await fetch(url + "/phone", { headers: { Authorization: `Bearer ${key}` } })).status, 426);
  assert.equal((await fetch(url + link)).status, 405);
  assert.equal((await fetch(url + "/mcp/short", { method: "POST" })).status, 404);
  assert.equal((await fetch(url + link, { method: "POST", body: "x".repeat(1_000_001) })).status, 413);
  assert.match(await (await fetch(url)).text(), new RegExp(url));
});

test("strangers can't fill the memory or the storage", async () => {
  // 30 MB without saying so before. It has to answer long before everything is there.
  let parts = 0;
  const body = new ReadableStream({
    async pull(controller) {
      if (++parts > 300) return controller.close();
      controller.enqueue(new Uint8Array(100_000));
      await new Promise((resolve) => setTimeout(resolve, 5));
    },
  });
  assert.equal((await fetch(url + link, { method: "POST", body, duplex: "half" })).status, 413);
  assert.ok(parts < 300);

  const list = (version) => ask({ id: 1, method: "tools/list" }, { "Mcp-Protocol-Version": version });
  const big = await phone(key, 200_000);
  assert.equal((await list("big")).status, 200);
  big.socket.close();
  await big.closed;
  assert.equal((await list("big")).status, 503);

  const { socket, closed } = await phone();
  for (let i = 0; i <= 25; i++) assert.equal((await list(`v${i}`)).status, 200);
  const asked = Array.from({ length: 40 }, (_, id) => ask({ id, method: "sleep" }).then((answer) => answer.status));
  await new Promise((resolve) => setTimeout(resolve, 500));
  socket.close();
  await closed;
  assert.equal((await Promise.all(asked)).filter((status) => status === 429).length, 8);
  const kept = await Promise.all(Array.from({ length: 26 }, (_, i) => list(`v${i}`).then((answer) => answer.status === 200)));
  assert.ok(kept.filter(Boolean).length <= 20);
  assert.equal(kept.at(-1), true);
});
