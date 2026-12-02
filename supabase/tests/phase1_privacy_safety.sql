\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on
\pset format unaligned
\o /dev/null


\set A '''00000000-0000-0000-0000-00000000000a'''
\set B '''00000000-0000-0000-0000-00000000000b'''
\set C '''00000000-0000-0000-0000-00000000000c'''
\set D '''00000000-0000-0000-0000-00000000000d'''
\set E '''00000000-0000-0000-0000-00000000000e'''
\set F '''00000000-0000-0000-0000-00000000000f'''
\set G '''00000000-0000-0000-0000-000000000010'''

-- ---- seed (as superuser) --------------------------------------------------
insert into auth.users (id, raw_user_meta_data)
select id, '{"date_of_birth":"1990-01-01"}'::jsonb
from (values (:A::uuid),(:B::uuid),(:C::uuid),(:D::uuid),(:E::uuid),(:F::uuid),(:G::uuid)) v(id);
insert into auth.users (id, raw_user_meta_data)
select ('10000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid, '{"date_of_birth":"1990-01-01"}'::jsonb
from generate_series(1, 31) n;

insert into public.profiles (user_id, display_name, profile_visibility)
select id, 'user-' || right(id::text, 2),
       case when id = :C::uuid then 'hidden' else 'connections_only' end
from public.users;
update public.profiles set photo_url = 'https://cdn.example/b.jpg' where user_id = :B::uuid;
insert into public.discovery_preferences (user_id, online_discovery_enabled) values (:D::uuid, false);

-- ---- 1. presence is server-controlled (H5) ---------------------------------
select t.as_user(:A::uuid);
select t.expect_err('client cannot INSERT presence',
  $q$insert into public.presence (user_id, approximate_location, expires_at)
     values ('00000000-0000-0000-0000-00000000000a', 'POINT(0 0)'::geography, now() + interval '10 years')$q$, '42501');

-- ---- 2. positions are snapped on write (C1) --------------------------------
select update_presence(48.85837, 2.29448);           -- A: Eiffel tower
select t.as_admin();
select t.ok('stored geohash is 6 chars',
  (select length(geohash) = 6 from public.presence where user_id = :A::uuid));
select t.ok('stored point is NOT the raw GPS fix',
  (select st_distance(approximate_location, 'SRID=4326;POINT(2.29448 48.85837)'::geography) > 1
   from public.presence where user_id = :A::uuid));
select t.ok('stored point is within one cell (<1.5 km) of the fix',
  (select st_distance(approximate_location, 'SRID=4326;POINT(2.29448 48.85837)'::geography) < 1500
   from public.presence where user_id = :A::uuid));
select t.as_user(:C::uuid);
select update_presence(48.85840, 2.29450);           -- C, few metres from A
select t.as_admin();
select t.ok('two fixes in one cell store the identical point',
  (select count(distinct st_astext(approximate_location::geometry)) = 1
   from public.presence where user_id in (:A::uuid, :C::uuid)));

select t.as_user(:A::uuid);
select t.expect_err('client cannot UPDATE presence position/expiry',
  $q$update public.presence set expires_at = now() + interval '10 years'$q$, '42501');
update public.presence set availability_status = 'busy';
select t.as_admin();
select t.ok('client MAY toggle availability_status',
  (select availability_status = 'busy' from public.presence where user_id = :A::uuid));
update public.presence set availability_status = 'available' where user_id = :A::uuid;

-- everyone else goes online near A (B, D, F ~ within 5 km), E far away (Tokyo)
select t.as_user(:B::uuid); select update_presence(48.8606, 2.3376);
select t.as_user(:D::uuid); select update_presence(48.8530, 2.3499);
select t.as_user(:F::uuid); select update_presence(48.8700, 2.3000);
select t.as_user(:E::uuid); select update_presence(35.6586, 139.7454);

-- ---- 3. discovery output: no photos, coarse bands (H1, C1) ------------------
select t.as_user(:A::uuid);
create temp table disc as select * from nearby_users(10000);
grant select on disc to public;
select t.as_admin();
select t.ok('B (has a photo_url) is discoverable', (select count(*) = 1 from disc where user_id = :B::uuid));
select t.ok('NO discovery row carries a photo_url', (select count(*) filter (where photo_url is not null) = 0 from disc));
select t.ok('hidden user C is not discoverable', (select count(*) = 0 from disc where user_id = :C::uuid));
select t.ok('discovery-off user D is not discoverable', (select count(*) = 0 from disc where user_id = :D::uuid));
select t.ok('distance bands are coarse (>= 1 km)',
  (select count(*) filter (where distance_band in ('within 500 m')) = 0 from disc));

-- ---- 4. start_conversation honours discoverability (C3) ---------------------
select t.as_user(:A::uuid);
select t.expect_err('cannot force a chat with a HIDDEN profile',    format($q$select start_conversation(%L)$q$, :C), '42501');
select t.expect_err('cannot force a chat with discovery-OFF user',  format($q$select start_conversation(%L)$q$, :D), '42501');
select t.expect_err('cannot force a chat with someone far away',    format($q$select start_conversation(%L)$q$, :E), '42501');
select t.expect_err('client cannot request a ''random'' chat',      format($q$select start_conversation(%L, 'random')$q$, :B), '22023');
select t.expect_err('destination chat needs a public travel plan',  format($q$select start_conversation(%L, 'destination')$q$, :B), '42501');
select t.ok('chat with a visible nearby user works', (select start_conversation(:B::uuid) is not null));
select t.as_user(:B::uuid);
update public.presence set availability_status = 'invisible';
select t.as_user(:A::uuid);
select t.expect_err('cannot chat with an INVISIBLE user (even with an existing chat)',
  format($q$select start_conversation(%L)$q$, :B), '42501');
select t.as_service();
select t.ok('service-role random matcher can still create random chats',
  (select create_temporary_chat(:A::uuid, :F::uuid, 'random') is not null));
select t.as_admin();
update public.presence set availability_status = 'available' where user_id = :B::uuid;

-- ---- 5. blocking cuts off history + realtime (H3) ---------------------------
select t.as_user(:A::uuid);
create temp table ab as select start_conversation(:B::uuid) as chat_id;
grant select on ab to public;
insert into public.messages (chat_id, sender_id, content) select chat_id, :A::uuid, 'hi from A' from ab;
select t.as_user(:B::uuid);
insert into public.messages (chat_id, sender_id, content) select chat_id, :B::uuid, 'hi from B' from ab;
select t.ok('before block: B can read the history',
  (select count(*) = 2 from public.messages where chat_id = (select chat_id from ab)));
select t.as_user(:A::uuid);
insert into public.blocks (blocker_id, blocked_id) values (:A::uuid, :B::uuid);
select t.as_user(:B::uuid);
select t.ok('AFTER block: blocked user B reads ZERO messages',
  (select count(*) = 0 from public.messages where chat_id = (select chat_id from ab)));
select t.expect_err('AFTER block: B cannot post into the old chat',
  format($q$insert into public.messages (chat_id, sender_id, content) values (%L, %L, 'still here?')$q$,
         (select chat_id from ab), :B), '42501');
select t.as_user(:A::uuid);
select t.ok('after block: blocker A also no longer sees the thread',
  (select count(*) = 0 from public.messages where chat_id = (select chat_id from ab)));
select t.ok('list_blocked_users shows B to A',
  (select count(*) = 1 from list_blocked_users() where user_id = :B::uuid));
select t.as_user(:B::uuid);
select t.ok('list_blocked_users does NOT reveal the block to B',
  (select count(*) = 0 from list_blocked_users()));
select t.as_admin();
select t.ok('evidence preserved: messages still exist server-side',
  (select count(*) = 2 from public.messages where chat_id = (select chat_id from ab)));
select t.ok('both participant rows are removed',
  (select count(*) = 2 from public.chat_participants
   where chat_id = (select chat_id from ab) and participant_status = 'removed'));
select t.as_user(:A::uuid);
delete from public.blocks where blocker_id = :A::uuid and blocked_id = :B::uuid;
select t.ok('unblock removes the entry', (select count(*) = 0 from list_blocked_users()));

-- ---- 6. rate limiting -------------------------------------------------------
select t.as_user(:G::uuid);
select t.expect_err('rate_limit_hit is NOT callable by clients',
  format($q$select rate_limit_hit(%L, 'x', 1, 60)$q$, :G), '42501');
select t.expect_err('rate_limits table is NOT readable by clients', $q$select * from public.rate_limits$q$, '42501');
select t.expect_err('_assert_discoverable is NOT callable by clients',
  format($q$select _assert_discoverable(%L, %L, 'nearby')$q$, :G, :A), '42501');

select t.as_service();
select t.ok('rate_limit_hit: calls 1..3 allowed', (
  select count(*) = 3 from (select rate_limit_hit(:G::uuid, 'unit', 3, 60) from generate_series(1,3)) s));
select t.expect_err('rate_limit_hit: 4th call in window -> PT429',
  format($q$select rate_limit_hit(%L, 'unit', 3, 60)$q$, :G), 'PT429');

select t.as_user(:G::uuid);
do $$
declare n int := 0; hit boolean := false;
begin
  for i in 1..130 loop
    begin perform update_presence(40.0, -3.7); n := n + 1;
    exception when sqlstate 'PT429' then hit := true; exit; end;
  end loop;
  perform t.ok('update_presence allows exactly 120/hour then PT429', hit and n = 120);
end $$;

select t.as_user(:F::uuid);
select start_conversation(:A::uuid);
create temp table fa as select start_conversation(:A::uuid) as chat_id;
do $$
declare n int := 0; hit boolean := false; v_chat uuid := (select chat_id from fa);
begin
  for i in 1..70 loop
    begin
      insert into public.messages (chat_id, sender_id, content) values (v_chat, '00000000-0000-0000-0000-00000000000f', 'spam ' || i);
      n := n + 1;
    exception when sqlstate 'PT429' then hit := true; exit; end;
  end loop;
  perform t.ok('message flood: 60/min then PT429', hit and n = 60);
end $$;
do $$
declare n int := 0; hit boolean := false; r record;
begin
  for r in select ('10000000-0000-0000-0000-' || lpad(g::text, 12, '0'))::uuid as id
           from generate_series(1, 31) g order by g loop
    begin
      insert into public.connection_requests (id, sender_id, receiver_id, connection_type)
      values (gen_random_uuid(), '00000000-0000-0000-0000-00000000000f', r.id, 'FRIENDSHIP');
      n := n + 1;
    exception when sqlstate 'PT429' then hit := true; exit; end;
  end loop;
  perform t.ok('connection-request flood: 30/hour then PT429', hit and n = 30);
end $$;

-- ---- 7. retention ------------------------------------------------------------
select t.as_admin();
insert into public.presence (user_id, approximate_location, geohash, expires_at)
values ('10000000-0000-0000-0000-000000000001', 'POINT(2.3 48.8)'::geography, 'u09tun', now() - interval '3 hours')
on conflict (user_id) do update set expires_at = excluded.expires_at;
select purge_expired_ephemeral();
select t.ok('purge removes long-expired presence',
  (select count(*) = 0 from public.presence where user_id = '10000000-0000-0000-0000-000000000001'));
select t.ok('purge keeps live presence', (select count(*) >= 1 from public.presence where user_id = :A::uuid));
select t.as_user(:A::uuid);
select t.expect_err('purge is NOT callable by clients', $q$select purge_expired_ephemeral()$q$, '42501');

\o
\echo ALL PHASE-1 SQL CHECKS PASSED
