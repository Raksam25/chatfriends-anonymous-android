-- ChatFriends 0009: account deletion + safety follow-ups from the Phase 1 review.
--
--   1. reports no longer cascade away when either party's account is deleted.
--   2. delete_account_data(): server-side data wipe used by the delete-account Edge Function.
--   3. Block status is no longer observable by the blocked user (is_blocked grant, error text).
--   4. A message recipient can no longer mark the sender's messages 'deleted'.

-- ---------------------------------------------------------------------------
-- 1. Reports outlive both parties' accounts
-- ---------------------------------------------------------------------------
-- With ON DELETE CASCADE, deleting an account silently erased every report filed against it, so
-- the way to escape moderation was to delete the account. The ids are kept as plain uuids (no FK):
-- after deletion they are pseudonymous, and they still correlate repeat offenders and let a
-- moderator see who reported whom. Evidence for unresolved reports is snapshotted to private
-- storage by the delete-account function *before* the chat is removed.
alter table public.reports drop constraint reports_reporter_id_fkey;
alter table public.reports drop constraint reports_reported_user_id_fkey;

comment on column public.reports.reporter_id is
  'Reporting user. Deliberately NOT a foreign key: reports are retained after account deletion.';
comment on column public.reports.reported_user_id is
  'Reported user. Deliberately NOT a foreign key: reports are retained after account deletion.';

-- ---------------------------------------------------------------------------
-- 2. delete_account_data: called ONLY by the delete-account Edge Function (service role)
-- ---------------------------------------------------------------------------
-- Order matters: freeze the account first (every RPC re-checks account_status = 'active', so
-- nothing can act as this user mid-delete), then remove their chats entirely, then the function
-- deletes the auth user, which cascades profile, preferences, connections, requests and blocks.
-- Removing whole chat rooms (not just the user's rows) is deliberate: the schema cannot keep
-- one party's messages without a participant row, and an orphaned room would leave the other
-- person's messages readable with no counterpart. This matches the in-app promise that deleting
-- an account permanently deletes chats.
create or replace function public.delete_account_data(p_user uuid)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if p_user is null then
    raise exception 'invalid user' using errcode = '22023';
  end if;

  update public.users set account_status = 'deleted' where id = p_user;

  delete from public.chat_rooms cr
   where exists (
     select 1 from public.chat_participants cp
     where cp.chat_id = cr.id and cp.user_id = p_user
   );

  delete from public.match_queue where user_id = p_user;
  delete from public.presence    where user_id = p_user;
end;
$$;

revoke all on function public.delete_account_data(uuid) from public, anon, authenticated;
grant execute on function public.delete_account_data(uuid) to service_role;

-- ---------------------------------------------------------------------------
-- 3. The blocked user must not be able to learn they were blocked
-- ---------------------------------------------------------------------------
-- 3a. is_blocked() let any authenticated user ask "did X block me?". RLS no longer needs it.
drop policy connection_requests_insert_sender on public.connection_requests;
create policy connection_requests_insert_sender on public.connection_requests
  for insert to authenticated
  with check (
    sender_id = (select auth.uid())
    and request_status = 'pending'
    and (chat_id is null or public.is_chat_member(chat_id, (select auth.uid())))
  );

-- The block check moves into a SECURITY DEFINER trigger and fails with the same error a failed
-- RLS check produces, so a rejected request looks identical whether or not a block exists.
create or replace function public.trg_connection_request_not_blocked()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if public.is_blocked(new.sender_id, new.receiver_id) then
    raise exception 'new row violates row-level security policy for table "connection_requests"'
      using errcode = '42501';
  end if;
  return new;
end;
$$;
revoke all on function public.trg_connection_request_not_blocked() from public, anon, authenticated;

create trigger connection_requests_block_check
  before insert on public.connection_requests
  for each row execute function public.trg_connection_request_not_blocked();

revoke execute on function public.is_blocked(uuid, uuid) from authenticated;

-- 3b. create_temporary_chat raised 'blocked', which start_conversation passed straight to the
-- caller. Use the same generic error as every other "you can't chat with this person" case.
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
    raise exception 'not_discoverable' using errcode = '42501';
  end if;

  if p_discovery_type <> 'random' then
    perform public._assert_discoverable(p_caller, p_target, p_discovery_type);
  end if;

  perform pg_advisory_xact_lock(hashtextextended(least(p_caller, p_target)::text || greatest(p_caller, p_target)::text, 0));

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

  perform public.rate_limit_hit(p_caller, 'new_chat', 40, 3600);

  insert into public.chat_rooms (chat_type, discovery_type, status, expires_at)
  values ('temporary', p_discovery_type, 'open', now() + interval '24 hours')
  returning id into v_chat;

  insert into public.chat_participants (chat_id, user_id, temporary_alias)
  values
    (v_chat, p_caller, public.alias_from_seed(p_caller::text || ':' || p_target::text)),
    (v_chat, p_target, public.alias_from_seed(p_target::text || ':' || p_caller::text));

  return v_chat;
end;
$$;

-- ---------------------------------------------------------------------------
-- 4. Recipients may only acknowledge messages, never delete them
-- ---------------------------------------------------------------------------
-- The old WITH CHECK constrained *who* could update, not *what* they set, so a harasser could
-- flip the victim's messages to 'deleted' (hiding them in the client) just before being reported.
drop policy messages_update_receipts_by_recipient on public.messages;
create policy messages_update_receipts_by_recipient on public.messages
  for update to authenticated
  using (sender_id <> (select auth.uid()) and public.is_chat_member(chat_id, (select auth.uid())))
  with check (sender_id <> (select auth.uid())
              and public.is_chat_member(chat_id, (select auth.uid()))
              and message_status in ('delivered', 'read'));
