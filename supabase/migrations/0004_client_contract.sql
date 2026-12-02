-- ChatFriends 0004: reconcile the client ↔ backend contract surfaced by code review.
--   * Intent / connection_type vocabulary -> the product spec's enum
--     (FRIENDSHIP, TRAVEL, EXPLORING, SOCIAL, DATING, NETWORKING), kept UPPERCASE to match
--     the existing RPC/Edge-Function references to 'DATING'/'FRIENDSHIP'.
--   * Per-participant chat state the client reads/writes (last_read_at, muted).
--   * list_chats() / list_connections(): the shapes the Android ChatRoomDto / ConnectionDto decode.

-- ---------------------------------------------------------------------------
-- 1. Intent vocabulary. Map any legacy 0001 values FIRST so adding the new
--    CHECK constraint can't abort against existing rows.
-- ---------------------------------------------------------------------------
update public.user_intents
   set intent_type = case intent_type
     when 'ACTIVITY_PARTNER' then 'SOCIAL'
     when 'TRAVEL_BUDDY'     then 'TRAVEL'
     when 'CASUAL_CHAT'      then 'SOCIAL'
     else intent_type
   end
 where intent_type in ('ACTIVITY_PARTNER', 'TRAVEL_BUDDY', 'CASUAL_CHAT');

update public.connection_requests
   set connection_type = case connection_type
     when 'ACTIVITY_PARTNER' then 'SOCIAL'
     when 'TRAVEL_BUDDY'     then 'TRAVEL'
     when 'CASUAL_CHAT'      then 'SOCIAL'
     else connection_type
   end
 where connection_type in ('ACTIVITY_PARTNER', 'TRAVEL_BUDDY', 'CASUAL_CHAT');

alter table public.user_intents drop constraint if exists user_intents_intent_type_check;
alter table public.user_intents
  add constraint user_intents_intent_type_check
  check (intent_type in ('FRIENDSHIP', 'TRAVEL', 'EXPLORING', 'SOCIAL', 'DATING', 'NETWORKING'));

alter table public.connection_requests drop constraint if exists connection_requests_connection_type_check;
alter table public.connection_requests
  add constraint connection_requests_connection_type_check
  check (connection_type in ('FRIENDSHIP', 'TRAVEL', 'EXPLORING', 'SOCIAL', 'DATING', 'NETWORKING'));

-- ---------------------------------------------------------------------------
-- 2. Per-participant chat state
-- ---------------------------------------------------------------------------
alter table public.chat_participants add column if not exists last_read_at timestamptz;
alter table public.chat_participants add column if not exists muted boolean not null default false;

-- ---------------------------------------------------------------------------
-- 3. list_chats(): caller's active chats with the other party's alias, last message, unread count.
--    SECURITY DEFINER so it can read the other participant's alias without exposing their profile.
-- ---------------------------------------------------------------------------
create or replace function public.list_chats()
returns table (
  id                   text,
  type                 text,
  discovery_type       text,
  other_alias          text,
  other_user_id        uuid,
  last_message_preview text,
  last_message_at      timestamptz,
  profile_revealed     boolean,
  unread_count         int,
  muted                boolean
)
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);

  return query
  select cr.id::text,
         cr.chat_type,
         coalesce(cr.discovery_type, 'nearby'),
         other.temporary_alias,
         other.user_id,
         lm.content,
         lm.created_at,
         (me.profile_revealed_at is not null),
         coalesce((
           select count(*)
           from public.messages m
           where m.chat_id = cr.id
             and m.sender_id <> v_me
             and (me.last_read_at is null or m.created_at > me.last_read_at)
         ), 0)::int,
         coalesce(me.muted, false)
  from public.chat_participants me
  join public.chat_rooms cr        on cr.id = me.chat_id
  join public.chat_participants other
       on other.chat_id = cr.id and other.user_id <> v_me
  left join lateral (
    select m.content, m.created_at
    from public.messages m
    where m.chat_id = cr.id
    order by m.created_at desc
    limit 1
  ) lm on true
  where me.user_id = v_me
    and me.participant_status = 'active'
    and not public.is_blocked(v_me, other.user_id)
  order by coalesce(lm.created_at, cr.created_at) desc;
end;
$$;

-- ---------------------------------------------------------------------------
-- 4. list_connections(): accepted connections with the other user's display fields.
--    Only active connections; profile is fully visible because a mutual connection exists.
-- ---------------------------------------------------------------------------
create or replace function public.list_connections()
returns table (
  id                 text,
  other_user_id      uuid,
  other_display_name text,
  connection_type    text,
  photo_url          text
)
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);

  return query
  select c.id::text,
         other.id,
         pf.display_name,
         c.connection_type,
         pf.photo_url
  from public.connections c
  cross join lateral (
    select case when c.user_a_id = v_me then c.user_b_id else c.user_a_id end as id
  ) other
  join public.profiles pf on pf.user_id = other.id
  where c.status = 'active'
    and v_me in (c.user_a_id, c.user_b_id);
end;
$$;

-- ---------------------------------------------------------------------------
-- 5. Interests. The app models interests as free-text names, but the schema normalises them
--    into interests(id, name) + user_interests(user_id, interest_id), and clients may not INSERT
--    into `interests`. These SECURITY DEFINER RPCs bridge the two: one creates+assigns by name,
--    one reads names back (self or an active connection only, matching the profile redaction model).
-- ---------------------------------------------------------------------------
create or replace function public.set_user_interests(p_names text[])
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me    uuid := auth.uid();
  v_clean text[];
begin
  perform public._assert_active_adult(v_me);

  -- normalise: trim, drop blanks, enforce length, dedupe
  select coalesce(array_agg(distinct n), '{}'::text[])
    into v_clean
  from (
    select btrim(x) as n
    from unnest(coalesce(p_names, '{}'::text[])) as x
  ) s
  where char_length(n) between 1 and 60;

  if cardinality(v_clean) > 50 then
    raise exception 'too many interests (max 50)' using errcode = '22023';
  end if;

  if cardinality(v_clean) > 0 then
    insert into public.interests (name)
    select n from unnest(v_clean) as n
    on conflict (name) do nothing;
  end if;

  delete from public.user_interests where user_id = v_me;

  if cardinality(v_clean) > 0 then
    insert into public.user_interests (user_id, interest_id)
    select v_me, i.id
    from public.interests i
    where i.name = any (v_clean)
    on conflict do nothing;
  end if;
end;
$$;

create or replace function public.user_interest_names(p_user_id uuid)
returns text[]
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select case
    when auth.uid() = p_user_id or public.are_connected(auth.uid(), p_user_id) then
      coalesce((
        select array_agg(i.name order by i.name)
        from public.user_interests ui
        join public.interests i on i.id = ui.interest_id
        where ui.user_id = p_user_id
      ), '{}'::text[])
    else '{}'::text[]
  end;
$$;

-- ---------------------------------------------------------------------------
-- Grants: all caller-scoped client RPCs.
-- ---------------------------------------------------------------------------
revoke all on function public.list_chats() from public, anon;
revoke all on function public.list_connections() from public, anon;
revoke all on function public.set_user_interests(text[]) from public, anon;
revoke all on function public.user_interest_names(uuid) from public, anon;
grant execute on function public.list_chats() to authenticated;
grant execute on function public.list_connections() to authenticated;
grant execute on function public.set_user_interests(text[]) to authenticated;
grant execute on function public.user_interest_names(uuid) to authenticated;
