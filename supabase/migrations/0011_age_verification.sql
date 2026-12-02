-- ChatFriends 0011: age-verification state machine (vendor-neutral).
--
-- The DATING intent requires users.verified = true (enforce_dating_verified, 0001). Until now nothing
-- could ever set that flag. This adds:
--   * age_verifications: one row per verification attempt at an external provider. It stores ONLY
--     the provider's session reference and the outcome: never ID documents, images or birth data.
--   * service-role RPCs used by the `start-age-verification` and `age-verification-webhook` Edge
--     Functions: begin, find pending, complete (idempotent, signed webhook only).
--   * my_age_verification(): the caller's own status, readable before a profile row exists.
--   * profiles.verified_status is kept consistent when the profile is created after verification.
-- The flag can only be set by complete_age_verification (service role).

create table public.age_verifications (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null references public.users (id) on delete cascade,
  provider         text not null check (char_length(provider) between 1 and 40),
  provider_ref     text not null check (char_length(provider_ref) between 1 and 200),
  verification_url text check (char_length(verification_url) <= 2000),
  status           text not null default 'pending' check (status in ('pending', 'verified', 'rejected', 'expired')),
  failure_reason   text check (char_length(failure_reason) <= 200),
  created_at       timestamptz not null default now(),
  expires_at       timestamptz not null default now() + interval '24 hours',
  decided_at       timestamptz,
  unique (provider, provider_ref)
);
create unique index age_verifications_one_pending on public.age_verifications (user_id) where status = 'pending';
alter table public.age_verifications enable row level security;   -- no policies: service role only
revoke all on public.age_verifications from anon, authenticated;

-- The live pending attempt for a user, if any (expired ones are ignored).
create or replace function public.pending_age_verification(p_user uuid)
returns jsonb language sql stable security definer set search_path = public, pg_temp as $$
  select jsonb_build_object('status', 'pending', 'url', verification_url, 'expires_at', expires_at, 'already', true)
    from public.age_verifications
   where user_id = p_user and status = 'pending' and expires_at > now()
$$;

-- Records a new attempt after the provider session exists. Returns the existing pending attempt
-- instead of creating a second one (a double tap, or two devices).
create or replace function public.begin_age_verification(p_user uuid, p_provider text, p_ref text, p_url text)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare v_u public.users; v_existing jsonb; v_row public.age_verifications;
begin
  select * into v_u from public.users where id = p_user;
  if not found or v_u.account_status <> 'active' then
    raise exception 'not_eligible' using errcode = '42501';
  end if;
  if v_u.verified then raise exception 'already_verified' using errcode = 'P0001'; end if;

  update public.age_verifications set status = 'expired'
   where user_id = p_user and status = 'pending' and expires_at <= now();

  v_existing := public.pending_age_verification(p_user);
  if v_existing is not null then return v_existing; end if;

  perform public.rate_limit_hit(p_user, 'age_verification', 5, 86400);

  insert into public.age_verifications (user_id, provider, provider_ref, verification_url)
  values (p_user, p_provider, p_ref, p_url)
  returning * into v_row;

  update public.profiles set verified_status = 'pending'
   where user_id = p_user and verified_status in ('unverified', 'rejected');

  return jsonb_build_object('status', 'pending', 'url', v_row.verification_url, 'expires_at', v_row.expires_at, 'already', false);
end $$;

-- Applies the provider's verdict. Called only by the signature-checked webhook.
-- Idempotent (webhooks retry); a verdict that contradicts a final one is refused.
create or replace function public.complete_age_verification(p_provider text, p_ref text, p_result text, p_reason text default null)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare v public.age_verifications;
begin
  if p_result not in ('verified', 'rejected') then
    raise exception 'invalid_result' using errcode = '22023';
  end if;
  select * into v from public.age_verifications where provider = p_provider and provider_ref = p_ref for update;
  if not found then raise exception 'unknown_verification' using errcode = 'P0002'; end if;

  if v.status in ('verified', 'rejected') then
    if v.status = p_result then
      return jsonb_build_object('user_id', v.user_id, 'status', v.status, 'already', true);
    end if;
    raise exception 'conflicting_result' using errcode = 'P0001';
  end if;
  -- 'pending' and 'expired' both accept a verdict: the user may have finished after our TTL.

  update public.age_verifications
     set status = p_result, decided_at = now(), failure_reason = left(p_reason, 200)
   where id = v.id;

  if p_result = 'verified' then
    update public.users set verified = true where id = v.user_id;
  end if;
  update public.profiles set verified_status = p_result where user_id = v.user_id;

  return jsonb_build_object('user_id', v.user_id, 'status', p_result, 'already', false);
end $$;

-- The caller's own state: 'verified' | 'pending' | 'rejected' | 'unverified'.
create or replace function public.my_age_verification()
returns text language sql stable security definer set search_path = public, pg_temp as $$
  select case
    when (select verified from public.users where id = auth.uid()) then 'verified'
    else coalesce(
      (select case when status = 'expired' then 'unverified' else status end
         from public.age_verifications where user_id = auth.uid()
        order by created_at desc limit 1),
      'unverified')
  end
$$;

-- profiles.verified_status is server-controlled: a profile created after the check starts out right.
create or replace function public.trg_profile_initial_verified_status()
returns trigger language plpgsql security definer set search_path = public, pg_temp as $$
begin
  new.verified_status := case
    when exists (select 1 from public.users where id = new.user_id and verified) then 'verified'
    when exists (select 1 from public.age_verifications where user_id = new.user_id and status = 'pending' and expires_at > now()) then 'pending'
    else 'unverified' end;
  return new;
end $$;
create trigger profiles_initial_verified_status
  before insert on public.profiles
  for each row execute function public.trg_profile_initial_verified_status();

do $$
declare f text;
begin
  foreach f in array array[
    'pending_age_verification(uuid)', 'begin_age_verification(uuid,text,text,text)',
    'complete_age_verification(text,text,text,text)'] loop
    execute format('revoke all on function public.%s from public, anon, authenticated', f);
    execute format('grant execute on function public.%s to service_role', f);
  end loop;
end $$;
revoke all on function public.my_age_verification() from public, anon;
grant execute on function public.my_age_verification() to authenticated;
