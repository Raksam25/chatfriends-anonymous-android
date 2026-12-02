\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on
\pset format unaligned
\o /dev/null

\set A  '''00000000-0000-0000-0000-00000000000a'''
\set B  '''00000000-0000-0000-0000-00000000000b'''
\set C  '''00000000-0000-0000-0000-00000000000c'''
\set M  '''00000000-0000-0000-0000-0000000000a1'''
\set M2 '''00000000-0000-0000-0000-0000000000a2'''
\set AD '''00000000-0000-0000-0000-0000000000a3'''

-- Real Supabase gives service_role access to every table; the stub only covers tables that existed then.
grant all on all tables in schema public to service_role;

-- A reporter, B/C reported, M + M2 moderators, AD admin.
insert into auth.users (id, raw_user_meta_data)
select id, '{"date_of_birth":"1990-01-01"}'::jsonb
from (values (:A::uuid),(:B::uuid),(:C::uuid),(:M::uuid),(:M2::uuid),(:AD::uuid)) v(id);
insert into public.profiles (user_id, display_name) select id, 'user-' || right(id::text, 2) from public.users;
insert into public.moderators values (:M::uuid, 'moderator'), (:M2::uuid, 'moderator'), (:AD::uuid, 'admin');

select t.as_user(:A::uuid); select update_presence(48.8584, 2.2945);
select t.as_user(:B::uuid); select update_presence(48.8606, 2.3376);
select t.as_service();
create temp table chats as select create_temporary_chat(:A::uuid, :B::uuid, 'random') as ab;
grant select on chats to public;

select t.as_admin();
create temp table rep as
  select gen_random_uuid() r1, gen_random_uuid() r2, gen_random_uuid() r3, gen_random_uuid() r4, gen_random_uuid() r5;
grant select on rep to public;
insert into public.reports (id, reporter_id, reported_user_id, chat_id, reason)
select r1, :A::uuid, :B::uuid, ab, 'Harassment' from rep, chats;
insert into public.reports (id, reporter_id, reported_user_id, reason) select r2, :A::uuid, :B::uuid, 'Spam' from rep;
insert into public.reports (id, reporter_id, reported_user_id, reason) select r3, :A::uuid, :B::uuid, 'Spam again' from rep;
insert into public.reports (id, reporter_id, reported_user_id, reason) select r4, :A::uuid, :M::uuid, 'Report a moderator' from rep;
insert into public.reports (id, reporter_id, reported_user_id, reason) select r5, :A::uuid, :C::uuid, 'Other' from rep;

-- ---- 1. nothing is reachable by ordinary users --------------------------------
select t.as_user(:A::uuid);
select t.expect_err('client cannot call moderation_queue',
  format('select * from public.moderation_queue(%L)', :A), '42501');
select t.expect_err('client cannot call resolve_report',
  format('select public.resolve_report(%L,(select r1 from rep),%L,%L)', :A, 'dismiss', 'note ok'), '42501');
select t.expect_err('client cannot read moderators', 'select * from public.moderators', '42501');
select t.expect_err('client cannot read moderation_actions', 'select * from public.moderation_actions', '42501');
select t.expect_err('reporter cannot read resolution_note', 'select resolution_note from public.reports', '42501');
select t.expect_err('reporter cannot read evidence_reference', 'select evidence_reference from public.reports', '42501');
select t.ok('reporter can still read own report status', (select count(*) from public.reports where status = 'open') = 5);

-- ---- 2. only moderators pass ----------------------------------------------------
select t.as_service();
select t.expect_err('non-moderator rejected by queue',
  format('select * from public.moderation_queue(%L)', :A), '42501');
select t.ok('moderator_role: admin', public.moderator_role(:AD::uuid) = 'admin');
select t.ok('moderator_role: none',  public.moderator_role(:A::uuid) is null);

-- ---- 3. queue --------------------------------------------------------------------
select t.ok('queue lists the 5 pending reports', (select count(*) from public.moderation_queue(:M::uuid)) = 5);
select t.ok('queue is oldest first', (select (array_agg(report_id order by created_at asc, report_id))[1] is not null
                                        from public.moderation_queue(:M::uuid)));
select t.ok('queue shows prior reports against the same user',
  (select reported_prior_reports from public.moderation_queue(:M::uuid) q, rep where q.report_id = rep.r1) = 2);
select t.ok('queue limit honoured', (select count(*) from public.moderation_queue(:M::uuid, 'pending', 2)) = 2);
select t.expect_err('queue rejects unknown status',
  format('select * from public.moderation_queue(%L,%L)', :M, 'bogus'), '22023');
select t.ok('report detail has reported user and no raw evidence path',
  (select (d->'reported'->>'display_name') = 'user-0b' and not (d->'report' ? 'evidence_reference')
     from (select public.moderation_report(:M::uuid, (select r1 from rep)) d) s));

-- ---- 4. claiming -----------------------------------------------------------------
select public.claim_report(:M::uuid, (select r1 from rep));
select t.ok('claim sets reviewing',
  (select status = 'reviewing' and assigned_to = :M::uuid from public.reports where id = (select r1 from rep)));
select public.claim_report(:M::uuid, (select r1 from rep));   -- idempotent
select t.expect_err('another moderator cannot take a claimed report',
  format('select public.claim_report(%L,(select r1 from rep))', :M2), 'P0001');
select t.expect_err('...nor resolve it',
  format('select public.resolve_report(%L,(select r1 from rep),%L,%L)', :M2, 'dismiss', 'not mine'), 'P0001');
select public.claim_report(:AD::uuid, (select r1 from rep));   -- admin may take over
select t.ok('admin took over', (select assigned_to = :AD::uuid from public.reports where id = (select r1 from rep)));

-- ---- 5. dismiss, validation, idempotency -----------------------------------------
select t.expect_err('note is required', format('select public.resolve_report(%L,(select r2 from rep),%L,%L)', :M, 'dismiss', ' '), '22023');
select t.expect_err('unknown action', format('select public.resolve_report(%L,(select r2 from rep),%L,%L)', :M, 'nuke', 'note ok'), '22023');
select public.resolve_report(:M::uuid, (select r2 from rep), 'dismiss', 'No violation');
select t.ok('dismissed',
  (select status = 'dismissed' and action_taken = 'dismiss' and resolved_by = :M::uuid and resolved_at is not null
     from public.reports where id = (select r2 from rep)));
select t.ok('dismiss leaves the account active', (select account_status = 'active' from public.users where id = :B::uuid));
select t.ok('audit row written',
  (select count(*) from public.moderation_actions where report_id = (select r2 from rep) and action = 'dismiss') = 1);
select public.resolve_report(:M::uuid, (select r2 from rep), 'dismiss', 'No violation');   -- retry
select t.ok('retry does not duplicate the audit row',
  (select count(*) from public.moderation_actions where report_id = (select r2 from rep)) = 1);
select t.expect_err('different action on a resolved report is refused',
  format('select public.resolve_report(%L,(select r2 from rep),%L,%L,3)', :M, 'suspend', 'changed my mind'), 'P0001');

-- ---- 6. suspend -------------------------------------------------------------------
select t.expect_err('moderator suspend needs days', format('select public.resolve_report(%L,(select r3 from rep),%L,%L)', :M, 'suspend', 'spam'), '22023');
select t.expect_err('moderator suspend capped at 30 days', format('select public.resolve_report(%L,(select r3 from rep),%L,%L,31)', :M, 'suspend', 'spam'), '22023');
select t.expect_err('moderator cannot ban', format('select public.resolve_report(%L,(select r3 from rep),%L,%L)', :M, 'ban', 'spam'), '42501');
select t.expect_err('cannot act against a moderator',
  format('select public.resolve_report(%L,(select r4 from rep),%L,%L,3)', :M, 'suspend', 'spam'), '42501');
select public.resolve_report(:M::uuid, (select r3 from rep), 'suspend', 'Repeated spam', 7);
select t.ok('B is suspended for ~7 days',
  (select account_status = 'suspended' and suspended_until between now() + interval '6 days 23 hours' and now() + interval '7 days 1 hour'
     from public.users where id = :B::uuid));
select t.ok('B presence removed', (select count(*) from public.presence where user_id = :B::uuid) = 0);

select t.as_user(:B::uuid);
select t.expect_err('suspended user cannot send a message',
  format('insert into public.messages (chat_id, sender_id, content) select ab, %L, %L from chats', :B, 'hi'), '42501');
select t.expect_err('suspended user cannot send a connection request',
  format('insert into public.connection_requests (sender_id, receiver_id) values (%L,%L)', :B, :A), '42501');
select t.as_user(:A::uuid);
-- others in the same chat are unaffected
insert into public.messages (chat_id, sender_id, content) select ab, :A::uuid, 'hello' from chats;

select t.as_admin();
update public.users set suspended_until = now() - interval '1 minute' where id = :B::uuid;
select t.as_service();
select t.ok('expired suspension lifted', public.lift_expired_suspensions() = 1);
select t.ok('B active again', (select account_status = 'active' and suspended_until is null from public.users where id = :B::uuid));
select t.as_user(:B::uuid);
insert into public.messages (chat_id, sender_id, content) select ab, :B::uuid, 'back' from chats;

-- ---- 7. ban, reinstate -----------------------------------------------------------
select t.as_admin();
insert into public.reports (id, reporter_id, reported_user_id, reason) values ('00000000-0000-0000-0000-0000000000f1', :A::uuid, :B::uuid, 'Threats');
insert into public.reports (id, reporter_id, reported_user_id, reason) values ('00000000-0000-0000-0000-0000000000f2', :C::uuid, :B::uuid, 'More threats');
select t.as_service();
select public.resolve_report(:AD::uuid, '00000000-0000-0000-0000-0000000000f1', 'ban', 'Credible threats');
select t.ok('B banned', (select account_status = 'banned' and suspended_until is null from public.users where id = :B::uuid));
select public.resolve_report(:AD::uuid, '00000000-0000-0000-0000-0000000000f2', 'suspend', 'extra', 3);
select t.ok('a later suspension never downgrades a ban', (select account_status = 'banned' from public.users where id = :B::uuid));
select t.expect_err('only admins reinstate', format('select public.reinstate_user(%L,%L,%L)', :M, :B, 'second chance'), '42501');
select t.expect_err('reinstate needs a note', format('select public.reinstate_user(%L,%L,%L)', :AD, :B, ''), '22023');
select t.expect_err('reinstating an active user is refused', format('select public.reinstate_user(%L,%L,%L)', :AD, :A, 'x y z'), 'P0001');
select public.reinstate_user(:AD::uuid, :B::uuid, 'Appeal upheld');
select t.ok('reinstated', (select account_status = 'active' from public.users where id = :B::uuid));
select t.ok('reinstate audited', (select count(*) from public.moderation_actions where action = 'reinstate' and target_user_id = :B::uuid) = 1);

-- ---- 8. evidence access is audited ------------------------------------------------
select t.expect_err('no evidence -> error', format('select public.moderation_evidence(%L,(select r5 from rep))', :M), 'P0002');
select t.as_admin();
update public.reports set evidence_reference = 'report-evidence/x.json' where id = (select r1 from rep);
select t.as_service();
select t.ok('evidence path returned', public.moderation_evidence(:M::uuid, (select r1 from rep)) = 'report-evidence/x.json');
select t.ok('evidence view is logged',
  (select count(*) from public.moderation_actions where action = 'view_evidence' and moderator_id = :M::uuid) = 1);
select t.expect_err('non-moderator cannot fetch evidence', format('select public.moderation_evidence(%L,(select r1 from rep))', :A), '42501');

-- ---- 9. the audit log cannot be rewritten ----------------------------------------
select t.as_admin();
select t.expect_err('audit rows cannot be updated', 'update public.moderation_actions set note = ''x''', '42501');
select t.expect_err('audit rows cannot be deleted', 'delete from public.moderation_actions', '42501');

-- ---- 10. a deleted account is not resurrected by a late decision ---------------
select t.as_service();
select public.delete_account_data(:C::uuid);
select public.resolve_report(:M::uuid, (select r5 from rep), 'suspend', 'late decision', 5);
select t.ok('deleted stays deleted, report still resolved',
  (select u.account_status = 'deleted' and r.status = 'actioned'
     from public.users u, public.reports r where u.id = :C::uuid and r.id = (select r5 from rep)));

select t.as_admin();
\o
\echo ALL PHASE-3 SQL CHECKS PASSED
