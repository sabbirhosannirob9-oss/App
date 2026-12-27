# Nexa Connect signaling deployment

The signaling process keeps active profiles, connection state, and FCM device tokens in memory only. It does not persist chat text, images, voice messages, or call media.

## Deploy on Render

1. Create a new Blueprint from this GitHub repository.
2. Select the repository `sabbirhosannirob9-oss/App` and branch `main`.
3. Render reads the root `render.yaml` and creates the `nexa-connect-signaling` web service.
4. Set the environment variable `FCM_SERVICE_ACCOUNT_JSON` to the complete JSON contents of a Firebase service-account key. Keep this value in Render's secret environment settings only; never commit the service-account key.
5. Deploy and wait for the service health check to pass.
6. Copy the service URL and use `wss://YOUR-SERVICE.onrender.com/signal` as the app's signaling URL. The health endpoint is `https://YOUR-SERVICE.onrender.com/health`.

## Create the Firebase service-account key

In Firebase Console, open Project settings -> Service accounts -> Firebase Admin SDK -> Generate new private key. Download the JSON file, open it locally, and paste its complete contents into Render's `FCM_SERVICE_ACCOUNT_JSON` environment variable. Do not upload this private key to GitHub or the Android app.

The Android app uses `app/google-services.json`, which is the client configuration file and is not the Admin SDK private key.

## Push notification behavior and limits

- The Android app registers its FCM token after its WebSocket profile registration.
- The signaling server keeps the token in RAM only. It is lost when the server restarts; devices register again when they reconnect.
- Push data contains notification type and generic sender information only; it does not contain chat text or media.
- The server does not queue or store offline messages. A push notification cannot retrieve a message that was not delivered live.
- Reliable incoming-call acceptance while the app is force-stopped/background-restricted still requires Android foreground call handling and a live signaling session; FCM notification alone does not establish a WebRTC call.
- The health response includes `pushConfigured: true` only when the Admin SDK credential loaded successfully.
