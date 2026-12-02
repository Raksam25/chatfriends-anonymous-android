\set ON_ERROR_STOP on
\set QUIET on
\pset tuples_only on
\pset format unaligned
\o /dev/null

\set A '''00000000-0000-0000-0000-00000000000a'''
\set B '''00000000-0000-0000-0000-00000000000b'''

grant all on all tables in schema public to service_role;
insert into auth.users (id, raw_user_meta_data)
select id, '{"date_of_birth":"1990-01-01"}'::jsonb from (values (:A::uuid),(:B::uuid)) v(id);
select t.as_user(:A::uuid); select update_presence(48.8584, 2.2945);
select t.as_user(:B::uuid); select update_presence(48.8606, 2.3376);
select t.as_service();
create temp table chats as select create_temporary_chat(:A::uuid, :B::uuid, 'random') as ab;
grant select on chats to public;

select t.as_user(:A::uuid);
insert into public.messages (chat_id, sender_id, content) select ab, :A::uuid, 'hello' from chats;
insert into public.messages (chat_id, sender_id, message_type, content) select ab, :A::uuid, 'text', 'explicit text' from chats;
select t.ok('a member can send text', (select count(*) from public.messages) = 2);

select t.expect_err('client cannot send an image message',
  format('insert into public.messages (chat_id, sender_id, message_type, content) select ab, %L, %L, %L from chats', :A, 'image', 'other-chat/secret.jpg'), '42501');
select t.expect_err('client cannot send an audio message',
  format('insert into public.messages (chat_id, sender_id, message_type, content) select ab, %L, %L, %L from chats', :A, 'audio', 'x.m4a'), '42501');
select t.expect_err('client cannot forge a system message',
  format('insert into public.messages (chat_id, sender_id, message_type, content) select ab, %L, %L, %L from chats', :A, 'system', 'Profiles revealed'), '42501');

-- the backend can still write them
select t.as_admin();
insert into public.messages (chat_id, sender_id, message_type, content) select ab, :A::uuid, 'system', 'Chat ended' from chats;
select t.ok('backend can insert a system message', (select count(*) from public.messages where message_type = 'system') = 1);

\o
\echo ALL PHASE-5 SQL CHECKS PASSED
