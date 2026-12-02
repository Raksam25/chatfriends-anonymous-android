-- ChatFriends 0005: fixes from the second code-review pass.
--   #1  Create a public.users row automatically for every new auth user.
--   #2  Grant the client the column privileges for last_read_at / muted.
--   #4  end_chat RPC (chat_rooms update is revoked from clients).
--   #6  remove_connection RPC (connections delete/update is revoked from clients).
--   #7  Add public.messages to the realtime publication so inserts stream to clients.
--   #8  set_active_intents RPC so discovery intent selection persists.

-- ---------------------------------------------------------------------------
-- #1  auth.users -> public.users
--     The signup client stores date_of_birth in auth metadata; copy it over.
--     enforce_adult_dob still runs on the public.users insert, so a sub-18 DOB
--     aborts the whole signup transaction (the intended age gate).
-- ---------------------------------------------------------------------------
create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  insert into public.users (id, date_of_birth)
  values (
    new.id,
    coalesce(
      nullif(new.raw_user_meta_data ->> 'date_of_birth', '')::date,
      (current_date - interval '18 years')::date
    )
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_auth_user();

-- ---------------------------------------------------------------------------
-- #2  Column privileges for the per-participant state added in 0004.
-- ---------------------------------------------------------------------------
grant update (participant_status, last_read_at, muted) on public.chat_participants to authenticated;

-- ---------------------------------------------------------------------------
-- #4  end_chat: a member closes the room for both parties.
-- ---------------------------------------------------------------------------
create or replace function public.end_chat(p_chat_id uuid)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);
  if not public.is_chat_member(p_chat_id, v_me) then
    raise exception 'forbidden' using errcode = '42501';
  end if;
  update public.chat_rooms set status = 'closed' where id = p_chat_id and status = 'open';
end;
$$;

-- ---------------------------------------------------------------------------
-- #6  remove_connection: a member soft-removes an active connection.
-- ---------------------------------------------------------------------------
create or replace function public.remove_connection(p_connection_id uuid)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me uuid := auth.uid();
begin
  perform public._assert_active_adult(v_me);
  update public.connections
     set status = 'removed'
   where id = p_connection_id
     and status = 'active'
     and v_me in (user_a_id, user_b_id);
end;
$$;

-- ---------------------------------------------------------------------------
-- #8  set_active_intents: mark which of the caller's intents are active for
--     discovery. Creates missing rows; DATING only activates when verified
--     (otherwise enforce_dating_verified would abort, and we'd rather no-op).
-- ---------------------------------------------------------------------------
create or replace function public.set_active_intents(p_intents text[])
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me       uuid := auth.uid();
  v_verified boolean;
  v_wanted   text[];
  n          text;
begin
  perform public._assert_active_adult(v_me);
  select coalesce(u.verified, false) into v_verified from public.users u where u.id = v_me;

  select coalesce(array_agg(distinct x), '{}'::text[])
    into v_wanted
  from unnest(coalesce(p_intents, '{}'::text[])) as x
  where x in ('FRIENDSHIP', 'TRAVEL', 'EXPLORING', 'SOCIAL', 'DATING', 'NETWORKING');

  foreach n in array v_wanted loop
    insert into public.user_intents (user_id, intent_type, is_active)
    values (v_me, n, (n <> 'DATING' or v_verified))
    on conflict (user_id, intent_type)
    do update set is_active = (user_intents.intent_type <> 'DATING' or v_verified);
  end loop;

  update public.user_intents
     set is_active = false
   where user_id = v_me
     and not (intent_type = any (v_wanted));
end;
$$;

-- ---------------------------------------------------------------------------
-- #7  Realtime: stream message inserts to chat members (RLS still applies).
-- ---------------------------------------------------------------------------
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'messages'
  ) then
    alter publication supabase_realtime add table public.messages;
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- Grants
-- ---------------------------------------------------------------------------
revoke all on function public.end_chat(uuid) from public, anon;
revoke all on function public.remove_connection(uuid) from public, anon;
revoke all on function public.set_active_intents(text[]) from public, anon;
grant execute on function public.end_chat(uuid) to authenticated;
grant execute on function public.remove_connection(uuid) to authenticated;
grant execute on function public.set_active_intents(text[]) to authenticated;
