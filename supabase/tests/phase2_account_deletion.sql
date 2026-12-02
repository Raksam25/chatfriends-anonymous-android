\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on
\pset format unaligned
\o /dev/null

\set A '''00000000-0000-0000-0000-00000000000a'''
\set B '''00000000-0000-0000-0000-00000000000b'''
\set C '''00000000-0000-0000-0000-00000000000c'''

-- A = reporter, B = the account that will be deleted, C = B's chat partner.
insert into auth.users (id, raw_user_meta_data)
select id, '{"date_of_birth":"1990-01-01"}'::jsonb
from (values (:A::uuid),(:B::uuid),(:C::uuid)) v(id);
insert into public.profiles (user_id, display_name) select id, 'user-' || right(id::text, 2) from public.users;

-- everyone nearby so discoverability checks pass
select t.as_user(:A::uuid); select update_presence(48.8584, 2.2945);
select t.as_user(:B::uuid); select update_presence(48.8606, 2.3376);
select t.as_user(:C::uuid); select update_presence(48.8530, 2.3499);

-- chats: A-B and B-C (service role, as the random matcher would)
select t.as_service();
create temp table chats as
  select create_temporary_chat(:A::uuid, :B::uuid, 'random') as ab,
         create_temporary_chat(:B::uuid, :C::uuid, 'random') as bc;
grant select on chats to public;
select t.as_user(:B::uuid);
insert into public.messages (chat_id, sender_id, content) select bc, :B::uuid, 'hello C' from chats;
select t.as_user(:C::uuid);
insert into public.messages (chat_id, sender_id, content) select bc, :C::uuid, 'hello B' from chats;

-- ---- 1. reports survive deletion (H4) ----------------------------------------
select t.as_admin();
insert into public.reports (id, reporter_id, reported_user_id, chat_id, reason)
select gen_random_uuid(), :A::uuid, :B::uuid, ab, 'Harassment' from chats;   -- A reports B (to be deleted)
insert into public.reports (id, reporter_id, reported_user_id, chat_id, reason)
select gen_random_uuid(), :B::uuid, :C::uuid, bc, 'Spam' from chats;         -- B reports C (B is the reporter)

-- ---- 2. delete_account_data is service-role only ------------------------------
select t.as_user(:A::uuid);
select t.expect_err('clients cannot call delete_account_data',
  format($q$select delete_account_data(%L)$q$, :B), '42501');

-- ---- 3. the wipe ----------------------------------------------------------------
select t.as_service();
select delete_account_data(:B::uuid);
select t.as_admin();
select t.ok('account is frozen as deleted before the auth user goes',
  (select account_status = 'deleted' from public.users where id = :B::uuid));
select t.ok('B''s chat rooms are gone (both of them)',
  (select count(*) = 0 from public.chat_rooms where id in (select ab from chats union select bc from chats)));
select t.ok('B''s messages are gone',
  (select count(*) = 0 from public.messages where chat_id in (select ab from chats union select bc from chats)));
select t.ok('partner C is left with no orphaned chat rows',
  (select count(*) = 0 from public.chat_participants where user_id = :C::uuid));
select t.ok('B''s presence is gone', (select count(*) = 0 from public.presence where user_id = :B::uuid));

-- a frozen account cannot act, even before the auth row is removed
select t.as_user(:B::uuid);
select t.expect_err('a frozen (deleted) account cannot act any more',
  $q$select update_presence(1, 1)$q$, '42501');

-- the Edge Function then calls auth.admin.deleteUser; simulate with a direct delete
select t.as_admin();
delete from auth.users where id = :B::uuid;
select t.ok('public.users row cascaded away', (select count(*) = 0 from public.users where id = :B::uuid));
select t.ok('profile cascaded away', (select count(*) = 0 from public.profiles where user_id = :B::uuid));
select t.ok('report AGAINST the deleted user is retained',
  (select count(*) = 1 from public.reports where reported_user_id = :B::uuid));
select t.ok('report FILED BY the deleted user is retained',
  (select count(*) = 1 from public.reports where reporter_id = :B::uuid));
select t.ok('both reports are intact after the chats were deleted (chat_id nulled, not row deleted)',
  (select count(*) = 2 from public.reports where chat_id is null));
select t.ok('unrelated users are untouched',
  (select count(*) = 2 from public.users where id in (:A::uuid, :C::uuid)));

-- ---- 4. block status is not observable by the blocked user ------------------------
select t.as_user(:A::uuid);
select t.ok('A can still chat with C before any block', (select start_conversation(:C::uuid) is not null));
insert into public.blocks (blocker_id, blocked_id) values (:A::uuid, :C::uuid);   -- A blocks C

select t.as_user(:C::uuid);
select t.expect_err('is_blocked() is no longer callable by clients',
  format($q$select is_blocked(%L, %L)$q$, :A, :C), '42501');
select t.expect_err('blocked user cannot send A a connection request',
  format($q$insert into public.connection_requests (id, sender_id, receiver_id, connection_type)
            values (gen_random_uuid(), %L, %L, 'FRIENDSHIP')$q$, :C, :A), '42501');
do $$
declare v_msg text;
begin
  begin
    perform start_conversation('00000000-0000-0000-0000-00000000000a'::uuid);
  exception when others then v_msg := sqlerrm; end;
  perform t.ok('start_conversation error does NOT say "blocked" (got: ' || coalesce(v_msg, '<none>') || ')',
               v_msg = 'not_discoverable');
end $$;
do $$
declare v_msg text;
begin
  begin
    insert into public.connection_requests (id, sender_id, receiver_id, connection_type)
    values (gen_random_uuid(), '00000000-0000-0000-0000-00000000000c', '00000000-0000-0000-0000-00000000000a', 'FRIENDSHIP');
  exception when others then v_msg := sqlerrm; end;
  perform t.ok('request rejection looks like an ordinary RLS failure',
               v_msg like 'new row violates row-level security policy%' and v_msg not ilike '%block%');
end $$;

-- non-blocked pairs are unaffected by the policy rewrite
select t.as_admin();
delete from public.blocks;
select t.as_user(:A::uuid);
insert into public.connection_requests (id, sender_id, receiver_id, connection_type)
values (gen_random_uuid(), :A::uuid, :C::uuid, 'FRIENDSHIP');
select t.as_admin();
select t.ok('connection request between unblocked users still works',
  (select count(*) = 1 from public.connection_requests where sender_id = :A::uuid and receiver_id = :C::uuid));

-- ---- 5. recipients cannot delete the sender's messages -----------------------------
select t.as_user(:A::uuid);
create temp table ac as select start_conversation(:C::uuid) as chat_id;
grant select on ac to public;
insert into public.messages (id, chat_id, sender_id, content)
select '99999999-0000-0000-0000-000000000001'::uuid, chat_id, :A::uuid, 'evidence' from ac;

select t.as_user(:C::uuid);
select t.expect_err('recipient CANNOT mark the sender''s message deleted',
  $q$update public.messages set message_status = 'deleted' where id = '99999999-0000-0000-0000-000000000001'$q$, '42501');
update public.messages set message_status = 'read', read_at = now() where id = '99999999-0000-0000-0000-000000000001';
select t.as_admin();
select t.ok('recipient CAN still mark it read',
  (select message_status = 'read' from public.messages where id = '99999999-0000-0000-0000-000000000001'));
select t.as_user(:A::uuid);
do $$
declare n int;
begin
  update public.messages set message_status = 'deleted' where id = '99999999-0000-0000-0000-000000000001';
  get diagnostics n = row_count;
  perform t.ok('sender cannot alter their own message status either (0 rows)', n = 0);
end $$;
select t.as_admin();
select t.ok('message content is intact', (select content = 'evidence' from public.messages
  where id = '99999999-0000-0000-0000-000000000001'));

\o
\echo ALL PHASE-2 SQL CHECKS PASSED
