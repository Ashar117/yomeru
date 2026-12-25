// Claude's computer app only talks to programs on the same computer. This one passes everything on to the phone.
//
// shortcut: the phone's address is fixed in link.json. If the router ever gives it another one, set it up again.
const { createInterface } = require("node:readline");
const link = require("./link.json");
// What Claude wants to know when it starts. Without an answer it would drop Yomeru until the next start.
const known = require("./known.json");

const AWAY =
  "The phone doesn't answer. Ask the user to open Yomeru on it and to check two things: AI access is on under More, " +
  "Backup, account and AI, and the phone is in the same Wi-Fi as this computer. If it still doesn't work, the phone " +
  "has a new address, and the user has to connect this computer again on that page.";

async function ask(message) {
  const headers = { "Content-Type": "application/json", Accept: "application/json, text/event-stream" };
  const version = message.params?._meta?.["io.modelcontextprotocol/protocolVersion"];
  if (version) {
    headers["MCP-Protocol-Version"] = version;
    headers["Mcp-Method"] = message.method;
    if (message.method === "tools/call") headers["Mcp-Name"] = message.params.name;
  }
  const body = JSON.stringify(message);
  const answer = await fetch(link, { method: "POST", headers, body, signal: AbortSignal.timeout(120_000) });
  const text = await answer.text();
  if (text === "" && message.id !== undefined) throw new Error(`Status ${answer.status}`);
  return text;
}

function instead({ id, method }) {
  if (known[method]) return { jsonrpc: "2.0", id, result: known[method] };
  if (method !== "tools/call") return { jsonrpc: "2.0", id, error: { code: -32000, message: AWAY } };
  const result = { resultType: "complete", content: [{ type: "text", text: AWAY }], isError: true };
  return { jsonrpc: "2.0", id, result };
}

createInterface({ input: process.stdin }).on("line", async (line) => {
  let message;
  try {
    message = JSON.parse(line);
  } catch {
    return;
  }
  const answer = await ask(message).catch(() => (message.id === undefined ? "" : JSON.stringify(instead(message))));
  if (answer) process.stdout.write(answer + "\n");
});
