-- ChatFriends 0003: SECURITY DEFINER RPCs. Clients never read presence/profiles of strangers;
-- these functions return only redacted fields (alias, coarse distance band, shared interests...).

-- ---------------------------------------------------------------------------
-- Internal helpers (no grants: only callable from the definer functions below)
-- ---------------------------------------------------------------------------
create or replace function public._age_years(p_dob date)
returns int
language sql
stable
as $$ select date_part('year', age(current_date, p_dob))::int $$;

-- Deterministic alias per (subject, viewer): stable across calls, different for every viewer,
-- and never derived from display_name.
create or replace function public.alias_from_seed(p_seed text)
returns text
language sql
stable
set search_path = public, pg_temp
as $$
  with h as (select hashtextextended(coalesce(p_seed, ''), 0) as v)
  select (array['Amber','Azure','Brave','Calm','Clever','Cosmic','Gentle','Golden',
                'Happy','Lucky','Misty','Quiet','Rapid','Silver','Sunny','Witty'])
           [1 + ((v & 2147483647) % 16)::int]
      || (array['Otter','Fox','Panda','Falcon','Lynx','Heron','Koala','Dolphin',
                'Tiger','Owl','Robin','Badger','Gecko','Raven','Bison','Finch'])
           [1 + (((v >> 31) & 2147483647) % 16)::int]
      || ((((v >> 8) & 4095) % 90) + 10)::text
  from h;
$$;

create or replace function public._distance_band(p_meters double precision)
returns text
language sql
immutable
as $$
  select case
    when p_meters <= 500   then 'within 500 m'
    when p_meters <= 1000  then 'within 1 km'
    when p_meters <= 2000  then 'within 2 km'
    when p_meters <= 5000  then 'within 5 km'
    when p_meters <= 10000 then 'within 10 km'
    when p_meters <= 25000 then 'within 25 km'
    else 'more than 25 km'
  end;
$$;

create or replace function public._assert_active_adult(p_uid uuid)
returns void
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
begin
  if p_uid is null then
    raise exception 'not authenticated' using errcode = '28000';
  end if;
  if not exists (
    select 1 from public.users u
    where u.id = p_uid and u.account_status = 'active' and public._age_years(u.date_of_birth) >= 18
  ) then
    raise exception 'account not eligible' using errcode = '42501';
  end if;
end;
$$;

create or replace function public._shared_interests(p_me uuid, p_other uuid)
returns text[]
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select coalesce(array_agg(i.name order by i.name), '{}'::text[])
  from public.user_interests a
  join public.user_interests b on b.interest_id = a.interest_id and b.user_id = p_other
  join public.interests i on i.id = a.interest_id
  where a.user_id = p_me;
$$;

-- DATING is only visible/considered when both sides are verified.
create or replace function public._visible_intents(p_me uuid, p_other uuid)
returns text[]
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select coalesce(array_agg(ui.intent_type order by ui.intent_type), '{}'::text[])
  from public.user_intents ui
  where ui.user_id = p_other and ui.is_active
    and (ui.intent_type <> 'DATING'
         or ((select m.verified from public.users m where m.id = p_me)
             and (select o.verified from public.users o where o.id = p_other)));
$$;

-- Mutual eligibility: both active adults, each inside the other's age and gender preferences,
-- candidate discoverable and not hidden.
create or replace function public._prefs_compatible(p_me uuid, p_cand uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select exists (
    select 1
    from public.users um
    join public.users uc on uc.id = p_cand
    join public.profiles pm on pm.user_id = um.id
    join public.profiles pc on pc.user_id = uc.id
    left join public.discovery_preferences dm on dm.user_id = um.id
    left join public.discovery_preferences dc on dc.user_id = uc.id
    where um.id = p_me
      and um.account_status = 'active' and uc.account_status = 'active'
      and public._age_years(um.date_of_birth) >= 18
      and public._age_years(uc.date_of_birth) >= 18
      and public._age_years(uc.date_of_birth) between coalesce(dm.preferred_age_min, 18) and coalesce(dm.preferred_age_max, 120)
      and public._age_years(um.date_of_birth) between coalesce(dc.preferred_age_min, 18) and coalesce(dc.preferred_age_max, 120)
      and (coalesce(cardinality(dm.preferred_genders), 0) = 0 or pc.gender = any (dm.preferred_genders))
      and (coalesce(cardinality(dc.preferred_genders), 0) = 0 or pm.gender = any (dc.preferred_genders))
      and pc.profile_visibility <> 'hidden'
      and coalesce(dc.online_discovery_enabled, true)
  );
$$;

-- ---------------------------------------------------------------------------
-- update_presence
-- ---------------------------------------------------------------------------
create or replace function public.update_presence(lat double precision, lon double precision)
returns void
language plpgsql
security definer
set search_path = public, extensions, pg_temp
as $$
declare
  v_me    uuid := auth.uid();
  v_point geometry;
begin
  perform public._assert_active_adult(v_me);
  if lat is null or lon is null or lat not between -90 and 90 or lon not between -180 and 180 then
    raise exception 'invalid coordinates' using errcode = '22023';
  end if;

  v_point := st_setsrid(st_makepoint(lon, lat), 4326);

  insert into public.presence (user_id, approximate_location, geohash, last_seen_at, expires_at)
  values (v_me, v_point::geography, st_geohash(v_point, 6), now(), now() + interval '30 minutes')
  on conflict (user_id) do update
    set approximate_location = excluded.approximate_location,
        geohash              = excluded.geohash,
        last_seen_at         = excluded.last_seen_at,
        expires_at           = excluded.expires_at;
end;
$$;

-- ---------------------------------------------------------------------------
-- nearby_users: proximity discovery with redaction.
-- photo_url: the client should treat this as the discovery-safe (e.g. blurred) variant.
-- Note: only the coarse band is returned, never a coordinate or raw distance.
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
stable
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
         pf.photo_url
  from public.presence p
  join public.users u on u.id = p.user_id
  join public.profiles pf on pf.user_id = p.user_id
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
  order by st_distance(p.approximate_location, v_loc)
  limit 100;
end;
$$;

-- ---------------------------------------------------------------------------
-- destination_users: travel-plan discovery, independent of physical proximity.
-- ---------------------------------------------------------------------------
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
stable
security definer
set search_path = public, extensions, pg_temp
as $$
#variable_conflict use_column
declare
  v_me      uuid := auth.uid();
  v_pattern text;
begin
  perform public._assert_active_adult(v_me);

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
         pf.photo_url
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
  limit 100;
end;
$$;

-- ---------------------------------------------------------------------------
-- create_temporary_chat: shared logic. Service-role only; wrapped for clients by start_conversation.
-- ---------------------------------------------------------------------------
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
begin
  return public.create_temporary_chat(auth.uid(), target, p_discovery_type);
end;
$$;

-- ---------------------------------------------------------------------------
-- accept_connection_tx: atomic accept, called ONLY by the accept-connection Edge Function.
-- Idempotent. The sender's pending request is their consent; the receiver's call is theirs.
-- ---------------------------------------------------------------------------
create or replace function public.accept_connection_tx(p_request_id uuid, p_caller uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  r             public.connection_requests%rowtype;
  v_type        text;
  v_conn        uuid;
  v_already     boolean;
begin
  select * into r from public.connection_requests where id = p_request_id for update;
  if not found then
    raise exception 'request_not_found' using errcode = 'P0002';
  end if;
  if r.receiver_id <> p_caller then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  if r.request_status not in ('pending', 'accepted') then
    raise exception 'request_not_pending' using errcode = '22023';
  end if;
  v_already := r.request_status = 'accepted';

  if exists (
    select 1 from public.blocks k
    where (k.blocker_id = r.sender_id and k.blocked_id = r.receiver_id)
       or (k.blocker_id = r.receiver_id and k.blocked_id = r.sender_id)
  ) then
    raise exception 'blocked' using errcode = '42501';
  end if;

  perform public._assert_active_adult(r.sender_id);
  perform public._assert_active_adult(r.receiver_id);

  v_type := coalesce(r.connection_type, 'FRIENDSHIP');
  if v_type = 'DATING' and (select count(*) from public.users u
                            where u.id in (r.sender_id, r.receiver_id) and u.verified) < 2 then
    raise exception 'dating_requires_verification' using errcode = '42501';
  end if;

  if r.chat_id is not null and (select count(*) from public.chat_participants cp
                                where cp.chat_id = r.chat_id
                                  and cp.user_id in (r.sender_id, r.receiver_id)) < 2 then
    raise exception 'chat_participants_mismatch' using errcode = '22023';
  end if;

  update public.connection_requests
     set request_status = 'accepted', responded_at = coalesce(responded_at, now())
   where id = r.id;

  insert into public.connections (user_a_id, user_b_id, connection_type, status)
  values (least(r.sender_id, r.receiver_id), greatest(r.sender_id, r.receiver_id), v_type, 'active')
  on conflict (user_a_id, user_b_id) do update set status = 'active'
  returning id into v_conn;

  if r.chat_id is not null then
    update public.chat_participants
       set profile_revealed_at = coalesce(profile_revealed_at, now())
     where chat_id = r.chat_id and user_id in (r.sender_id, r.receiver_id);

    update public.chat_rooms
       set chat_type = 'permanent', expires_at = null, status = 'open'
     where id = r.chat_id;
  end if;

  return jsonb_build_object('connection_id', v_conn, 'chat_id', r.chat_id, 'already_accepted', v_already);
end;
$$;

-- ---------------------------------------------------------------------------
-- Blocking side effects: close chats, sever connection, cancel pending requests.
-- ---------------------------------------------------------------------------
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

create trigger blocks_after_insert
  after insert on public.blocks
  for each row execute function public.on_block_created();

-- ---------------------------------------------------------------------------
-- Grants: client RPCs for authenticated only; privileged functions for service_role only.
-- ---------------------------------------------------------------------------
revoke all on function public._age_years(date) from public, anon, authenticated;
revoke all on function public.alias_from_seed(text) from public, anon, authenticated;
revoke all on function public._distance_band(double precision) from public, anon, authenticated;
revoke all on function public._assert_active_adult(uuid) from public, anon, authenticated;
revoke all on function public._shared_interests(uuid, uuid) from public, anon, authenticated;
revoke all on function public._visible_intents(uuid, uuid) from public, anon, authenticated;
revoke all on function public._prefs_compatible(uuid, uuid) from public, anon, authenticated;

revoke all on function public.update_presence(double precision, double precision) from public, anon;
revoke all on function public.nearby_users(int, text[], text[], int, int) from public, anon;
revoke all on function public.destination_users(text) from public, anon;
revoke all on function public.start_conversation(uuid, text) from public, anon;
grant execute on function public.update_presence(double precision, double precision) to authenticated;
grant execute on function public.nearby_users(int, text[], text[], int, int) to authenticated;
grant execute on function public.destination_users(text) to authenticated;
grant execute on function public.start_conversation(uuid, text) to authenticated;

revoke all on function public.create_temporary_chat(uuid, uuid, text) from public, anon, authenticated;
revoke all on function public.accept_connection_tx(uuid, uuid) from public, anon, authenticated;
grant execute on function public.create_temporary_chat(uuid, uuid, text) to service_role;
grant execute on function public.accept_connection_tx(uuid, uuid) to service_role;
