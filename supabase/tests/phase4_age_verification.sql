\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on
\pset format unaligned
\o /dev/null

\set A '''00000000-0000-0000-0000-00000000000a'''
\set B '''00000000-0000-0000-0000-00000000000b'''
\set C '''00000000-0000-0000-0000-00000000000c'''

grant all on all tables in schema public to service_role;   -- real Supabase does this; the stub predates the tables

insert into auth.users (id, raw_user_meta_data)
select id, '{"date_of_birth":"1990-01-01"}'::jsonb from (values (:A::uuid),(:B::uuid),(:C::uuid)) v(id);

-- ---- 1. clients cannot touch the machinery ------------------------------------
select t.as_user(:A::uuid);
select t.expect_err('client cannot begin a verification', format('select public.begin_age_verification(%L,%L,%L,%L)', :A, 'mock', 'r0', null), '42501');
select t.expect_err('client cannot complete a verification', format('select public.complete_age_verification(%L,%L,%L)', 'mock', 'r0', 'verified'), '42501');
select t.expect_err('client cannot read age_verifications', 'select * from public.age_verifications', '42501');
select t.ok('my_age_verification: unverified by default', public.my_age_verification() = 'unverified');
select t.expect_err('DATING is locked while unverified',
  format('insert into public.user_intents (user_id, intent_type) values (%L,%L)', :A, 'DATING'), '42501');

-- ---- 2. begin ---------------------------------------------------------------------
select t.as_service();
select t.ok('no pending attempt yet', public.pending_age_verification(:A::uuid) is null);
select t.ok('begin -> pending', (public.begin_age_verification(:A::uuid, 'mock', 'ref-a1', 'https://v.example/a1')) ->> 'status' = 'pending');
select t.ok('pending is visible', public.pending_age_verification(:A::uuid) ->> 'url' = 'https://v.example/a1');
select t.ok('begin again returns the same attempt',
  (public.begin_age_verification(:A::uuid, 'mock', 'ref-a2', 'https://v.example/a2')) ->> 'url' = 'https://v.example/a1');
select t.ok('only one attempt row', (select count(*) from public.age_verifications where user_id = :A::uuid) = 1);
select t.as_user(:A::uuid);
select t.ok('my_age_verification: pending', public.my_age_verification() = 'pending');

-- ---- 3. a profile created mid-verification starts as pending -----------------------
select t.as_admin();
insert into public.profiles (user_id, display_name) values (:A::uuid, 'alice');
select t.ok('new profile inherits pending', (select verified_status = 'pending' from public.profiles where user_id = :A::uuid));
select t.as_user(:A::uuid);
select t.expect_err('client cannot set verified_status',
  format('update public.profiles set verified_status = %L where user_id = %L', 'verified', :A), '42501');

-- ---- 4. verdicts ---------------------------------------------------------------------
select t.as_service();
select t.expect_err('unknown reference', format('select public.complete_age_verification(%L,%L,%L)', 'mock', 'nope', 'verified'), 'P0002');
select t.expect_err('invalid result', format('select public.complete_age_verification(%L,%L,%L)', 'mock', 'ref-a1', 'maybe'), '22023');
select t.expect_err('provider is part of the key', format('select public.complete_age_verification(%L,%L,%L)', 'other', 'ref-a1', 'verified'), 'P0002');
select t.ok('verified', (public.complete_age_verification('mock', 'ref-a1', 'verified')) ->> 'status' = 'verified');
select t.ok('users.verified set', (select verified from public.users where id = :A::uuid));
select t.ok('profile synced', (select verified_status = 'verified' from public.profiles where user_id = :A::uuid));
select t.ok('repeat is idempotent', (public.complete_age_verification('mock', 'ref-a1', 'verified')) ->> 'already' = 'true');
select t.expect_err('a contradicting verdict is refused', format('select public.complete_age_verification(%L,%L,%L)', 'mock', 'ref-a1', 'rejected'), 'P0001');
select t.ok('still verified', (select verified from public.users where id = :A::uuid));
select t.expect_err('cannot begin when already verified', format('select public.begin_age_verification(%L,%L,%L,%L)', :A, 'mock', 'ref-a3', null), 'P0001');
select t.as_user(:A::uuid);
select t.ok('my_age_verification: verified', public.my_age_verification() = 'verified');
insert into public.user_intents (user_id, intent_type) values (:A::uuid, 'DATING');
select t.ok('DATING unlocked after verification', (select count(*) from public.user_intents where intent_type = 'DATING') = 1);

-- ---- 5. rejection, retry ---------------------------------------------------------------
select t.as_service();
select public.begin_age_verification(:B::uuid, 'mock', 'ref-b1', null);
select t.ok('rejected', (public.complete_age_verification('mock', 'ref-b1', 'rejected', 'document unreadable')) ->> 'status' = 'rejected');
select t.ok('rejection does not verify', not (select verified from public.users where id = :B::uuid));
select t.as_user(:B::uuid);
select t.ok('my_age_verification: rejected', public.my_age_verification() = 'rejected');
select t.as_service();
select t.ok('may try again after a rejection', (public.begin_age_verification(:B::uuid, 'mock', 'ref-b2', null)) ->> 'status' = 'pending');

-- ---- 6. expiry ---------------------------------------------------------------------------
select t.as_admin();
update public.age_verifications set expires_at = now() - interval '1 minute' where provider_ref = 'ref-b2';
select t.as_service();
select t.ok('expired attempt is not "pending"', public.pending_age_verification(:B::uuid) is null);
select t.ok('begin opens a fresh attempt', (public.begin_age_verification(:B::uuid, 'mock', 'ref-b3', null)) ->> 'already' = 'false');
select t.ok('old one marked expired', (select status = 'expired' from public.age_verifications where provider_ref = 'ref-b2'));
select t.ok('a late verdict on an expired attempt is still honoured',
  (public.complete_age_verification('mock', 'ref-b2', 'verified')) ->> 'status' = 'verified');
select t.ok('B verified', (select verified from public.users where id = :B::uuid));

-- ---- 7. rate limit: 5 attempts per day ---------------------------------------------------
select t.as_service();
select public.begin_age_verification(:C::uuid, 'mock', 'c' || g, null) ,
       public.complete_age_verification('mock', 'c' || g, 'rejected')
from generate_series(1, 5) g;
select t.expect_err('6th attempt in a day is rate limited',
  format('select public.begin_age_verification(%L,%L,%L,%L)', :C, 'mock', 'c6', null), 'PT429');

-- ---- 8. deletion removes the records -----------------------------------------------------
select t.as_admin();
delete from auth.users where id = :C::uuid;
select t.ok('verification rows are deleted with the account', (select count(*) from public.age_verifications where user_id = :C::uuid) = 0);

select t.as_admin();
\o
\echo ALL PHASE-4 SQL CHECKS PASSED
