import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import WebSocket from "ws";

test("two registered peers exchange ephemeral offer/answer/ICE", async () => {
  const port = 19000 + Math.floor(Math.random() * 1000);
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, PORT: String(port) },
    stdio: "ignore"
  });
  const sockets = [];
  const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
  const waitFor = (ws, type) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      ws.off("message", handler);
      reject(new Error("Timed out waiting for " + type));
    }, 5000);
    const handler = raw => {
      const event = JSON.parse(raw.toString());
      if (event.type !== type) return;
      clearTimeout(timer);
      ws.off("message", handler);
      resolve(event);
    };
    ws.on("message", handler);
    ws.once("error", reject);
  });
  try {
    let ready = false;
    for (let i = 0; i < 40 && !ready; i++) {
      try {
        const response = await fetch(`http://127.0.0.1:${port}/health`);
        ready = response.ok;
      } catch { await delay(100); }
    }
    assert.equal(ready, true, "server did not start");
    const a = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    const b = new WebSocket(`ws://127.0.0.1:${port}/signal`);
    sockets.push(a, b);
    await Promise.all([once(a, "open"), once(b, "open")]);

    const registeredA = waitFor(a, "registered");
    a.send(JSON.stringify({ type: "register", profile: { id: "peer-alpha-0001", name: "Alpha" } }));
    await registeredA;

    const registeredB = waitFor(b, "registered");
    b.send(JSON.stringify({ type: "register", profile: { id: "peer-bravo-0002", name: "Bravo" } }));
    await registeredB;

    // Request a fresh list after both registrations instead of relying on
    // an unsolicited broadcast that may race with WebSocket message delivery.
    await delay(30);
    const initialPeerList = waitFor(a, "presence-list");
    a.send(JSON.stringify({ type: "list-users" }));
    const initialList = await initialPeerList;
    assert.equal(initialList.users.some(user => user.id === "peer-bravo-0002" && user.status === "online"), true);

    await delay(30);
    const awayList = waitFor(a, "presence-list");
    b.send(JSON.stringify({ type: "app-state", status: "away" }));
    const listAfterAway = await awayList;
    assert.equal(listAfterAway.users.some(user => user.id === "peer-bravo-0002" && user.status === "away"), true);

    await delay(30);
    const onlineList = waitFor(a, "presence-list");
    b.send(JSON.stringify({ type: "app-state", status: "online" }));
    const listAfterReturn = await onlineList;
    assert.equal(listAfterReturn.users.some(user => user.id === "peer-bravo-0002" && user.status === "online"), true);

    const incoming = waitFor(b, "incoming-connect-request");
    a.send(JSON.stringify({ type: "connect-request", to: "peer-bravo-0002" }));
    const request = await incoming;
    const establishedA = waitFor(a, "connection-established");
    const establishedB = waitFor(b, "connection-established");
    await delay(30);
    b.send(JSON.stringify({ type: "connect-response", requestId: request.requestId, accept: true }));
    await Promise.all([establishedA, establishedB]);

    const offer = { sdp: "temporary-test-offer" };
    const receivedOffer = waitFor(b, "offer");
    await delay(30);
    a.send(JSON.stringify({ type: "offer", to: "peer-bravo-0002", payload: offer }));
    assert.deepEqual(await receivedOffer, { type: "offer", from: "peer-alpha-0001", payload: offer });

    const answer = { sdp: "temporary-test-answer" };
    const receivedAnswer = waitFor(a, "answer");
    await delay(30);
    b.send(JSON.stringify({ type: "answer", to: "peer-alpha-0001", payload: answer }));
    assert.deepEqual(await receivedAnswer, { type: "answer", from: "peer-bravo-0002", payload: answer });

    const ice = { candidate: "temporary-test-candidate" };
    const receivedIce = waitFor(b, "ice");
    await delay(30);
    a.send(JSON.stringify({ type: "ice", to: "peer-bravo-0002", payload: ice }));
    assert.deepEqual(await receivedIce, { type: "ice", from: "peer-alpha-0001", payload: ice });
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
