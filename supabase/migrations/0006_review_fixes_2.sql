-- ChatFriends 0006: fixes from the third code-review pass.
--   #1  profiles upsert needs UPDATE privilege on user_id (the upsert conflict target).
--   #2  user_intent_names RPC so a connection's intents are visible (mirrors user_interest_names),
--       and so the client never has to write user_intents directly (see Kotlin-side fix in the
--       same change: replaceInterestsAndIntents now calls set_active_intents instead).
--   #3  handle_new_auth_user: stop coalescing a missing/invalid date_of_birth to a fabricated
--       passing value (silently bypassed the 18+ gate); reject the signup instead.

-- ---------------------------------------------------------------------------
-- #1  profiles: PostgREST's upsert generates "on conflict (user_id) do update set" across every
--     payload column, including the conflict target itself, so UPDATE privilege on user_id is
--     required even though its value never actually changes (the update policy's check clause
--     still prevents re-pointing a row at a different user_id).
-- ---------------------------------------------------------------------------
grant update (user_id) on public.profiles to authenticated;

-- ---------------------------------------------------------------------------
-- #2  user_intent_names: self sees all of their own intent selections; a mutual connection sees
--     only the active, DATING/verified-gated subset via _visible_intents; anyone else sees none.
-- ---------------------------------------------------------------------------
create or replace function public.user_intent_names(p_user_id uuid)
returns text[]
language sql
stable
security definer
set search_path = public, pg_temp
as $$
  select case
    when auth.uid() = p_user_id then
      coalesce((
        select array_agg(ui.intent_type order by ui.intent_type)
        from public.user_intents ui
        where ui.user_id = p_user_id and ui.is_active
      ), '{}'::text[])
    when public.are_connected(auth.uid(), p_user_id) then
      public._visible_intents(auth.uid(), p_user_id)
    else '{}'::text[]
  end;
$$;

revoke all on function public.user_intent_names(uuid) from public, anon;
grant execute on function public.user_intent_names(uuid) to authenticated;

-- ---------------------------------------------------------------------------
-- #3  Never let a missing or malformed date_of_birth silently pass the age gate. A clean
--     rejection here aborts the auth.users insert (and the whole signup), same as an explicit
--     under-18 date_of_birth already does via enforce_adult_dob.
-- ---------------------------------------------------------------------------
create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_dob date;
begin
  begin
    v_dob := nullif(new.raw_user_meta_data ->> 'date_of_birth', '')::date;
  exception when others then
    raise exception 'invalid date_of_birth' using errcode = '22007';
  end;

  if v_dob is null then
    raise exception 'date_of_birth is required' using errcode = '23502';
  end if;

  insert into public.users (id, date_of_birth)
  values (new.id, v_dob)
  on conflict (id) do nothing;
  return new;
end;
$$;
