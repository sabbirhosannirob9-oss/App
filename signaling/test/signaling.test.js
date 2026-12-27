import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createServer } from "node:http";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import WebSocket from "ws";

test("two registered peers discover and connect without call signaling", async () => {
  const port = 19000 + Math.floor(Math.random() * 1000);
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, NODE_ENV: "test", PORT: String(port) },
    stdio: "inherit"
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
    const registrationA = await registeredA;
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
    assert.equal(listAfterAway.users.some(user => user.id === "peer-bravo-0002"), false, "away users must not appear in Discover");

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

    const rejectedSignal = new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("Call signaling was not rejected")), 3000);
      const handler = raw => {
        const event = JSON.parse(raw.toString());
        if (event.type !== "error") return;
        clearTimeout(timer);
        a.off("message", handler);
        resolve(event);
      };
      a.on("message", handler);
    });
    a.send(JSON.stringify({ type: "offer", to: "peer-bravo-0002", payload: { sdp: "disabled" } }));
    assert.equal((await rejectedSignal).code, "UNSUPPORTED_TYPE");
  } finally {
    sockets.forEach(ws => ws.terminate());
    child.kill("SIGTERM");
  }
});

test("production signaling authenticates Supabase sessions and rejects spoofed profile IDs", async () => {
  const port = 21000 + Math.floor(Math.random() * 1000);
  const authUserId = "123e4567-e89b-42d3-a456-426614174000";
  const authServer = createServer((req, res) => {
    if (req.url !== "/auth/v1/user" || req.headers.authorization !== "Bearer valid-test-token") {
      res.writeHead(401, { "content-type": "application/json" });
      res.end(JSON.stringify({ message: "Invalid token" }));
      return;
    }
    res.writeHead(200, { "content-type": "application/json" });
    res.end(JSON.stringify({ id: authUserId }));
  });
  authServer.listen(0, "127.0.0.1");
  await once(authServer, "listening");
  const authPort = authServer.address().port;
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, NODE_ENV: "production", PORT: String(port),
      SUPABASE_URL: "http://127.0.0.1:" + authPort, SUPABASE_SERVICE_ROLE_KEY: "test-service-role-key" },
    stdio: "inherit"
  });
  const sockets = [];
  const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
  const waitFor = (ws, type) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error("Timed out waiting for " + type)), 4000);
    const handler = raw => {
      const event = JSON.parse(raw.toString());
      if (event.type !== type) return;
      clearTimeout(timer);
      ws.off("message", handler);
      resolve(event);
    };
    ws.on("message", handler);
  });
  try {
    let ready = false;
    for (let i = 0; i < 40 && !ready; i++) {
      try { ready = (await fetch("http://127.0.0.1:" + port + "/health")).ok; }
      catch { await delay(100); }
    }
    assert.equal(ready, true);
    const rejected = new WebSocket("ws://127.0.0.1:" + port + "/signal", {
      headers: { Authorization: "Bearer invalid-test-token" }
    });
    const [request, response] = await once(rejected, "unexpected-response");
    assert.equal(response.statusCode, 401);
    response.resume();

    const socket = new WebSocket("ws://127.0.0.1:" + port + "/signal", {
      headers: { Authorization: "Bearer valid-test-token" }
    });
    sockets.push(socket);
    await once(socket, "open");
    const spoofRejected = waitFor(socket, "error");
    socket.send(JSON.stringify({ type: "register", profile: {
      id: "123e4567-e89b-42d3-a456-426614174001", name: "Spoofed"
    }}));
    assert.equal((await spoofRejected).code, "IDENTITY_MISMATCH");
    await delay(30); // Respect the gateway's per-socket message rate limit.

    const registered = waitFor(socket, "registered");
    socket.send(JSON.stringify({ type: "register", profile: { id: authUserId, name: "Verified" } }));
    assert.equal((await registered).profile.id, authUserId);
  } finally {
    sockets.forEach(ws => ws.terminate());
    child.kill("SIGTERM");
    authServer.close();
  }
});

test("LibreTranslate is configured without a Google API key and rejects unauthenticated requests", async () => {
  const port = 22000 + Math.floor(Math.random() * 1000);
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, NODE_ENV: "test", PORT: String(port), GOOGLE_TRANSLATE_API_KEY: "" },
    stdio: "inherit"
  });
  try {
    let health = null;
    for (let i = 0; i < 40 && !health; i++) {
      try {
        const response = await fetch("http://127.0.0.1:" + port + "/health");
        if (response.ok) health = await response.json();
      } catch { await new Promise(resolve => setTimeout(resolve, 100)); }
    }
    assert.ok(health);
    assert.equal(health.translationConfigured, true);
    assert.equal(health.translationProvider, "LibreTranslate");
    const response = await fetch("http://127.0.0.1:" + port + "/translate", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ text: "Hello", target: "bn" })
    });
    assert.equal(response.status, 401);
    assert.equal((await response.json()).error, "UNAUTHORIZED");
  } finally {
    child.kill("SIGTERM");
  }
});

test("connected peers persist chat for 12 hours and can retrieve history", async () => {
  const port = 20000 + Math.floor(Math.random() * 1000);
  const stored = [];
  const store = createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    if (req.method === "POST" && req.url === "/rest/v1/chat_messages") {
      const row = JSON.parse(Buffer.concat(chunks).toString());
      row.id = randomUUID();
      stored.push(row);
      res.writeHead(201, { "content-type": "application/json" });
      row.status = "sent";
      res.end(JSON.stringify([row]));
      return;
    }
    if (req.method === "PATCH" && req.url.startsWith("/rest/v1/chat_messages?")) {
      const url = new URL(req.url, "http://localhost");
      const sender = url.searchParams.get("sender_id")?.slice(3);
      const recipient = url.searchParams.get("recipient_id")?.slice(3);
      const id = url.searchParams.get("id")?.slice(3);
      const body = JSON.parse(Buffer.concat(chunks).toString() || "{}");
      const changed = stored.filter(row => (!id || row.id === id) && (!sender || row.sender_id === sender) && (!recipient || row.recipient_id === recipient) && (url.searchParams.get("status") !== "neq.read" || row.status !== "read"));
      changed.forEach(row => Object.assign(row, body));
      res.writeHead(200, { "content-type": "application/json" });
      res.end(req.headers.prefer === "return=minimal" ? "" : JSON.stringify(changed));
      return;
    }
    if (req.method === "PATCH" && req.url.startsWith("/rest/v1/chat_messages?id=eq.")) {
      const id = decodeURIComponent(req.url.split("id=eq.")[1]);
      const body = JSON.parse(Buffer.concat(chunks).toString() || "{}");
      const row = stored.find(item => item.id === id);
      if (row) Object.assign(row, body);
      res.writeHead(204); res.end();
      return;
    }
    if (req.method === "GET" && req.url.startsWith("/rest/v1/chat_messages?")) {
      res.writeHead(200, { "content-type": "application/json" });
      res.end(JSON.stringify(stored));
      return;
    }
    res.writeHead(404); res.end();
  });
  store.listen(0, "127.0.0.1");
  await once(store, "listening");
  const storePort = store.address().port;
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: new URL("..", import.meta.url),
    env: { ...process.env, NODE_ENV: "test", PORT: String(port), SUPABASE_URL: "http://127.0.0.1:" + storePort, SUPABASE_SERVICE_ROLE_KEY: "test-service-role-key" },
    stdio: "inherit"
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
      try { ready = (await fetch("http://127.0.0.1:" + port + "/health")).ok; }
      catch { await delay(100); }
    }
    assert.equal(ready, true);
    const a = new WebSocket("ws://127.0.0.1:" + port + "/signal");
    const b = new WebSocket("ws://127.0.0.1:" + port + "/signal");
    sockets.push(a, b);
    await Promise.all([once(a, "open"), once(b, "open")]);
    const registeredA = waitFor(a, "registered");
    const registeredB = waitFor(b, "registered");
    a.send(JSON.stringify({ type: "register", profile: { id: "user-alpha-0001", name: "Alpha" } }));
    b.send(JSON.stringify({ type: "register", profile: { id: "user-bravo-0002", name: "Bravo" } }));
    await Promise.all([registeredA, registeredB]);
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
    const sent = waitFor(a, "chat-sent");
    await delay(30);
    a.send(JSON.stringify({ type: "chat", to: "user-bravo-0002", payload: { text: "hello" } }));
    const delivered = await chat;
    const acknowledgement = await sent;
    assert.equal(delivered.type, "chat");
    assert.equal(delivered.from, "user-alpha-0001");
    assert.deepEqual(delivered.payload, { text: "hello" });
    assert.equal(acknowledgement.id, delivered.id);
    assert.equal(acknowledgement.status, "delivered");
    assert.equal(stored[0].status, "delivered");
    assert.equal(stored.length, 1);
    const retentionMs = Date.parse(stored[0].expires_at) - Date.parse(stored[0].created_at);
    assert.ok(retentionMs >= 12 * 60 * 60 * 1000 - 1000 && retentionMs <= 12 * 60 * 60 * 1000 + 1000);

    const history = waitFor(b, "chat-history");
    const readReceipt = waitFor(a, "chat-read");
    await delay(30);
    b.send(JSON.stringify({ type: "chat-history", with: "user-alpha-0001" }));
    const historyEvent = await history;
    assert.equal(historyEvent.messages.length, 1);
    assert.deepEqual(historyEvent.messages[0].payload, { text: "hello" });
    const receipt = await readReceipt;
    assert.deepEqual(receipt.ids, [delivered.id]);
    assert.equal(stored[0].status, "read");
  } finally {
    sockets.forEach(ws => ws.terminate());
    child.kill("SIGTERM");
    store.close();
  }
});
