-- ChatFriends 0001: extensions, tables, indexes, helper functions.

create extension if not exists postgis;
create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------------
-- Core identity (phone/email stay in auth.users and are never copied here)
-- ---------------------------------------------------------------------------
create table public.users (
  id              uuid primary key references auth.users (id) on delete cascade,
  date_of_birth   date not null,
  account_status  text not null default 'active'
                  check (account_status in ('active', 'suspended', 'banned', 'deleted')),
  verified        boolean not null default false,
  created_at      timestamptz not null default now(),
  last_login_at   timestamptz
);

-- 18+ only (a CHECK cannot use current_date safely, so use a trigger).
create or replace function public.enforce_adult_dob()
returns trigger
language plpgsql
as $$
begin
  if new.date_of_birth > (current_date - interval '18 years')::date then
    raise exception 'ChatFriends is 18+ only' using errcode = '23514';
  end if;
  return new;
end;
$$;

create trigger users_enforce_adult
  before insert or update of date_of_birth on public.users
  for each row execute function public.enforce_adult_dob();

create table public.profiles (
  user_id            uuid primary key references public.users (id) on delete cascade,
  display_name       text not null check (char_length(display_name) between 1 and 60),
  bio                text check (char_length(bio) <= 500),
  photo_url          text,
  gender             text check (char_length(gender) <= 32),
  city               text,
  country            text,
  profile_visibility text not null default 'connections_only'
                     check (profile_visibility in ('connections_only', 'hidden')),
  verified_status    text not null default 'unverified'
                     check (verified_status in ('unverified', 'pending', 'verified', 'rejected'))
);

create table public.user_intents (
  id          uuid primary key default gen_random_uuid(),
  user_id     uuid not null references public.users (id) on delete cascade,
  intent_type text not null
              check (intent_type in ('FRIENDSHIP', 'DATING', 'NETWORKING',
                                     'ACTIVITY_PARTNER', 'TRAVEL_BUDDY', 'CASUAL_CHAT')),
  is_active   boolean not null default true,
  unique (user_id, intent_type)
);

-- DATING intent requires the verification flag.
create or replace function public.enforce_dating_verified()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if new.intent_type = 'DATING' and new.is_active
     and not exists (select 1 from public.users u where u.id = new.user_id and u.verified) then
    raise exception 'DATING intent requires a verified account' using errcode = '42501';
  end if;
  return new;
end;
$$;

create trigger user_intents_dating_requires_verified
  before insert or update on public.user_intents
  for each row execute function public.enforce_dating_verified();

create table public.interests (
  id   uuid primary key default gen_random_uuid(),
  name text not null unique
);

create table public.user_interests (
  user_id     uuid not null references public.users (id) on delete cascade,
  interest_id uuid not null references public.interests (id) on delete cascade,
  primary key (user_id, interest_id)
);

create table public.discovery_preferences (
  user_id                   uuid primary key references public.users (id) on delete cascade,
  discovery_mode            text not null default 'nearby',
  search_radius             int  not null default 5000 check (search_radius between 100 and 50000),
  preferred_languages       text[] not null default '{}',
  preferred_age_min         int  not null default 18 check (preferred_age_min >= 18),
  preferred_age_max         int  not null default 99,
  preferred_genders         text[] not null default '{}',
  online_discovery_enabled  boolean not null default true,
  offline_discovery_enabled boolean not null default true,
  check (preferred_age_min <= preferred_age_max)
);

-- ---------------------------------------------------------------------------
-- Presence / discovery
-- ---------------------------------------------------------------------------
create table public.presence (
  user_id              uuid primary key references public.users (id) on delete cascade,
  approximate_location geography(Point, 4326),
  geohash              text,
  availability_status  text not null default 'available'
                       check (availability_status in ('available', 'busy', 'invisible')),
  last_seen_at         timestamptz not null default now(),
  expires_at           timestamptz not null default now() + interval '30 minutes'
);

create table public.discovery_sessions (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid not null references public.users (id) on delete cascade,
  discovery_type text not null check (discovery_type in ('nearby', 'destination', 'random')),
  started_at     timestamptz not null default now(),
  ended_at       timestamptz
);

-- Random-match waiting room; service-role only (no client policies).
create table public.match_queue (
  user_id    uuid primary key references public.users (id) on delete cascade,
  joined_at  timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '5 minutes'
);

-- ---------------------------------------------------------------------------
-- Chat
-- ---------------------------------------------------------------------------
create table public.chat_rooms (
  id             uuid primary key default gen_random_uuid(),
  chat_type      text not null default 'temporary' check (chat_type in ('temporary', 'permanent')),
  discovery_type text check (discovery_type in ('nearby', 'destination', 'random')),
  status         text not null default 'open' check (status in ('open', 'closed')),
  created_at     timestamptz not null default now(),
  expires_at     timestamptz
);

create table public.chat_participants (
  chat_id             uuid not null references public.chat_rooms (id) on delete cascade,
  user_id             uuid not null references public.users (id) on delete cascade,
  temporary_alias     text not null,
  joined_at           timestamptz not null default now(),
  profile_revealed_at timestamptz,
  participant_status  text not null default 'active' check (participant_status in ('active', 'left', 'removed')),
  primary key (chat_id, user_id)
);

create table public.messages (
  id             uuid primary key default gen_random_uuid(),
  chat_id        uuid not null,
  sender_id      uuid not null,
  message_type   text not null default 'text' check (message_type in ('text', 'image', 'audio', 'system')),
  content        text not null check (char_length(content) <= 4000),
  created_at     timestamptz not null default now(),
  delivered_at   timestamptz,
  read_at        timestamptz,
  message_status text not null default 'sent' check (message_status in ('sent', 'delivered', 'read', 'deleted')),
  expires_at     timestamptz,
  -- sender must be a participant of the chat
  foreign key (chat_id, sender_id) references public.chat_participants (chat_id, user_id) on delete cascade
);

create table public.connection_requests (
  id              uuid primary key default gen_random_uuid(),
  sender_id       uuid not null references public.users (id) on delete cascade,
  receiver_id     uuid not null references public.users (id) on delete cascade,
  chat_id         uuid references public.chat_rooms (id) on delete set null,
  connection_type text check (connection_type in ('FRIENDSHIP', 'DATING', 'NETWORKING',
                                                  'ACTIVITY_PARTNER', 'TRAVEL_BUDDY', 'CASUAL_CHAT')),
  request_status  text not null default 'pending'
                  check (request_status in ('pending', 'accepted', 'declined', 'cancelled', 'expired')),
  created_at      timestamptz not null default now(),
  responded_at    timestamptz,
  check (sender_id <> receiver_id)
);

create unique index connection_requests_one_pending_per_pair
  on public.connection_requests (sender_id, receiver_id) where request_status = 'pending';

create table public.connections (
  id              uuid primary key default gen_random_uuid(),
  user_a_id       uuid not null references public.users (id) on delete cascade,
  user_b_id       uuid not null references public.users (id) on delete cascade,
  connection_type text not null default 'FRIENDSHIP',
  status          text not null default 'active' check (status in ('active', 'removed', 'blocked')),
  created_at      timestamptz not null default now(),
  -- ordered pair + unique == unique on the unordered pair
  check (user_a_id < user_b_id),
  unique (user_a_id, user_b_id)
);

-- ---------------------------------------------------------------------------
-- Safety
-- ---------------------------------------------------------------------------
create table public.blocks (
  blocker_id uuid not null references public.users (id) on delete cascade,
  blocked_id uuid not null references public.users (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);

create table public.reports (
  id                 uuid primary key default gen_random_uuid(),
  reporter_id        uuid not null references public.users (id) on delete cascade,
  reported_user_id   uuid not null references public.users (id) on delete cascade,
  chat_id            uuid references public.chat_rooms (id) on delete set null,
  reason             text not null check (char_length(reason) between 1 and 100),
  description        text check (char_length(description) <= 2000),
  evidence_reference text,
  status             text not null default 'open' check (status in ('open', 'reviewing', 'actioned', 'dismissed')),
  created_at         timestamptz not null default now()
);

create table public.device_endpoints (
  id         uuid primary key default gen_random_uuid(),
  user_id    uuid not null references public.users (id) on delete cascade,
  fcm_token  text not null,
  platform   text not null default 'android' check (platform in ('android', 'ios', 'web')),
  created_at timestamptz not null default now(),
  unique (user_id, fcm_token)
);

create table public.travel_plans (
  id                   uuid primary key default gen_random_uuid(),
  user_id              uuid not null references public.users (id) on delete cascade,
  destination_name     text not null,
  destination_location geography(Point, 4326),
  start_date           date not null,
  end_date             date not null,
  visibility           text not null default 'public' check (visibility in ('public', 'private')),
  check (start_date <= end_date)
);

-- ---------------------------------------------------------------------------
-- Indexes
-- ---------------------------------------------------------------------------
create index presence_approximate_location_gist on public.presence using gist (approximate_location);
create index travel_plans_destination_location_gist on public.travel_plans using gist (destination_location);
create index messages_chat_id_created_at_idx on public.messages (chat_id, created_at);
create index connection_requests_receiver_status_idx on public.connection_requests (receiver_id, request_status);
create index presence_expires_at_idx on public.presence (expires_at);
create index user_intents_user_id_idx on public.user_intents (user_id);
create index user_interests_interest_id_idx on public.user_interests (interest_id);
create index chat_participants_user_id_idx on public.chat_participants (user_id);
create index blocks_blocked_id_idx on public.blocks (blocked_id);
create index reports_reported_user_id_idx on public.reports (reported_user_id);
create index travel_plans_user_id_idx on public.travel_plans (user_id);
create index connections_user_b_idx on public.connections (user_b_id);

-- ---------------------------------------------------------------------------
-- Helper functions (SECURITY DEFINER so RLS policies can call them without
-- recursion). Each only answers questions about the caller (auth.uid()), or
-- about anyone when invoked by service_role (auth.uid() is null).
-- ---------------------------------------------------------------------------
create or replace function public.are_connected(a uuid, b uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select (auth.uid() is null or auth.uid() in (a, b))
     and exists (
       select 1 from public.connections c
       where c.status = 'active'
         and c.user_a_id = least(a, b)
         and c.user_b_id = greatest(a, b)
     );
$$;

create or replace function public.is_chat_member(chat uuid, usr uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select (auth.uid() is null or auth.uid() = usr)
     and exists (
       select 1 from public.chat_participants cp
       where cp.chat_id = chat and cp.user_id = usr and cp.participant_status = 'active'
     );
$$;

-- True if a blocks b OR b blocks a.
create or replace function public.is_blocked(a uuid, b uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select (auth.uid() is null or auth.uid() in (a, b))
     and exists (
       select 1 from public.blocks k
       where (k.blocker_id = a and k.blocked_id = b)
          or (k.blocker_id = b and k.blocked_id = a)
     );
$$;

-- Member of an open, unexpired chat with no block between participants.
create or replace function public.can_post_to_chat(chat uuid, usr uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select (auth.uid() is null or auth.uid() = usr)
     and exists (
       select 1
       from public.chat_participants cp
       join public.chat_rooms cr on cr.id = cp.chat_id
       where cp.chat_id = chat and cp.user_id = usr and cp.participant_status = 'active'
         and cr.status = 'open'
         and (cr.expires_at is null or cr.expires_at > now())
     )
     and not exists (
       select 1
       from public.chat_participants o
       join public.blocks k
         on (k.blocker_id = usr and k.blocked_id = o.user_id)
         or (k.blocker_id = o.user_id and k.blocked_id = usr)
       where o.chat_id = chat and o.user_id <> usr
     );
$$;

revoke all on function public.are_connected(uuid, uuid) from public, anon;
revoke all on function public.is_chat_member(uuid, uuid) from public, anon;
revoke all on function public.is_blocked(uuid, uuid) from public, anon;
revoke all on function public.can_post_to_chat(uuid, uuid) from public, anon;
grant execute on function public.are_connected(uuid, uuid) to authenticated, service_role;
grant execute on function public.is_chat_member(uuid, uuid) to authenticated, service_role;
grant execute on function public.is_blocked(uuid, uuid) to authenticated, service_role;
grant execute on function public.can_post_to_chat(uuid, uuid) to authenticated, service_role;
