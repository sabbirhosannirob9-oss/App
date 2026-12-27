# Nexa Connect signaling deployment

The signaling process keeps active profiles, connection state, and FCM device tokens in memory. Chat text, images, voice messages, and files are stored in Supabase for a maximum of 12 hours. Voice and video calling are disabled; call signaling and call media are not used.

## Deploy on Render

1. Create a new Blueprint from this GitHub repository.
2. Select the repository `sabbirhosannirob9-oss/App` and branch `main`.
3. Render reads the root `render.yaml` and creates the `nexa-connect-signaling` web service.
4. Set `SUPABASE_SERVICE_ROLE_KEY` in Render to the Supabase project's service-role secret. Keep it only in Render's secret environment settings; never commit it or put it in the Android app.
5. Voice and video calling are disabled. No TURN server or TURN credentials are required; text chat, image/file sharing, and voice messages use the signaling service.
6. Run the updated `supabase/schema.sql` in the Supabase SQL Editor. It creates the private chat table and schedules deletion of expired messages every minute using `pg_cron`.
7. Set `FCM_SERVICE_ACCOUNT_JSON` to the Firebase Admin SDK service-account JSON if push notifications are required. Keep it in Render secrets only.
8. Deploy and wait for the service health check to pass. `/health` should report `chatStorageConfigured: true` and `chatRetentionHours: 12`.
9. Copy the service URL and use `wss://YOUR-SERVICE.onrender.com/signal` as the app's signaling URL.

## Create the Firebase service-account key

In Firebase Console, open Project settings -> Service accounts -> Firebase Admin SDK -> Generate new private key. Download the JSON file, open it locally, and paste its complete contents into Render's `FCM_SERVICE_ACCOUNT_JSON` environment variable. Do not upload this private key to GitHub or the Android app.

The Android app uses `app/google-services.json`, which is the client configuration file and is not the Admin SDK private key.

## Push notification behavior and limits

- The Android app registers its FCM token after its WebSocket profile registration.
- The signaling server keeps the token in RAM only. It is lost when the server restarts; devices register again when they reconnect.
- Push data contains notification type and generic sender information only; it does not contain chat text or media.
- Chat messages and attachment payloads are retained for 12 hours from creation. Supabase `pg_cron` removes expired rows every minute; the app also filters out expired rows when loading history.
- Text and attachment messages are persisted before delivery, so a recipient can retrieve them from chat history after reconnecting, provided the SQL migration and Render secret are configured.
- Voice/video calls and TURN signaling are not part of this build. No call history is collected.
- The health response includes `pushConfigured: true` only when the Admin SDK credential loaded successfully. TURN configuration is not used because voice/video calls have been removed.
