-- Nexa Connect public profile fields only. No SQL functions, RPCs or triggers.
create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null default '',
  about text not null default '',
  avatar_url text not null default '',
  gender text not null default '',
  age integer not null default 18,
  is_discoverable boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- Keep older installations compatible with the Android profile API.
alter table public.profiles add column if not exists display_name text not null default '';
alter table public.profiles add column if not exists about text not null default '';
alter table public.profiles add column if not exists avatar_url text not null default '';
alter table public.profiles add column if not exists gender text not null default '';
alter table public.profiles add column if not exists age integer not null default 18;
alter table public.profiles add column if not exists is_discoverable boolean not null default true;
alter table public.profiles add column if not exists gender_verified boolean not null default false;
alter table public.profiles add column if not exists location_verified boolean not null default false;
alter table public.profiles add column if not exists country_code text not null default '';
alter table public.profiles add column if not exists country_name text not null default '';
alter table public.profiles drop constraint if exists profiles_age_adult_check;
alter table public.profiles add constraint profiles_age_adult_check check (age >= 18) not valid;

-- Verification flags are moderator-controlled; ordinary users cannot set them.
revoke update on public.profiles from authenticated;
grant update (display_name, about, avatar_url, gender, age, is_discoverable, country_code, country_name, location_verified) on public.profiles to authenticated;

alter table public.profiles enable row level security;

-- Remove the legacy timestamp trigger/function from the earlier schema version.
drop trigger if exists profiles_updated_at on public.profiles;
drop function if exists public.set_profile_updated_at();

drop policy if exists "Users can read own profile" on public.profiles;
drop policy if exists "Users can insert own profile" on public.profiles;
drop policy if exists "Users can update own profile" on public.profiles;
drop policy if exists "Discoverable profiles visible to signed-in users" on public.profiles;

create policy "Users can read own profile"
  on public.profiles for select to authenticated
  using (auth.uid() = id);

create policy "Discoverable profiles visible to signed-in users"
  on public.profiles for select to authenticated
  using (is_discoverable = true);

create policy "Users can insert own profile"
  on public.profiles for insert to authenticated
  with check (auth.uid() = id);

create policy "Users can update own profile"
  on public.profiles for update to authenticated
  using (auth.uid() = id)
  with check (auth.uid() = id);

grant select on public.profiles to authenticated;
revoke insert on public.profiles from authenticated;
grant insert (id, display_name, about, avatar_url, gender, age, is_discoverable, country_code, country_name) on public.profiles to authenticated;
revoke update on public.profiles from authenticated;
grant update (display_name, about, avatar_url, gender, age, is_discoverable, country_code, country_name, location_verified) on public.profiles to authenticated;

-- Public avatar reads; uploads and replacements are limited to the owner's UUID folder.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('nexa-avatars', 'nexa-avatars', true, 3145728, array['image/jpeg','image/png','image/webp'])
on conflict (id) do update set public = true, file_size_limit = 3145728,
  allowed_mime_types = array['image/jpeg','image/png','image/webp'];

drop policy if exists "Nexa avatars are publicly readable" on storage.objects;
drop policy if exists "Users upload own Nexa avatar" on storage.objects;
drop policy if exists "Users update own Nexa avatar" on storage.objects;
drop policy if exists "Users delete own Nexa avatar" on storage.objects;

create policy "Nexa avatars are publicly readable"
  on storage.objects for select to public
  using (bucket_id = 'nexa-avatars');

create policy "Users upload own Nexa avatar"
  on storage.objects for insert to authenticated
  with check (bucket_id = 'nexa-avatars' and name like auth.uid()::text || '/%');

create policy "Users update own Nexa avatar"
  on storage.objects for update to authenticated
  using (bucket_id = 'nexa-avatars' and name like auth.uid()::text || '/%')
  with check (bucket_id = 'nexa-avatars' and name like auth.uid()::text || '/%');

create policy "Users delete own Nexa avatar"
  on storage.objects for delete to authenticated
  using (bucket_id = 'nexa-avatars' and name like auth.uid()::text || '/%');


-- Temporary private chat: server-side retention is strictly limited to 12 hours.
-- Message payload may contain text or base64-encoded attachments. Never put call media here.
create table if not exists public.chat_messages (
  id uuid primary key default gen_random_uuid(),
  sender_id text not null,
  recipient_id text not null,
  payload jsonb not null,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '12 hours'),
  status text not null default 'sent' check (status in ('sent','delivered','read')),
  constraint chat_messages_distinct_peers check (sender_id <> recipient_id),
  constraint chat_messages_max_retention check (expires_at <= created_at + interval '12 hours')
);

alter table public.chat_messages add column if not exists status text not null default 'sent';
alter table public.chat_messages drop constraint if exists chat_messages_status_check;
alter table public.chat_messages add constraint chat_messages_status_check check (status in ('sent','delivered','read'));

create index if not exists chat_messages_pair_expiry_idx
  on public.chat_messages (sender_id, recipient_id, expires_at);
create index if not exists chat_messages_expiry_idx
  on public.chat_messages (expires_at);

alter table public.chat_messages enable row level security;
-- No client policies or grants: only the Render signaling service's service-role key can access chat rows.
revoke all on public.chat_messages from anon, authenticated;
grant all on public.chat_messages to service_role;

-- Supabase pg_cron removes expired message rows every minute; no custom SQL function or trigger is used.
create extension if not exists pg_cron with schema pg_catalog;
select cron.unschedule(jobid)
  from cron.job
  where jobname = 'nexa-delete-expired-chat';
select cron.schedule(
  'nexa-delete-expired-chat',
  '* * * * *',
  'delete from public.chat_messages where expires_at <= now()'
);

-- Private verification requests. A verified badge is granted only after a moderator
-- changes status to 'approved' using a trusted admin/service-role session.
create table if not exists public.profile_verification_requests (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  verification_type text not null check (verification_type in ('gender','location')),
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  evidence_path text not null default '',
  evidence jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewer_note text
);
create index if not exists profile_verification_user_created_idx
  on public.profile_verification_requests(user_id, created_at desc);
create unique index if not exists profile_verification_one_pending_idx
  on public.profile_verification_requests(user_id, verification_type)
  where status = 'pending';
alter table public.profile_verification_requests enable row level security;
drop policy if exists "Users read own verification requests" on public.profile_verification_requests;
drop policy if exists "Users submit own verification requests" on public.profile_verification_requests;
create policy "Users read own verification requests"
  on public.profile_verification_requests for select to authenticated
  using (auth.uid() = user_id);
create policy "Users submit own verification requests"
  on public.profile_verification_requests for insert to authenticated
  with check (auth.uid() = user_id and status = 'pending' and reviewed_at is null and reviewer_note is null);
revoke all on public.profile_verification_requests from anon;
revoke update, delete on public.profile_verification_requests from authenticated;
grant select, insert on public.profile_verification_requests to authenticated;
grant all on public.profile_verification_requests to service_role;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('nexa-verification', 'nexa-verification', false, 5242880,
  array['image/jpeg','image/png','image/webp'])
on conflict (id) do update set public = false, file_size_limit = 5242880,
  allowed_mime_types = array['image/jpeg','image/png','image/webp'];
drop policy if exists "Users upload own Nexa verification evidence" on storage.objects;
drop policy if exists "Users read own Nexa verification evidence" on storage.objects;
drop policy if exists "Users delete own Nexa verification evidence" on storage.objects;
create policy "Users upload own Nexa verification evidence"
  on storage.objects for insert to authenticated
  with check (bucket_id = 'nexa-verification' and name like auth.uid()::text || '/%');
create policy "Users read own Nexa verification evidence"
  on storage.objects for select to authenticated
  using (bucket_id = 'nexa-verification' and name like auth.uid()::text || '/%');
create policy "Users delete own Nexa verification evidence"
  on storage.objects for delete to authenticated
  using (bucket_id = 'nexa-verification' and name like auth.uid()::text || '/%');
