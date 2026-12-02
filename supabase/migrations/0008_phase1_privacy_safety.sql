-- ChatFriends 0008: Phase 1 privacy & safety hardening.
--
--   1. Rate limiting primitive + limits on every abusable entry point.
--   2. presence: clients can no longer write position/expiry directly; positions are snapped to a
--      ~1.2 km geohash cell centre on write (and existing rows are snapped now).
--   3. Discovery ordering/bands no longer leak sub-cell distance.
--   4. Discovery no longer returns profile photos to strangers.
--   5. Starting a chat honours the target's visibility / discovery / availability settings;
--      only the service-role random matcher may create 'random' chats.
--   6. Blocking removes both parties from the shared chat (RLS then denies history + realtime).
--   7. list_blocked_users() so blocks can be reviewed and undone from the app.
--   8. Cleanup function for expired ephemeral rows (scheduled when pg_cron is enabled).

-- ---------------------------------------------------------------------------
-- 1. Rate limiting
-- ---------------------------------------------------------------------------
create table public.rate_limits (
  user_id      uuid        not null references public.users (id) on delete cascade,
  bucket       text        not null,
  window_start timestamptz not null default now(),
  hits         int         not null default 0,
  primary key (user_id, bucket)
);
alter table public.rate_limits enable row level security;  -- no policies: definer functions only
revoke all on public.rate_limits from anon, authenticated;

-- Fixed-window counter. Raises SQLSTATE PT429 (PostgREST turns this into HTTP 429) once the
-- window's budget is spent. The raise rolls back the increment, so rejected calls do not
-- extend a lock-out; the window simply expires.
create or replace function public.rate_limit_hit(
  p_user           uuid,
  p_bucket         text,
  p_max            int,
  p_window_seconds int
)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_hits int;
begin
  if p_user is null then
    raise exception 'not authenticated' using errcode = '28000';
  end if;

  insert into public.rate_limits as r (user_id, bucket, window_start, hits)
  values (p_user, p_bucket, now(), 1)
  on conflict (user_id, bucket) do update
    set window_start = case when r.window_start <= now() - make_interval(secs => p_window_seconds)
                            then now() else r.window_start end,
        hits         = case when r.window_start <= now() - make_interval(secs => p_window_seconds)
                            then 1 else r.hits + 1 end
  returning r.hits into v_hits;

  if v_hits > p_max then
    raise exception 'rate_limited' using errcode = 'PT429';
  end if;
end;
$$;

revoke all on function public.rate_limit_hit(uuid, text, int, int) from public, anon, authenticated;
grant execute on function public.rate_limit_hit(uuid, text, int, int) to service_role;

-- Direct-insert paths (RLS, no RPC) get BEFORE INSERT triggers instead.
create or replace function public.trg_rate_limit_message()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  perform public.rate_limit_hit(new.sender_id, 'message', 60, 60);
  return new;
end;
$$;

create trigger messages_rate_limit
  before insert on public.messages
  for each row execute function public.trg_rate_limit_message();

create or replace function public.trg_rate_limit_connection_request()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  perform public.rate_limit_hit(new.sender_id, 'connection_request', 30, 3600);
  return new;
end;
$$;

create trigger connection_requests_rate_limit
  before insert on public.connection_requests
  for each row execute function public.trg_rate_limit_connection_request();

revoke all on function public.trg_rate_limit_message() from public, anon, authenticated;
revoke all on function public.trg_rate_limit_connection_request() from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- 2. presence: server-controlled position
-- ---------------------------------------------------------------------------
-- Clients may only toggle availability. Position/expiry/geohash are written by update_presence().
revoke insert, update on public.presence from authenticated;
grant update (availability_status) on public.presence to authenticated;
drop policy if exists presence_insert_self on public.presence;

-- Snap to the centre of the precision-6 geohash cell (~1.2 km x 0.6 km). Deterministic on
-- purpose: random jitter can be averaged away by repeated calls, a grid cannot.
create or replace function public.update_presence(lat double precision, lon double precision)
returns void
language plpgsql
security definer
set search_path = public, extensions, pg_temp
as $$
declare
  v_me    uuid := auth.uid();
  v_hash  text;
  v_point geometry;
begin
  perform public._assert_active_adult(v_me);
  perform public.rate_limit_hit(v_me, 'update_presence', 120, 3600);
  if lat is null or lon is null or lat not between -90 and 90 or lon not between -180 and 180 then
    raise exception 'invalid coordinates' using errcode = '22023';
  end if;

  v_hash  := st_geohash(st_setsrid(st_makepoint(lon, lat), 4326), 6);
  v_point := st_setsrid(st_pointfromgeohash(v_hash, 6), 4326);

  insert into public.presence (user_id, approximate_location, geohash, last_seen_at, expires_at)
  values (v_me, v_point::geography, v_hash, now(), now() + interval '30 minutes')
  on conflict (user_id) do update
    set approximate_location = excluded.approximate_location,
        geohash              = excluded.geohash,
        last_seen_at         = excluded.last_seen_at,
        expires_at           = excluded.expires_at;
end;
$$;

-- Snap rows written before this migration.
update public.presence
   set geohash              = st_geohash(approximate_location::geometry, 6),
       approximate_location = st_setsrid(
                                st_pointfromgeohash(st_geohash(approximate_location::geometry, 6), 6),
                                4326)::geography
 where approximate_location is not null;

-- ---------------------------------------------------------------------------
-- 3. Coarser distance bands, ranked ordering instead of exact-distance ordering
-- ---------------------------------------------------------------------------
-- The finest band was 500 m, finer than the ~1.2 km stored cell, so it only ever leaked.
create or replace function public._distance_band(p_meters double precision)
returns text
language sql
immutable
as $$
  select case
    when p_meters <= 1000  then 'within 1 km'
    when p_meters <= 2000  then 'within 2 km'
    when p_meters <= 5000  then 'within 5 km'
    when p_meters <= 10000 then 'within 10 km'
    when p_meters <= 25000 then 'within 25 km'
    else 'more than 25 km'
  end;
$$;

create or replace function public._distance_band_rank(p_meters double precision)
returns int
language sql
immutable
as $$
  select case
    when p_meters <= 1000  then 1
    when p_meters <= 2000  then 2
    when p_meters <= 5000  then 3
    when p_meters <= 10000 then 4
    when p_meters <= 25000 then 5
    else 6
  end;
$$;
revoke all on function public._distance_band_rank(double precision) from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- 4. nearby_users / destination_users: rate limited, no photos, no exact-distance ordering.
--    Now volatile (they write the rate-limit counter). The photo_url column is kept (always
--    NULL) so the client contract is unchanged; the real photo is only visible after a mutual
--    connection exists (profiles RLS / list_connections).
-- ---------------------------------------------------------------------------
create or replace function public.nearby_users(
  radius_m   int default 1000,
  p_intents  text[] default null,
  p_langs    text[] default null,
  p_age_min  int default 18,
  p_age_max  int default 99
)
returns table (
  user_id          uuid,
  temporary_alias  text,
  distance_band    text,
  shared_interests text[],
  intents          text[],
  photo_url        text
)
language plpgsql
security definer
set search_path = public, extensions, pg_temp
as $$
#variable_conflict use_column
declare
  v_me     uuid := auth.uid();
  v_loc    geography;
  v_radius int;
begin
  perform public._assert_active_adult(v_me);
  perform public.rate_limit_hit(v_me, 'nearby_users', 240, 3600);

  select pr.approximate_location into v_loc
  from public.presence pr
  where pr.user_id = v_me and pr.expires_at > now();
  if v_loc is null then
    return;  -- caller has no live presence
  end if;

  v_radius := least(greatest(coalesce(radius_m, 1000), 100), 50000);

  return query
  select p.user_id,
         public.alias_from_seed(p.user_id::text || ':' || v_me::text),
         public._distance_band(st_distance(p.approximate_location, v_loc)),
         public._shared_interests(v_me, p.user_id),
         public._visible_intents(v_me, p.user_id),
         null::text
  from public.presence p
  join public.users u on u.id = p.user_id
  left join public.discovery_preferences dp on dp.user_id = p.user_id
  where p.user_id <> v_me
    and p.expires_at > now()
    and p.availability_status = 'available'
    and st_dwithin(p.approximate_location, v_loc, v_radius)
    and not public.is_blocked(v_me, p.user_id)
    and coalesce(dp.online_discovery_enabled, true)
    and public._age_years(u.date_of_birth) between greatest(coalesce(p_age_min, 18), 18) and coalesce(p_age_max, 120)
    and (p_langs is null or cardinality(p_langs) = 0 or dp.preferred_languages && p_langs)
    and (p_intents is null or cardinality(p_intents) = 0
         or public._visible_intents(v_me, p.user_id) && p_intents)
    and public._prefs_compatible(v_me, p.user_id)
  -- band rank then a per-viewer stable shuffle: ordering must not reveal sub-band distance.
  order by public._distance_band_rank(st_distance(p.approximate_location, v_loc)),
           md5(p.user_id::text || v_me::text)
  limit 100;
end;
$$;

create or replace function public.destination_users(p_destination text)
returns table (
  user_id          uuid,
  temporary_alias  text,
  distance_band    text,
  shared_interests text[],
  intents          text[],
  photo_url        text
)
language plpgsql
security definer
set search_path = public, extensions, pg_temp
as $$
#variable_conflict use_column
declare
  v_me      uuid := auth.uid();
  v_pattern text;
begin
  perform public._assert_active_adult(v_me);
  perform public.rate_limit_hit(v_me, 'destination_users', 120, 3600);

  if p_destination is null or char_length(btrim(p_destination)) < 2 then
    return;
  end if;
  -- escape LIKE wildcards in user input
  v_pattern := '%' || replace(replace(replace(btrim(p_destination), '\', '\\'), '%', '\%'), '_', '\_') || '%';

  return query
  select u.id,
         public.alias_from_seed(u.id::text || ':' || v_me::text),
         'at destination'::text,
         public._shared_interests(v_me, u.id),
         public._visible_intents(v_me, u.id),
         null::text
  from public.users u
  join public.profiles pf on pf.user_id = u.id
  left join public.discovery_preferences dp on dp.user_id = u.id
  where u.id <> v_me
    and exists (
      select 1 from public.travel_plans tp
      where tp.user_id = u.id
        and tp.visibility = 'public'
        and tp.end_date >= current_date
        and tp.destination_name ilike v_pattern
    )
    and not public.is_blocked(v_me, u.id)
    and public._prefs_compatible(v_me, u.id)
  order by md5(u.id::text || v_me::text)
  limit 100;
end;
$$;

-- ---------------------------------------------------------------------------
-- 5. Starting a chat must respect the target's discoverability
-- ---------------------------------------------------------------------------
-- One generic error for every failure mode so the caller cannot tell *why* (hidden vs invisible
-- vs out of range vs no travel plan).
create or replace function public._assert_discoverable(p_caller uuid, p_target uuid, p_type text)
returns void
language plpgsql
stable
security definer
set search_path = public, extensions, pg_temp
as $$
begin
  if not public._prefs_compatible(p_caller, p_target) then
    raise exception 'not_discoverable' using errcode = '42501';
  end if;

  if p_type = 'nearby' then
    if not exists (
      select 1
      from public.presence me
      join public.presence pt on pt.user_id = p_target
      where me.user_id = p_caller
        and me.expires_at > now()
        and pt.expires_at > now()
        and pt.availability_status = 'available'
        and st_dwithin(pt.approximate_location, me.approximate_location, 50000)  -- nearby_users max radius
    ) then
      raise exception 'not_discoverable' using errcode = '42501';
    end if;
  elsif p_type = 'destination' then
    if not exists (
      select 1 from public.travel_plans tp
      where tp.user_id = p_target and tp.visibility = 'public' and tp.end_date >= current_date
    ) then
      raise exception 'not_discoverable' using errcode = '42501';
    end if;
  end if;
end;
$$;
revoke all on function public._assert_discoverable(uuid, uuid, text) from public, anon, authenticated;

create or replace function public.create_temporary_chat(
  p_caller         uuid,
  p_target         uuid,
  p_discovery_type text default 'nearby'
)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_chat uuid;
begin
  perform public._assert_active_adult(p_caller);
  if p_target is null or p_target = p_caller then
    raise exception 'invalid target' using errcode = '22023';
  end if;
  if p_discovery_type not in ('nearby', 'destination', 'random') then
    raise exception 'invalid discovery type' using errcode = '22023';
  end if;
  perform public._assert_active_adult(p_target);

  if exists (
    select 1 from public.blocks k
    where (k.blocker_id = p_caller and k.blocked_id = p_target)
       or (k.blocker_id = p_target and k.blocked_id = p_caller)
  ) then
    raise exception 'blocked' using errcode = '42501';
  end if;

  -- 'random' is only reachable through the service-role matcher (start_conversation rejects it),
  -- and both sides opted in by joining the queue. Everything else must pass discoverability.
  if p_discovery_type <> 'random' then
    perform public._assert_discoverable(p_caller, p_target, p_discovery_type);
  end if;

  -- serialise concurrent starts for the same pair
  perform pg_advisory_xact_lock(hashtextextended(least(p_caller, p_target)::text || greatest(p_caller, p_target)::text, 0));

  -- reuse an existing open chat between the pair
  select cr.id into v_chat
  from public.chat_rooms cr
  join public.chat_participants a on a.chat_id = cr.id and a.user_id = p_caller and a.participant_status = 'active'
  join public.chat_participants b on b.chat_id = cr.id and b.user_id = p_target and b.participant_status = 'active'
  where cr.status = 'open' and (cr.expires_at is null or cr.expires_at > now())
  order by cr.created_at desc
  limit 1;

  if v_chat is not null then
    return v_chat;
  end if;

  -- only brand-new chats consume budget (reusing an open chat is free)
  perform public.rate_limit_hit(p_caller, 'new_chat', 40, 3600);

  insert into public.chat_rooms (chat_type, discovery_type, status, expires_at)
  values ('temporary', p_discovery_type, 'open', now() + interval '24 hours')
  returning id into v_chat;

  -- alias stored for X is the one the OTHER party sees (matches the discovery alias)
  insert into public.chat_participants (chat_id, user_id, temporary_alias)
  values
    (v_chat, p_caller, public.alias_from_seed(p_caller::text || ':' || p_target::text)),
    (v_chat, p_target, public.alias_from_seed(p_target::text || ':' || p_caller::text));

  return v_chat;
end;
$$;

create or replace function public.start_conversation(target uuid, p_discovery_type text default 'nearby')
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);
  if p_discovery_type not in ('nearby', 'destination') then
    raise exception 'invalid discovery type' using errcode = '22023';
  end if;
  perform public.rate_limit_hit(v_me, 'start_conversation', 120, 3600);
  return public.create_temporary_chat(v_me, target, p_discovery_type);
end;
$$;

-- ---------------------------------------------------------------------------
-- 6. Blocking removes both parties from every shared chat
-- ---------------------------------------------------------------------------
-- is_chat_member() (used by the messages / chat_rooms SELECT policies and by realtime) only
-- passes for 'active' participants, so flipping both rows to 'removed' cuts the blocked user off
-- from history and live updates without handing clients a function that reveals block status.
-- Reports are unaffected: submit-report reads chat_participants/messages with the service role.
create or replace function public.on_block_created()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  update public.chat_rooms cr
     set status = 'closed'
   where cr.status = 'open'
     and exists (select 1 from public.chat_participants a where a.chat_id = cr.id and a.user_id = new.blocker_id)
     and exists (select 1 from public.chat_participants b where b.chat_id = cr.id and b.user_id = new.blocked_id);

  update public.chat_participants cp
     set participant_status = 'removed'
   where cp.participant_status = 'active'
     and cp.user_id in (new.blocker_id, new.blocked_id)
     and exists (
       select 1 from public.chat_participants o
       where o.chat_id = cp.chat_id
         and o.user_id = case when cp.user_id = new.blocker_id then new.blocked_id else new.blocker_id end
     );

  update public.connections
     set status = 'blocked'
   where user_a_id = least(new.blocker_id, new.blocked_id)
     and user_b_id = greatest(new.blocker_id, new.blocked_id)
     and status = 'active';

  update public.connection_requests
     set request_status = 'cancelled', responded_at = now()
   where request_status = 'pending'
     and ((sender_id = new.blocker_id and receiver_id = new.blocked_id)
       or (sender_id = new.blocked_id and receiver_id = new.blocker_id));

  return new;
end;
$$;

-- Backfill: blocks created before this migration.
update public.chat_participants cp
   set participant_status = 'removed'
 where cp.participant_status = 'active'
   and exists (
     select 1
     from public.chat_participants o
     join public.blocks k
       on (k.blocker_id = cp.user_id and k.blocked_id = o.user_id)
       or (k.blocker_id = o.user_id and k.blocked_id = cp.user_id)
     where o.chat_id = cp.chat_id and o.user_id <> cp.user_id
   );

-- ---------------------------------------------------------------------------
-- 7. Blocked users list (the caller's own blocks only)
-- ---------------------------------------------------------------------------
create or replace function public.list_blocked_users()
returns table (
  user_id    uuid,
  alias      text,
  blocked_at timestamptz
)
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
#variable_conflict use_column
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);

  return query
  select k.blocked_id,
         public.alias_from_seed(k.blocked_id::text || ':' || v_me::text),
         k.created_at
  from public.blocks k
  where k.blocker_id = v_me
  order by k.created_at desc;
end;
$$;

revoke all on function public.list_blocked_users() from public, anon;
grant execute on function public.list_blocked_users() to authenticated;

-- ---------------------------------------------------------------------------
-- 8. Retention for ephemeral rows. Scheduled automatically when pg_cron is enabled
--    (Dashboard -> Database -> Extensions); otherwise call it from a scheduled Edge Function.
-- ---------------------------------------------------------------------------
create or replace function public.purge_expired_ephemeral()
returns void
language sql
security definer
set search_path = public, pg_temp
as $$
  delete from public.presence     where expires_at < now() - interval '1 hour';
  delete from public.match_queue  where expires_at < now();
  delete from public.rate_limits  where window_start < now() - interval '1 day';
$$;
revoke all on function public.purge_expired_ephemeral() from public, anon, authenticated;
grant execute on function public.purge_expired_ephemeral() to service_role;

do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule('purge-expired-ephemeral', '*/15 * * * *',
                          'select public.purge_expired_ephemeral()');
  end if;
end $$;
