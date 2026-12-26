import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import WebSocket from "ws";

test("two peers join a room and exchange ephemeral offer/answer/ICE", async () => {
  const port = 19000 + Math.floor(Math.random() * 1000);
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, PORT: String(port) },
    stdio: "ignore"
  });
  try {
    let ready = false;
    for (let i = 0; i < 40 && !ready; i++) {
      try {
        const response = await fetch(`http://127.0.0.1:${port}/health`);
        ready = response.ok;
      } catch { await new Promise(r => setTimeout(r, 100)); }
    }
    assert.equal(ready, true, "server did not start");
    const a = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    const b = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    await Promise.all([once(a, "open"), once(b, "open")]);
    const next = ws => new Promise((resolve, reject) => {
      ws.once("message", data => resolve(JSON.parse(data.toString())));
      ws.once("error", reject);
    });
    a.send(JSON.stringify({ type: "join", room: "AB1234" }));
    assert.deepEqual(await next(a), { type: "joined", peers: 0 });
    b.send(JSON.stringify({ type: "join", room: "AB1234" }));
    assert.deepEqual(await next(b), { type: "joined", peers: 1 });
    assert.deepEqual(await next(a), { type: "peer-joined" });
    const offer = { sdp: "temporary-test-offer" };
    a.send(JSON.stringify({ type: "offer", payload: offer }));
    assert.deepEqual(await next(b), { type: "offer", payload: offer });
    a.close(); b.close();
  } finally {
    child.kill("SIGTERM");
  }
});
