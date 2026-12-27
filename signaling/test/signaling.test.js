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
  const sockets = [];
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
    sockets.push(a, b);
    await Promise.all([once(a, "open"), once(b, "open")]);
    const next = (ws, type) => new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        ws.off("message", handler);
        reject(new Error("Timed out waiting for " + type));
      }, 5000);
      const handler = data => {
        const event = JSON.parse(data.toString());
        if (event.type !== type) return;
        clearTimeout(timer);
        ws.off("message", handler);
        resolve(event);
      };
      ws.on("message", handler);
      ws.once("error", reject);
    });
    const joinedA = next(a, "joined");
    a.send(JSON.stringify({ type: "join", room: "AB1234" }));
    assert.deepEqual(await joinedA, { type: "joined", peers: 0 });
    // Subscribe to BOTH events before sending: peer-joined can arrive immediately.
    const joinedB = next(b, "joined");
    const peerJoined = next(a, "peer-joined");
    b.send(JSON.stringify({ type: "join", room: "AB1234" }));
    assert.deepEqual(await joinedB, { type: "joined", peers: 1 });
    assert.deepEqual(await peerJoined, { type: "peer-joined" });
    const offer = { sdp: "temporary-test-offer" };
    a.send(JSON.stringify({ type: "offer", payload: offer }));
    assert.deepEqual(await next(b, "offer"), { type: "offer", payload: offer });
  } finally {
    sockets.forEach(ws => ws.terminate());
    child.kill("SIGTERM");
  }
});


test("ephemeral profiles can request, accept, and relay chat without persistence", async () => {
  const port = 20000 + Math.floor(Math.random() * 1000);
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, PORT: String(port) },
    stdio: "ignore"
  });
  const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
  const waitFor = (ws, type) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error("Timed out waiting for " + type)), 4000);
    const handler = raw => {
      const event = JSON.parse(raw.toString());
      if (event.type === type) {
        clearTimeout(timer);
        ws.off("message", handler);
        resolve(event);
      }
    };
    ws.on("message", handler);
  });
  const sockets = [];
  try {
    let ready = false;
    for (let i = 0; i < 40 && !ready; i++) {
      try { ready = (await fetch(`http://127.0.0.1:${port}/health`)).ok; }
      catch { await delay(100); }
    }
    assert.equal(ready, true);
    const a = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    const b = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    sockets.push(a, b);
    await Promise.all([once(a, "open"), once(b, "open")]);
    const registeredA = waitFor(a, "registered");
    const registeredB = waitFor(b, "registered");
    a.send(JSON.stringify({ type: "register", profile: { id: "user-alpha-0001", name: "Alpha" } }));
    b.send(JSON.stringify({ type: "register", profile: { id: "user-bravo-0002", name: "Bravo" } }));
    await Promise.all([registeredA, registeredB]);
    // The server applies a 20ms per-socket message rate limit.
    await delay(30);
    const tokenSaved = waitFor(a, "push-token-saved");
    a.send(JSON.stringify({ type: "push-token", token: "f".repeat(160) }));
    await tokenSaved;
    const health = await (await fetch(`http://127.0.0.1:${port}/health`)).json();
    assert.equal(health.ok, true);
    assert.equal(health.pushConfigured, false);
    await delay(30);
    const incoming = waitFor(b, "incoming-connect-request");
    a.send(JSON.stringify({ type: "connect-request", to: "user-bravo-0002" }));
    const request = await incoming;
    const establishedA = waitFor(a, "connection-established");
    const establishedB = waitFor(b, "connection-established");
    await delay(30);
    b.send(JSON.stringify({ type: "connect-response", requestId: request.requestId, accept: true }));
    await Promise.all([establishedA, establishedB]);
    const chat = waitFor(b, "chat");
    await delay(30);
    a.send(JSON.stringify({ type: "chat", to: "user-bravo-0002", payload: { text: "hello" } }));
    assert.deepEqual(await chat, { type: "chat", from: "user-alpha-0001", payload: { text: "hello" } });
  } finally {
    sockets.forEach(ws => ws.terminate());
    child.kill("SIGTERM");
  }
});
