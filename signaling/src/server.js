import http from "node:http";
import { WebSocketServer, WebSocket } from "ws";

const PORT = Number(process.env.PORT || 8787);
const MAX_ROOM_SIZE = 2;
const MAX_MESSAGE_BYTES = 64 * 1024;
const ROOM_RE = /^[A-Z0-9]{6,10}$/;
const ALLOWED_TYPES = new Set(["offer", "answer", "ice", "bye"]);

const rooms = new Map(); // In-memory only. Never write room contents to disk.

function send(ws, value) {
  if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(value));
}

function removePeer(ws) {
  const roomId = ws.roomId;
  if (!roomId) return;
  const room = rooms.get(roomId);
  if (room) {
    room.delete(ws);
    for (const peer of room) send(peer, { type: "peer-left" });
    if (room.size === 0) rooms.delete(roomId);
  }
  ws.roomId = undefined;
}

const server = http.createServer((req, res) => {
  if (req.url === "/health") {
    res.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
    res.end(JSON.stringify({ ok: true, service: "ephemeral-signaling", rooms: rooms.size }));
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

server.on("upgrade", (req, socket, head) => {
  if (req.url !== "/signal") {
    socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
    socket.destroy();
    return;
  }
  wss.handleUpgrade(req, socket, head, ws => wss.emit("connection", ws, req));
});

wss.on("connection", ws => {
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

    if (data.type === "join") {
      if (ws.roomId) return send(ws, { type: "error", code: "ALREADY_JOINED" });
      const roomId = String(data.room || "").toUpperCase();
      if (!ROOM_RE.test(roomId)) return send(ws, { type: "error", code: "BAD_ROOM" });
      let room = rooms.get(roomId);
      if (!room) { room = new Set(); rooms.set(roomId, room); }
      if (room.size >= MAX_ROOM_SIZE) return send(ws, { type: "error", code: "ROOM_FULL" });
      ws.roomId = roomId;
      room.add(ws);
      send(ws, { type: "joined", peers: room.size - 1 });
      if (room.size === 2) {
        for (const peer of room) if (peer !== ws) send(peer, { type: "peer-joined" });
      }
      return;
    }

    if (!ws.roomId) return send(ws, { type: "error", code: "JOIN_FIRST" });
    if (!ALLOWED_TYPES.has(data.type)) return send(ws, { type: "error", code: "UNSUPPORTED_TYPE" });
    const room = rooms.get(ws.roomId);
    if (!room) return removePeer(ws);
    for (const peer of room) {
      if (peer !== ws) send(peer, { type: data.type, payload: data.payload ?? null });
    }
    if (data.type === "bye") removePeer(ws);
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
