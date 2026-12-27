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

alter table public.profiles add column if not exists avatar_url text not null default '';
alter table public.profiles add column if not exists gender text not null default '';
alter table public.profiles add column if not exists age integer not null default 18;
alter table public.profiles add column if not exists is_discoverable boolean not null default true;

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

grant select, insert, update on public.profiles to authenticated;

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
