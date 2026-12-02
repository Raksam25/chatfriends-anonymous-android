-- ChatFriends 0002: Row Level Security. Default is deny; every allowed path is a named policy.

alter table public.users                 enable row level security;
alter table public.profiles              enable row level security;
alter table public.user_intents          enable row level security;
alter table public.interests             enable row level security;
alter table public.user_interests        enable row level security;
alter table public.discovery_preferences enable row level security;
alter table public.presence              enable row level security;
alter table public.discovery_sessions    enable row level security;
alter table public.match_queue           enable row level security;
alter table public.chat_rooms            enable row level security;
alter table public.chat_participants     enable row level security;
alter table public.messages              enable row level security;
alter table public.connection_requests   enable row level security;
alter table public.connections           enable row level security;
alter table public.blocks                enable row level security;
alter table public.reports               enable row level security;
alter table public.device_endpoints      enable row level security;
alter table public.travel_plans          enable row level security;

-- ---------------------------------------------------------------------------
-- Privileges: anon gets nothing; authenticated gets column-level writes on
-- tables where some columns are server-controlled (verified, status, reveal...).
-- ---------------------------------------------------------------------------
revoke all on all tables in schema public from anon;
revoke all on public.match_queue from authenticated;

revoke insert, update, delete on public.users from authenticated;
grant insert (id, date_of_birth) on public.users to authenticated;
grant update (last_login_at) on public.users to authenticated;

revoke insert, update, delete on public.profiles from authenticated;
grant insert (user_id, display_name, bio, photo_url, gender, city, country, profile_visibility)
  on public.profiles to authenticated;
grant update (display_name, bio, photo_url, gender, city, country, profile_visibility)
  on public.profiles to authenticated;

revoke insert, update, delete on public.interests from authenticated;
revoke insert, update, delete on public.chat_rooms from authenticated;
revoke insert, update, delete on public.connections from authenticated;

revoke update on public.chat_participants from authenticated;
grant update (participant_status) on public.chat_participants to authenticated;

revoke update on public.messages from authenticated;
grant update (delivered_at, read_at, message_status) on public.messages to authenticated;
revoke insert on public.messages from authenticated;
grant insert (id, chat_id, sender_id, message_type, content, expires_at) on public.messages to authenticated;

revoke insert, update on public.connection_requests from authenticated;
grant insert (id, sender_id, receiver_id, chat_id, connection_type) on public.connection_requests to authenticated;
grant update (request_status, responded_at) on public.connection_requests to authenticated;
revoke delete on public.connection_requests from authenticated;

revoke insert, update, delete on public.reports from authenticated;
grant insert (id, reporter_id, reported_user_id, chat_id, reason, description) on public.reports to authenticated;

-- ---------------------------------------------------------------------------
-- users
-- ---------------------------------------------------------------------------
create policy users_select_self on public.users
  for select to authenticated using (id = (select auth.uid()));
create policy users_insert_self on public.users
  for insert to authenticated with check (id = (select auth.uid()));
create policy users_update_self on public.users
  for update to authenticated using (id = (select auth.uid())) with check (id = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- profiles: real profile is visible only to self or a mutual (active) connection.
-- Phone/email are not in this table at all.
-- ---------------------------------------------------------------------------
create policy profiles_select_self_or_connected on public.profiles
  for select to authenticated
  using ((select auth.uid()) = user_id or public.are_connected((select auth.uid()), user_id));
create policy profiles_insert_self on public.profiles
  for insert to authenticated with check ((select auth.uid()) = user_id);
create policy profiles_update_self on public.profiles
  for update to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

-- ---------------------------------------------------------------------------
-- Self-owned preference tables
-- ---------------------------------------------------------------------------
create policy user_intents_all_self on public.user_intents
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy interests_select_all on public.interests
  for select to authenticated using (true);

create policy user_interests_all_self on public.user_interests
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy discovery_preferences_all_self on public.discovery_preferences
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy discovery_sessions_all_self on public.discovery_sessions
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy device_endpoints_all_self on public.device_endpoints
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy travel_plans_all_self on public.travel_plans
  for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- presence: other users' rows are never selectable; discovery uses SECURITY DEFINER RPCs.
-- ---------------------------------------------------------------------------
create policy presence_select_self on public.presence
  for select to authenticated using (user_id = (select auth.uid()));
create policy presence_insert_self on public.presence
  for insert to authenticated with check (user_id = (select auth.uid()));
create policy presence_update_self on public.presence
  for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
create policy presence_delete_self on public.presence
  for delete to authenticated using (user_id = (select auth.uid()));

-- match_queue: RLS on, no policies => only service_role (Edge Functions) can touch it.

-- ---------------------------------------------------------------------------
-- Chat: members only. Rooms/participants are created by RPC (start_conversation).
-- ---------------------------------------------------------------------------
create policy chat_rooms_select_member on public.chat_rooms
  for select to authenticated using (public.is_chat_member(id, (select auth.uid())));

create policy chat_participants_select_member on public.chat_participants
  for select to authenticated using (public.is_chat_member(chat_id, (select auth.uid())));
-- user_id = self keeps a member from adding strangers (which would bypass block checks).
create policy chat_participants_insert_member on public.chat_participants
  for insert to authenticated
  with check (user_id = (select auth.uid()) and public.is_chat_member(chat_id, (select auth.uid())));
create policy chat_participants_update_self on public.chat_participants
  for update to authenticated
  using (user_id = (select auth.uid()) and public.is_chat_member(chat_id, (select auth.uid())))
  with check (user_id = (select auth.uid()));

create policy messages_select_member on public.messages
  for select to authenticated using (public.is_chat_member(chat_id, (select auth.uid())));
create policy messages_insert_member on public.messages
  for insert to authenticated
  with check (sender_id = (select auth.uid())
              and public.is_chat_member(chat_id, (select auth.uid()))
              and public.can_post_to_chat(chat_id, (select auth.uid())));
-- Receipts: only the non-sender member may mark delivered/read.
create policy messages_update_receipts_by_recipient on public.messages
  for update to authenticated
  using (sender_id <> (select auth.uid()) and public.is_chat_member(chat_id, (select auth.uid())))
  with check (sender_id <> (select auth.uid()) and public.is_chat_member(chat_id, (select auth.uid())));

-- ---------------------------------------------------------------------------
-- Connections
-- ---------------------------------------------------------------------------
create policy connection_requests_select_parties on public.connection_requests
  for select to authenticated
  using ((select auth.uid()) in (sender_id, receiver_id));
create policy connection_requests_insert_sender on public.connection_requests
  for insert to authenticated
  with check (
    sender_id = (select auth.uid())
    and request_status = 'pending'
    and not public.is_blocked(sender_id, receiver_id)
    and (chat_id is null or public.is_chat_member(chat_id, (select auth.uid())))
  );
-- Receiver may only DECLINE directly. Acceptance goes through the accept-connection
-- Edge Function (service role), the only path that reveals profiles.
create policy connection_requests_decline_receiver on public.connection_requests
  for update to authenticated
  using (receiver_id = (select auth.uid()) and request_status = 'pending')
  with check (receiver_id = (select auth.uid()) and request_status = 'declined');

create policy connections_select_members on public.connections
  for select to authenticated
  using ((select auth.uid()) in (user_a_id, user_b_id));

-- ---------------------------------------------------------------------------
-- Safety
-- ---------------------------------------------------------------------------
create policy blocks_insert_self on public.blocks
  for insert to authenticated with check (blocker_id = (select auth.uid()));
create policy blocks_select_own on public.blocks
  for select to authenticated using (blocker_id = (select auth.uid()));
create policy blocks_delete_own on public.blocks
  for delete to authenticated using (blocker_id = (select auth.uid()));

create policy reports_insert_self on public.reports
  for insert to authenticated with check (reporter_id = (select auth.uid()));
create policy reports_select_own on public.reports
  for select to authenticated using (reporter_id = (select auth.uid()));
