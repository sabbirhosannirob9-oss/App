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

## Verification review (manual approval required)

The app submits gender-document and approximate-location requests to the private `profile_verification_requests` table. Uploaded gender evidence is stored in the private `nexa-verification` bucket. The app never marks a request verified by itself; users cannot update verification flags.

Review requests only from a trusted moderator session or the Supabase SQL Editor (service-role access). Inspect the private evidence in Storage, then approve or reject the request. For approval, update both the request and the corresponding profile flag:

```sql
-- Replace the UUID with the request id after reviewing the evidence.
update public.profile_verification_requests
set status = 'approved', reviewed_at = now(), reviewer_note = 'Reviewed'
where id = 'REQUEST_UUID';

-- Set exactly one flag according to verification_type.
update public.profiles
set gender_verified = true
where id = (select user_id from public.profile_verification_requests where id = 'REQUEST_UUID')
  and (select verification_type from public.profile_verification_requests where id = 'REQUEST_UUID') = 'gender';

update public.profiles
set location_verified = true
where id = (select user_id from public.profile_verification_requests where id = 'REQUEST_UUID')
  and (select verification_type from public.profile_verification_requests where id = 'REQUEST_UUID') = 'location';
```

For rejection, set `status = 'rejected'`, `reviewed_at = now()`, and a short non-sensitive `reviewer_note`; keep the matching profile flag false. Remove uploaded evidence from the private bucket after review according to the moderation retention policy. Never publish identity documents or precise location coordinates.
