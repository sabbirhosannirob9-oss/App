# Nexa Chat — Database-free P2P Messenger

Native Kotlin + Jetpack Compose Android messenger. The former AI demo is being replaced.

## Product rules
- No AI features.
- No database and no permanent message, image, voice-note, or call-history storage.
- Messages and media are session-only and are discarded when the app session ends.
- WebRTC is used for peer-to-peer audio/video and data transfer.
- A lightweight signaling service is required to exchange WebRTC connection metadata. It must keep data in memory only and must not persist message/media payloads.
- STUN/TURN may be required for reliable connections. TURN relays encrypted traffic when direct P2P is unavailable; it is not permanent storage.

## Android
- Package: `com.nexa.ai`
- Min SDK 23 (Android 6.0); Android 10 supported.
- Runtime camera/microphone permissions are requested only when the user starts the relevant feature.
- OkHttp is used for signaling transport; WebRTC for peer connections.

## Privacy behavior
- Android backup is disabled.
- No chat persistence is implemented.
- No message or media payload is sent to a database/storage bucket.
- The signaling server should only relay ephemeral signaling events and must not log payloads.

## Current implementation status
The repository is being migrated in stages. A polished native UI is not the same as a connected messenger: live chat, media transfer, calling, identity verification, push delivery, and TURN configuration must each be implemented and tested before they are described as working.

## Planned architecture
Android client -> WebSocket signaling relay (in-memory only) -> WebRTC peer connection.
No Supabase, Firebase Database, or object storage is required. Optional push notifications would need a separate provider and cannot deliver offline messages without an online delivery mechanism.

## Ephemeral signaling server
The Node.js WebSocket relay lives in `signaling/`.
- Run locally: `cd signaling && npm install && npm test && npm start`
- WebSocket endpoint: `/signal`; health endpoint: `/health`.
- Rooms accept exactly two connected peers. Room identifiers are temporary rendezvous codes, not accounts.
- The relay forwards only offer/answer/ICE/bye signaling messages in RAM. It does not store chat, photos, audio, or call history.
- Deploy the `signaling/` directory as a Node.js service (Node 20+), set the start command to `npm start`, and expose its HTTPS/WSS URL to the Android client.
- Use a separate TURN provider/server for networks where direct ICE connectivity fails. Do not expose TURN credentials in a public repository; use short-lived credentials from a server-side secret.

## Current milestone
Milestone 1 adds the in-memory signaling relay and its automated two-peer test. The Android UI is not connected to this relay yet; that is the next client integration task. No production call/chat feature should be considered live until two physical devices pass end-to-end tests.
