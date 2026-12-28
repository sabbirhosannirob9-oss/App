import http from "node:http";
import { randomUUID } from "node:crypto";
import { WebSocketServer, WebSocket } from "ws";
import { cert, getApps, initializeApp } from "firebase-admin/app";
import { getMessaging } from "firebase-admin/messaging";

const PORT = Number(process.env.PORT || 8787);
const MAX_MESSAGE_BYTES = 5 * 1024 * 1024;
const CHAT_RETENTION_MS = 12 * 60 * 60 * 1000;
const SUPABASE_URL = String(process.env.SUPABASE_URL || "").replace(/\/$/, "");
const SUPABASE_SERVICE_ROLE_KEY = process.env.SUPABASE_SERVICE_ROLE_KEY || "";
const LIBRETRANSLATE_URL = String(process.env.LIBRETRANSLATE_URL || "https://translate.argosopentech.com/translate").replace(/\/$/, "");
const LIBRETRANSLATE_API_KEY = process.env.LIBRETRANSLATE_API_KEY || "";
const ALLOWED_PEER_TYPES = new Set([
  "register", "push-token", "set-visibility", "app-state", "profile-update", "list-users",
  "connect-request", "connect-response", "sync-connections", "chat", "chat-history", "chat-read", "typing"
]);

const onlineUsers = new Map(); // userId -> { ws, profile, status, awaySince }
const requests = new Map();    // requestId -> { from, to, createdAt }
const connections = new Map(); // userId -> Set(peerId); RAM only.
const pushTokens = new Map(); // userId -> FCM token; RAM only.
const translationUsage = new Map(); // userId -> { windowStartedAt, count }
let firebaseMessaging = null;
try {
  const rawCredentials = process.env.FCM_SERVICE_ACCOUNT_JSON;
  if (rawCredentials) {
    const serviceAccount = JSON.parse(rawCredentials);
    const app = getApps()[0] || initializeApp({ credential: cert(serviceAccount) });
    firebaseMessaging = getMessaging(app);
  }
} catch (error) {
  console.error("FCM initialization failed:", error.message);
}

async function persistChatMessage(senderId, recipientId, payload) {
  if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) throw new Error("CHAT_STORAGE_NOT_CONFIGURED");
  const now = Date.now();
  const response = await fetch(SUPABASE_URL + "/rest/v1/chat_messages", {
    method: "POST",
    headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + SUPABASE_SERVICE_ROLE_KEY, "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({ sender_id: senderId, recipient_id: recipientId, payload, created_at: new Date(now).toISOString(), expires_at: new Date(now + CHAT_RETENTION_MS).toISOString() })
  });
  if (!response.ok) { const detail = await response.text().catch(() => ""); throw new Error("CHAT_STORAGE_FAILED_" + response.status + ": " + detail.slice(0, 200)); }
  const rows = await response.json();
  return rows[0];
}

async function updateChatMessageStatus(messageId, status) {
  if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) throw new Error("CHAT_STORAGE_NOT_CONFIGURED");
  const response = await fetch(SUPABASE_URL + "/rest/v1/chat_messages?id=eq." + encodeURIComponent(messageId), {
    method: "PATCH",
    headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + SUPABASE_SERVICE_ROLE_KEY, "Content-Type": "application/json", Prefer: "return=minimal" },
    body: JSON.stringify({ status })
  });
  if (!response.ok) throw new Error("CHAT_STATUS_FAILED_" + response.status);
}
async function markChatRead(userId, peerId) {
  if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) throw new Error("CHAT_STORAGE_NOT_CONFIGURED");
  const query = new URLSearchParams({ sender_id: "eq." + peerId, recipient_id: "eq." + userId, status: "neq.read" });
  const response = await fetch(SUPABASE_URL + "/rest/v1/chat_messages?" + query, {
    method: "PATCH",
    headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + SUPABASE_SERVICE_ROLE_KEY, "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({ status: "read" })
  });
  if (!response.ok) throw new Error("CHAT_READ_FAILED_" + response.status);
  return response.json();
}
async function loadChatHistory(userId, peerId) {
  if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) throw new Error("CHAT_STORAGE_NOT_CONFIGURED");
  const query = new URLSearchParams({
    select: "id,sender_id,recipient_id,payload,created_at,expires_at,status",
    or: "and(sender_id.eq." + userId + ",recipient_id.eq." + peerId + "),and(sender_id.eq." + peerId + ",recipient_id.eq." + userId + ")",
    expires_at: "gt." + new Date().toISOString(), order: "created_at.asc", limit: "300"
  });
  const response = await fetch(SUPABASE_URL + "/rest/v1/chat_messages?" + query, {
    headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + SUPABASE_SERVICE_ROLE_KEY }
  });
  if (!response.ok) throw new Error("CHAT_HISTORY_FAILED_" + response.status);
  return response.json();
}
async function pushUser(userId, data) {
  const token = pushTokens.get(userId);
  if (!token || !firebaseMessaging) return false;
  try {
    await firebaseMessaging.send({ token, data: Object.fromEntries(Object.entries(data).map(([k, v]) => [k, String(v)])), android: { priority: "high" } });
    return true;
  } catch (error) {
    if (["messaging/registration-token-not-registered", "messaging/invalid-registration-token"].includes(error.code)) pushTokens.delete(userId);
    console.error("FCM delivery failed:", error.code || error.message);
    return false;
  }
}

function send(ws, value) {
  if (ws?.readyState === WebSocket.OPEN) ws.send(JSON.stringify(value));
}
function sendUser(userId, value) {
  const user = onlineUsers.get(userId);
  if (user) send(user.ws, value);
}
function publicProfile(user) {
  return { id: user.profile.id, name: user.profile.name, about: user.profile.about || "", avatarUrl: user.profile.avatarUrl || "", gender: user.profile.gender || "", countryCode: user.profile.countryCode || "", countryName: user.profile.countryName || "" };
}
function visibleUsers(exceptId = "") {
  return [...onlineUsers.values()]
    .filter(user => user.profile.id !== exceptId && user.status === "online")
    .map(user => ({ ...publicProfile(user), status: user.status }));
}
function broadcastPresence() {
  for (const [id, user] of onlineUsers) {
    send(user.ws, { type: "presence-list", users: visibleUsers(id) });
  }
}
function addConnection(a, b) {
  if (!connections.has(a)) connections.set(a, new Set());
  if (!connections.has(b)) connections.set(b, new Set());
  connections.get(a).add(b);
  connections.get(b).add(a);
}
function removePeer(ws) {
  if (ws.userId) {
    const id = ws.userId;
    const current = onlineUsers.get(id);
    if (current?.ws === ws) {
      onlineUsers.delete(id);
      for (const [requestId, request] of requests) {
        if (request.from === id || request.to === id) {
          requests.delete(requestId);
          const other = request.from === id ? request.to : request.from;
          sendUser(other, { type: "connect-request-cancelled", requestId });
        }
      }
      for (const peerId of connections.get(id) || []) {
        sendUser(peerId, { type: "contact-presence", userId: id, status: "offline" });
      }
      broadcastPresence();
    }
    ws.userId = undefined;
  }

}

async function handlePeerMessage(ws, data) {
  if (data.type === "register") {
    if (ws.userId) return send(ws, { type: "error", code: "ALREADY_REGISTERED" });
    const suppliedId = String(data.profile?.id || "").trim();
    const id = process.env.NODE_ENV === "test" ? suppliedId : String(ws.authenticatedUserId || "");
    if (!id || (process.env.NODE_ENV !== "test" && suppliedId && suppliedId !== id)) {
      return send(ws, { type: "error", code: "IDENTITY_MISMATCH" });
    }
    const name = String(data.profile?.name || "").trim().slice(0, 32);
    const about = String(data.profile?.about || "").trim().slice(0, 100);
    if (!/^[a-zA-Z0-9-]{12,64}$/.test(id) || !name) {
      return send(ws, { type: "error", code: "INVALID_PROFILE" });
    }
    const old = onlineUsers.get(id);
    if (old && old.ws !== ws) {
      send(old.ws, { type: "session-replaced" });
      old.ws.close(4001, "Profile connected elsewhere");
    }
    ws.userId = id;
    const avatarUrl = String(data.profile?.avatarUrl || "").slice(0, 2048);
    const gender = String(data.profile?.gender || "").slice(0, 32);
    const countryCode = String(data.profile?.countryCode || "").toUpperCase().slice(0, 2);
    const countryName = String(data.profile?.countryName || "").slice(0, 80);
    onlineUsers.set(id, { ws, profile: { id, name, about, avatarUrl, gender, countryCode, countryName }, status: "online", awaySince: 0 });
    send(ws, { type: "registered", profile: { id, name, about }, status: "online" });
    send(ws, { type: "presence-list", users: visibleUsers(id) });
    broadcastPresence();
    return;
  }

  if (!ws.userId) return send(ws, { type: "error", code: "REGISTER_FIRST" });
  const self = onlineUsers.get(ws.userId);
  if (!self) return send(ws, { type: "error", code: "SESSION_EXPIRED" });

  if (data.type === "push-token") {
    const token = String(data.token || "").trim();
    if (token.length < 40 || token.length > 4096) return send(ws, { type: "error", code: "INVALID_PUSH_TOKEN" });
    pushTokens.set(ws.userId, token);
    return send(ws, { type: "push-token-saved" });
  }

  if (data.type === "set-visibility" || data.type === "app-state") {
    const nextStatus = data.type === "set-visibility" ? (data.online === true ? "online" : "away") : (data.status === "online" ? "online" : "away");
    if (self.status !== nextStatus) {
      self.status = nextStatus;
      self.awaySince = nextStatus === "away" ? Date.now() : 0;
      for (const peerId of connections.get(ws.userId) || []) sendUser(peerId, { type: "contact-presence", userId: ws.userId, status: nextStatus });
      broadcastPresence();
    }
    send(ws, { type: "presence-updated", status: self.status });
    return;
  }

  if (data.type === "profile-update") {
    const name = String(data.profile?.name || "").trim().slice(0, 32);
    if (!name) return send(ws, { type: "error", code: "INVALID_PROFILE" });
    self.profile.name = name;
    self.profile.about = String(data.profile?.about || "").trim().slice(0, 100);
    self.profile.avatarUrl = String(data.profile?.avatarUrl || "").slice(0, 2048);
    self.profile.gender = String(data.profile?.gender || "").slice(0, 32);
    self.profile.countryCode = String(data.profile?.countryCode || "").toUpperCase().slice(0, 2);
    self.profile.countryName = String(data.profile?.countryName || "").slice(0, 80);
    broadcastPresence();
    return send(ws, { type: "profile-updated" });
  }

  if (data.type === "list-users") {
    return send(ws, { type: "presence-list", users: visibleUsers(ws.userId) });
  }

  if (data.type === "sync-connections") {
    const ids = Array.isArray(data.userIds) ? data.userIds.slice(0, 500) : [];
    for (const peerId of ids) {
      if (typeof peerId === "string" && peerId !== ws.userId && onlineUsers.has(peerId)) {
        addConnection(ws.userId, peerId);
      }
    }
    return send(ws, { type: "connections-synced", count: ids.length });
  }

  if (data.type === "connect-request") {
    const to = String(data.to || "");
    const target = onlineUsers.get(to);
    if (!target || target.status !== "online" || to === ws.userId) {
      return send(ws, { type: "connect-request-failed", to, reason: "USER_UNAVAILABLE" });
    }
    const alreadyConnected = connections.get(ws.userId)?.has(to);
    if (alreadyConnected) return send(ws, { type: "connection-established", user: publicProfile(target) });
    const duplicate = [...requests.values()].find(r => r.from === ws.userId && r.to === to);
    if (duplicate) return send(ws, { type: "connect-request-sent", requestId: duplicate.id, to });
    const requestId = randomUUID();
    requests.set(requestId, { id: requestId, from: ws.userId, to, createdAt: Date.now() });
    send(target.ws, { type: "incoming-connect-request", requestId, user: publicProfile(self) });
    void pushUser(to, { kind: "connection", title: "Connection request", body: `${self.profile.name} wants to connect` });
    return send(ws, { type: "connect-request-sent", requestId, to });
  }

  if (data.type === "connect-response") {
    const requestId = String(data.requestId || "");
    const request = requests.get(requestId);
    if (!request || request.to !== ws.userId) {
      return send(ws, { type: "error", code: "REQUEST_NOT_FOUND" });
    }
    requests.delete(requestId);
    const requester = onlineUsers.get(request.from);
    if (data.accept === true && requester) {
      addConnection(request.from, ws.userId);
      send(ws, { type: "connection-established", user: publicProfile(requester) });
      send(requester.ws, { type: "connection-established", user: publicProfile(self) });
    } else {
      send(ws, { type: "connect-request-declined", requestId });
      sendUser(request.from, { type: "connect-request-declined", requestId, userId: ws.userId });
    }
    return;
  }

  if (data.type === "chat-history") {
    const peerId = String(data.with || "");
    if (!connections.get(ws.userId)?.has(peerId)) return send(ws, { type: "error", code: "NOT_CONNECTED" });
    try {
      const readRows = await markChatRead(ws.userId, peerId);
      const messages = await loadChatHistory(ws.userId, peerId);
      if (readRows.length) sendUser(peerId, { type: "chat-read", ids: readRows.map(row => row.id), by: ws.userId });
      send(ws, { type: "chat-history", with: peerId, messages: messages.map(row => ({ ...row, status: row.status || "sent" })) });
    } catch (error) {
      console.error("Chat history load failed:", error.message);
      send(ws, { type: "error", code: error.message.startsWith("CHAT_STORAGE_NOT_CONFIGURED") ? "CHAT_STORAGE_NOT_CONFIGURED" : "CHAT_HISTORY_FAILED" });
    }
    return;
  }

  if (data.type === "chat") {
    const to = String(data.to || "");
    if (!connections.get(ws.userId)?.has(to)) return send(ws, { type: "error", code: "NOT_CONNECTED" });
    const payload = data.payload && typeof data.payload === "object" ? data.payload : {};
    const text = String(payload.text || "");
    const attachment = payload.attachment;
    if (text.length > 4000 || (attachment && (typeof attachment.base64 !== "string" || attachment.base64.length > 4500000))) return send(ws, { type: "error", code: "MESSAGE_TOO_LARGE" });
    if (!text.trim() && !attachment) return send(ws, { type: "error", code: "EMPTY_MESSAGE" });
    try {
      const row = await persistChatMessage(ws.userId, to, payload);
      const event = { type: "chat", id: row.id, from: ws.userId, payload: row.payload, createdAt: row.created_at, expiresAt: row.expires_at, status: "sent" };
      const recipient = onlineUsers.get(to);
      if (recipient) {
        await updateChatMessageStatus(row.id, "delivered");
        event.status = "delivered";
        send(recipient.ws, event);
        send(ws, { type: "chat-delivered", id: row.id, to });
      }
      send(ws, { type: "chat-sent", id: row.id, to, payload: row.payload, createdAt: row.created_at, expiresAt: row.expires_at, status: event.status });
      if (!recipient) void pushUser(to, { kind: "message", title: "New message", body: "Message from " + self.profile.name });
    } catch (error) {
      console.error("Chat persistence failed:", error.message);
      send(ws, { type: "error", code: error.message.startsWith("CHAT_STORAGE_NOT_CONFIGURED") ? "CHAT_STORAGE_NOT_CONFIGURED" : "CHAT_SEND_FAILED" });
    }
    return;
  }
  if (data.type === "chat-read") {
    const peerId = String(data.to || "");
    if (!connections.get(ws.userId)?.has(peerId)) return send(ws, { type: "error", code: "NOT_CONNECTED" });
    try {
      const rows = await markChatRead(ws.userId, peerId);
      if (rows.length) sendUser(peerId, { type: "chat-read", ids: rows.map(row => row.id), by: ws.userId });
      send(ws, { type: "chat-read-ack", with: peerId, count: rows.length });
    } catch (error) {
      console.error("Chat read receipt failed:", error.message);
      send(ws, { type: "error", code: "CHAT_READ_FAILED" });
    }
    return;
  }
  if (["typing"].includes(data.type)) {
    const to = String(data.to || "");
    if (!connections.get(ws.userId)?.has(to)) {
      return send(ws, { type: "error", code: "NOT_CONNECTED" });
    }
    const target = onlineUsers.get(to);
    if (!target) return send(ws, { type: "peer-offline", userId: to });
    send(target.ws, { type: data.type, from: ws.userId, payload: data.payload ?? null });
    if (data.type === "chat") void pushUser(to, { kind: "message", title: "New message", body: `Message from ${self.profile.name}` });
    return;
  }
}

const server = http.createServer(async (req, res) => {
  if (req.url === "/translate" && req.method === "POST") {
    res.setHeader("content-type", "application/json");
    res.setHeader("cache-control", "no-store");
    const authorization = String(req.headers.authorization || "");
    const accessToken = authorization.startsWith("Bearer ") ? authorization.slice(7).trim() : "";
    if (!accessToken || !SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) {
      res.writeHead(401); res.end(JSON.stringify({ error: "UNAUTHORIZED" })); return;
    }
    let userId = "";
    try {
      const verified = await fetch(SUPABASE_URL + "/auth/v1/user", {
        headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + accessToken }
      });
      if (!verified.ok) throw new Error("Invalid token");
      userId = String((await verified.json()).id || "");
      if (!userId) throw new Error("Missing user id");
    } catch {
      res.writeHead(401); res.end(JSON.stringify({ error: "UNAUTHORIZED" })); return;
    }
    const now = Date.now();
    const usage = translationUsage.get(userId) || { windowStartedAt: now, count: 0 };
    if (now - usage.windowStartedAt >= 60000) { usage.windowStartedAt = now; usage.count = 0; }
    usage.count += 1;
    translationUsage.set(userId, usage);
    if (usage.count > 30) {
      res.writeHead(429); res.end(JSON.stringify({ error: "TRANSLATION_RATE_LIMIT" })); return;
    }
    try {
      let raw = "";
      for await (const chunk of req) {
        raw += chunk.toString();
        if (raw.length > 12000) { res.writeHead(413); res.end(JSON.stringify({ error: "TEXT_TOO_LONG" })); return; }
      }
      const input = JSON.parse(raw || "{}");
      const text = String(input.text || "").trim();
      const target = String(input.target || "").toLowerCase().split("-")[0];
      if (!text || text.length > 3000 || !/^[a-z]{2,3}$/i.test(target)) {
        res.writeHead(400); res.end(JSON.stringify({ error: "INVALID_TRANSLATION_REQUEST" })); return;
      }
      const body = { q: text, source: "auto", target, format: "text" };
      if (LIBRETRANSLATE_API_KEY) body.api_key = LIBRETRANSLATE_API_KEY;
      const provider = await fetch(LIBRETRANSLATE_URL, {
        method: "POST",
        headers: { "content-type": "application/json", accept: "application/json" },
        body: JSON.stringify(body),
        signal: AbortSignal.timeout(15000)
      });
      const result = await provider.json().catch(() => ({}));
      const translated = result?.translatedText;
      if (!provider.ok || typeof translated !== "string" || !translated.trim()) {
        res.writeHead(502); res.end(JSON.stringify({ error: "TRANSLATION_UNAVAILABLE" })); return;
      }
      res.writeHead(200); res.end(JSON.stringify({ translatedText: translated, target }));
    } catch {
      res.writeHead(502); res.end(JSON.stringify({ error: "TRANSLATION_UNAVAILABLE" }));
    }
    return;
  }
  if (req.url === "/health") {
    res.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
    res.end(JSON.stringify({
      ok: true, service: "ephemeral-signaling",
      online: [...onlineUsers.values()].filter(user => user.status === "online").length,
      pushConfigured: Boolean(firebaseMessaging),
      chatStorageConfigured: Boolean(SUPABASE_URL && SUPABASE_SERVICE_ROLE_KEY),
      chatRetentionHours: 12,
      translationConfigured: Boolean(LIBRETRANSLATE_URL),
      translationProvider: "LibreTranslate",
    }));
    return;
  }
  res.writeHead(404);
  res.end();
});

const wss = new WebSocketServer({
  noServer: true,
  maxPayload: MAX_MESSAGE_BYTES,
  perMessageDeflate: false
});

server.on("upgrade", async (req, socket, head) => {
  if (req.url !== "/signal") {
    socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
    socket.destroy();
    return;
  }
  let authenticatedUserId = "";
  if (process.env.NODE_ENV === "test") {
    // Isolated test-only identity mode; never enabled by the Render service.
    authenticatedUserId = "test-mode";
  } else {
    const authorization = String(req.headers.authorization || "");
    const token = authorization.startsWith("Bearer ") ? authorization.slice(7).trim() : "";
    if (!token || !SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) {
      socket.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n");
      socket.destroy();
      return;
    }
    try {
      const authResponse = await fetch(SUPABASE_URL + "/auth/v1/user", {
        headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: "Bearer " + token }
      });
      if (!authResponse.ok) throw new Error("Invalid Supabase access token");
      const authUser = await authResponse.json();
      authenticatedUserId = String(authUser.id || "");
      if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(authenticatedUserId)) {
        throw new Error("Invalid authenticated user id");
      }
    } catch {
      socket.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n");
      socket.destroy();
      return;
    }
  }
  req.authenticatedUserId = authenticatedUserId;
  wss.handleUpgrade(req, socket, head, ws => wss.emit("connection", ws, req));
});

wss.on("connection", (ws, req) => {
  ws.authenticatedUserId = req.authenticatedUserId || "";
  ws.isAlive = true;
  ws.lastMessageAt = 0;
  ws.on("pong", () => { ws.isAlive = true; });

  ws.on("message", raw => {
    const now = Date.now();
    if (now - ws.lastMessageAt < 20) {
      send(ws, { type: "error", code: "RATE_LIMIT", message: "Please slow down." });
      return;
    }
    ws.lastMessageAt = now;

    let data;
    try { data = JSON.parse(raw.toString()); } catch {
      send(ws, { type: "error", code: "BAD_JSON" });
      return;
    }
    if (!data || typeof data.type !== "string") return send(ws, { type: "error", code: "BAD_MESSAGE" });

    if (ALLOWED_PEER_TYPES.has(data.type)) { void handlePeerMessage(ws, data).catch(error => { console.error("Peer message failed:", error.message); send(ws, { type: "error", code: "SERVER_ERROR" }); }); return; }

    send(ws, { type: "error", code: "UNSUPPORTED_TYPE" });
  });

  ws.on("close", () => removePeer(ws));
  ws.on("error", () => removePeer(ws));
});

const heartbeat = setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.isAlive) { ws.terminate(); continue; }
    ws.isAlive = false;
    ws.ping();
  }
}, 30000);
heartbeat.unref();

server.listen(PORT, "0.0.0.0", () => {
  console.log(`Ephemeral signaling server listening on ${PORT}`);
});

function shutdown() {
  clearInterval(heartbeat);
  for (const ws of wss.clients) ws.close(1001, "Server shutting down");
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(1), 5000).unref();
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
