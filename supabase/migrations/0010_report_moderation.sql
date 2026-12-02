-- ChatFriends 0010: report moderation.
--
--   1. moderators (role: moderator | admin), reachable only with the service role.
--   2. Report workflow columns + append-only moderation_actions audit log.
--   3. Service-role RPCs used by the `moderation` Edge Function: queue, detail, claim, resolve,
--      reinstate, evidence-view (audited).
--   4. Suspended / banned accounts can no longer send messages or connection requests with a
--      still-valid access token. (The Edge Function additionally bans the auth user, which stops
--      sign-in and token refresh.)
--   5. Suspensions expire (lift_expired_suspensions, run by the existing purge job).
--
-- Moderators are ordinary user accounts listed in `moderators`; add one with the service role:
--   insert into public.moderators (user_id, role) values ('<auth user id>', 'moderator');

-- ---------------------------------------------------------------------------
-- 1. Moderators
-- ---------------------------------------------------------------------------
create table public.moderators (
  user_id    uuid primary key references auth.users (id) on delete cascade,
  role       text not null check (role in ('moderator', 'admin')),
  created_at timestamptz not null default now()
);
alter table public.moderators enable row level security;   -- no policies: service role only
revoke all on public.moderators from anon, authenticated;

-- ---------------------------------------------------------------------------
-- 2. Workflow columns and audit log
-- ---------------------------------------------------------------------------
alter table public.users add column suspended_until timestamptz;

alter table public.reports
  add column assigned_to     uuid,
  add column action_taken    text check (action_taken in ('dismiss', 'suspend', 'ban')),
  add column resolution_note text check (char_length(resolution_note) <= 2000),
  add column resolved_by     uuid,
  add column resolved_at     timestamptz;

-- Moderator-only columns must not be readable by the reporter (the old policy exposed whole rows).
revoke select on public.reports from authenticated;
grant select (id, reporter_id, reported_user_id, chat_id, reason, description, status, created_at)
  on public.reports to authenticated;

create index reports_status_created_idx on public.reports (status, created_at);

-- moderator_id / target_user_id are plain uuids (no FK) so the trail survives account deletion.
create table public.moderation_actions (
  id               uuid primary key default gen_random_uuid(),
  report_id        uuid references public.reports (id),
  moderator_id     uuid not null,
  target_user_id   uuid not null,
  action           text not null check (action in ('dismiss', 'suspend', 'ban', 'reinstate', 'view_evidence')),
  note             text check (char_length(note) <= 2000),
  suspended_until  timestamptz,
  created_at       timestamptz not null default now()
);
create index moderation_actions_target_idx on public.moderation_actions (target_user_id, created_at desc);
alter table public.moderation_actions enable row level security;
revoke all on public.moderation_actions from anon, authenticated;

create or replace function public.trg_moderation_actions_append_only()
returns trigger language plpgsql as $$
begin
  raise exception 'moderation_actions is append-only' using errcode = '42501';
end $$;
create trigger moderation_actions_append_only
  before update or delete on public.moderation_actions
  for each row execute function public.trg_moderation_actions_append_only();

-- ---------------------------------------------------------------------------
-- 3. RPCs (service role only: the Edge Function authenticates the moderator, then passes the id)
-- ---------------------------------------------------------------------------
create or replace function public._moderator_role(p_user uuid)
returns text language sql stable security definer set search_path = public, pg_temp as $$
  select role from public.moderators where user_id = p_user
$$;

create or replace function public._require_moderator(p_user uuid, p_need_admin boolean default false)
returns text language plpgsql security definer set search_path = public, pg_temp as $$
declare v_role text := public._moderator_role(p_user);
begin
  if v_role is null or (p_need_admin and v_role <> 'admin') then
    raise exception 'not_a_moderator' using errcode = '42501';
  end if;
  return v_role;
end $$;

-- Returns the caller's moderator role, or null. Lets the function answer 403 for everyone else.
create or replace function public.moderator_role(p_user uuid)
returns text language sql stable security definer set search_path = public, pg_temp as $$
  select public._moderator_role(p_user)
$$;

-- Queue. p_status: 'pending' (open + reviewing, default), 'open', 'reviewing', 'actioned', 'dismissed'.
-- Oldest first; page with p_after = the last created_at returned.
create or replace function public.moderation_queue(
  p_moderator uuid,
  p_status    text default 'pending',
  p_limit     int  default 50,
  p_after     timestamptz default null
)
returns table (
  report_id uuid, status text, created_at timestamptz, reason text, chat_id uuid,
  has_evidence boolean, assigned_to uuid, reporter_id uuid, reported_user_id uuid,
  reported_display_name text, reported_account_status text,
  reported_prior_reports bigint, reported_prior_actions bigint
)
language plpgsql stable security definer set search_path = public, pg_temp as $$
begin
  perform public._require_moderator(p_moderator);
  if p_status not in ('pending', 'open', 'reviewing', 'actioned', 'dismissed') then
    raise exception 'invalid_status' using errcode = '22023';
  end if;
  return query
    select r.id, r.status, r.created_at, r.reason, r.chat_id,
           r.evidence_reference is not null, r.assigned_to, r.reporter_id, r.reported_user_id,
           (select p.display_name from public.profiles p where p.user_id = r.reported_user_id),
           (select u.account_status from public.users u where u.id = r.reported_user_id),
           (select count(*) from public.reports x
             where x.reported_user_id = r.reported_user_id and x.id <> r.id),
           (select count(*) from public.moderation_actions a
             where a.target_user_id = r.reported_user_id and a.action in ('suspend', 'ban'))
      from public.reports r
     where (case when p_status = 'pending' then r.status in ('open', 'reviewing') else r.status = p_status end)
       and (p_after is null or r.created_at > p_after)
     order by r.created_at asc
     limit least(greatest(coalesce(p_limit, 50), 1), 100);
end $$;

-- Everything a moderator needs to decide one report (evidence itself is fetched separately, audited).
create or replace function public.moderation_report(p_moderator uuid, p_report uuid)
returns jsonb language plpgsql stable security definer set search_path = public, pg_temp as $$
declare v_r public.reports; v_u public.users;
begin
  perform public._require_moderator(p_moderator);
  select * into v_r from public.reports where id = p_report;
  if not found then raise exception 'report_not_found' using errcode = 'P0002'; end if;
  select * into v_u from public.users where id = v_r.reported_user_id;
  return jsonb_build_object(
    'report', to_jsonb(v_r) - 'evidence_reference' || jsonb_build_object('has_evidence', v_r.evidence_reference is not null),
    'reported', jsonb_build_object(
      'user_id', v_r.reported_user_id,
      'account_status', v_u.account_status,
      'suspended_until', v_u.suspended_until,
      'display_name', (select p.display_name from public.profiles p where p.user_id = v_r.reported_user_id),
      'bio', (select p.bio from public.profiles p where p.user_id = v_r.reported_user_id)),
    'other_reports', coalesce((
      select jsonb_agg(jsonb_build_object('id', x.id, 'reason', x.reason, 'status', x.status,
                                          'action_taken', x.action_taken, 'created_at', x.created_at)
                       order by x.created_at desc)
        from (select * from public.reports
               where reported_user_id = v_r.reported_user_id and id <> v_r.id
               order by created_at desc limit 20) x), '[]'::jsonb),
    'actions', coalesce((
      select jsonb_agg(jsonb_build_object('action', a.action, 'note', a.note, 'moderator_id', a.moderator_id,
                                          'suspended_until', a.suspended_until, 'created_at', a.created_at)
                       order by a.created_at desc)
        from (select * from public.moderation_actions
               where target_user_id = v_r.reported_user_id and action <> 'view_evidence'
               order by created_at desc limit 20) a), '[]'::jsonb));
end $$;

-- Take a report. Idempotent for the same moderator; an admin may take over another's claim.
create or replace function public.claim_report(p_moderator uuid, p_report uuid)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare v_role text := public._require_moderator(p_moderator); v_r public.reports;
begin
  select * into v_r from public.reports where id = p_report for update;
  if not found then raise exception 'report_not_found' using errcode = 'P0002'; end if;
  if v_r.status in ('actioned', 'dismissed') then
    raise exception 'already_resolved' using errcode = 'P0001';
  end if;
  if v_r.assigned_to is not null and v_r.assigned_to <> p_moderator and v_role <> 'admin' then
    raise exception 'already_claimed' using errcode = 'P0001';
  end if;
  update public.reports set status = 'reviewing', assigned_to = p_moderator where id = p_report;
  return jsonb_build_object('report_id', p_report, 'status', 'reviewing', 'assigned_to', p_moderator);
end $$;

-- Decide a report. p_action: dismiss | suspend (p_days) | ban (admin only).
-- Retry-safe: repeating the same action on an already-resolved report returns the stored result.
create or replace function public.resolve_report(
  p_moderator uuid, p_report uuid, p_action text, p_note text, p_days int default null
)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare
  v_role   text := public._require_moderator(p_moderator);
  v_r      public.reports;
  v_u      public.users;
  v_until  timestamptz;
  v_status text;
begin
  if p_action not in ('dismiss', 'suspend', 'ban') then
    raise exception 'invalid_action' using errcode = '22023';
  end if;
  if p_note is null or char_length(btrim(p_note)) < 3 or char_length(p_note) > 2000 then
    raise exception 'note_required' using errcode = '22023';
  end if;
  if p_action = 'ban' and v_role <> 'admin' then
    raise exception 'not_a_moderator' using errcode = '42501';
  end if;
  if p_action = 'suspend' and (p_days is null or p_days < 1 or p_days > (case when v_role = 'admin' then 365 else 30 end)) then
    raise exception 'invalid_days' using errcode = '22023';
  end if;

  select * into v_r from public.reports where id = p_report for update;
  if not found then raise exception 'report_not_found' using errcode = 'P0002'; end if;

  select * into v_u from public.users where id = v_r.reported_user_id;
  if v_r.status in ('actioned', 'dismissed') then
    if v_r.action_taken = p_action then
      return jsonb_build_object('report_id', p_report, 'action', p_action, 'target', v_r.reported_user_id,
                                'suspended_until', v_u.suspended_until, 'account_status', v_u.account_status,
                                'already', true);
    end if;
    raise exception 'already_resolved' using errcode = 'P0001';
  end if;
  if v_r.assigned_to is not null and v_r.assigned_to <> p_moderator and v_role <> 'admin' then
    raise exception 'already_claimed' using errcode = 'P0001';
  end if;
  if exists (select 1 from public.moderators where user_id = v_r.reported_user_id) then
    raise exception 'target_is_moderator' using errcode = '42501';
  end if;

  if p_action in ('suspend', 'ban') and v_u.id is not null and v_u.account_status in ('active', 'suspended', 'banned') then
    if p_action = 'ban' then
      v_status := 'banned'; v_until := null;
    elsif v_u.account_status = 'banned' then
      v_status := 'banned'; v_until := null;                         -- never downgrade a ban
    else
      v_status := 'suspended'; v_until := greatest(coalesce(v_u.suspended_until, now()), now()) + make_interval(days => p_days);
    end if;
    update public.users set account_status = v_status, suspended_until = v_until where id = v_u.id;
    delete from public.presence    where user_id = v_u.id;
    delete from public.match_queue where user_id = v_u.id;
    v_u.account_status := v_status; v_u.suspended_until := v_until;
  end if;

  update public.reports
     set status = case when p_action = 'dismiss' then 'dismissed' else 'actioned' end,
         action_taken = p_action, resolution_note = btrim(p_note),
         resolved_by = p_moderator, resolved_at = now(), assigned_to = coalesce(assigned_to, p_moderator)
   where id = p_report;

  insert into public.moderation_actions (report_id, moderator_id, target_user_id, action, note, suspended_until)
  values (p_report, p_moderator, v_r.reported_user_id, p_action, btrim(p_note), v_u.suspended_until);

  return jsonb_build_object('report_id', p_report, 'action', p_action, 'target', v_r.reported_user_id,
                            'suspended_until', v_u.suspended_until, 'account_status', v_u.account_status,
                            'already', false);
end $$;

-- Lift a suspension / ban early (admin only). Deleted accounts stay deleted.
create or replace function public.reinstate_user(p_moderator uuid, p_user uuid, p_note text)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare v_u public.users;
begin
  perform public._require_moderator(p_moderator, true);
  if p_note is null or char_length(btrim(p_note)) < 3 or char_length(p_note) > 2000 then
    raise exception 'note_required' using errcode = '22023';
  end if;
  select * into v_u from public.users where id = p_user for update;
  if not found or v_u.account_status not in ('suspended', 'banned') then
    raise exception 'not_restricted' using errcode = 'P0001';
  end if;
  update public.users set account_status = 'active', suspended_until = null where id = p_user;
  insert into public.moderation_actions (moderator_id, target_user_id, action, note)
  values (p_moderator, p_user, 'reinstate', btrim(p_note));
  return jsonb_build_object('user_id', p_user, 'account_status', 'active');
end $$;

-- Returns the stored evidence path and writes the access to the audit log (who looked at whose chat).
create or replace function public.moderation_evidence(p_moderator uuid, p_report uuid)
returns text language plpgsql security definer set search_path = public, pg_temp as $$
declare v_r public.reports;
begin
  perform public._require_moderator(p_moderator);
  select * into v_r from public.reports where id = p_report;
  if not found then raise exception 'report_not_found' using errcode = 'P0002'; end if;
  if v_r.evidence_reference is null then raise exception 'no_evidence' using errcode = 'P0002'; end if;
  insert into public.moderation_actions (report_id, moderator_id, target_user_id, action)
  values (p_report, p_moderator, v_r.reported_user_id, 'view_evidence');
  return v_r.evidence_reference;
end $$;

create or replace function public.lift_expired_suspensions()
returns int language sql security definer set search_path = public, pg_temp as $$
  with u as (
    update public.users set account_status = 'active', suspended_until = null
     where account_status = 'suspended' and suspended_until <= now()
    returning 1)
  select count(*)::int from u
$$;

do $$
declare f text;
begin
  foreach f in array array[
    'moderator_role(uuid)', 'moderation_queue(uuid,text,int,timestamptz)', 'moderation_report(uuid,uuid)',
    'claim_report(uuid,uuid)', 'resolve_report(uuid,uuid,text,text,int)', 'reinstate_user(uuid,uuid,text)',
    'moderation_evidence(uuid,uuid)', 'lift_expired_suspensions()', '_moderator_role(uuid)',
    '_require_moderator(uuid,boolean)']
  loop
    execute format('revoke all on function public.%s from public, anon, authenticated', f);
    execute format('grant execute on function public.%s to service_role', f);
  end loop;
end $$;

-- Expiry piggybacks on the existing 15-minute purge job (scheduled by 0008 when pg_cron exists).
create or replace function public.purge_expired_ephemeral()
returns void language sql security definer set search_path = public, pg_temp as $$
  delete from public.presence     where expires_at < now() - interval '1 hour';
  delete from public.match_queue  where expires_at < now();
  delete from public.rate_limits  where window_start < now() - interval '1 day';
  select public.lift_expired_suspensions();
$$;

-- ---------------------------------------------------------------------------
-- 4. Restricted accounts cannot act with a token that is still valid
-- ---------------------------------------------------------------------------
create or replace function public.trg_require_active_sender()
returns trigger language plpgsql security definer set search_path = public, pg_temp as $$
begin
  if not exists (select 1 from public.users where id = new.sender_id and account_status = 'active') then
    raise exception 'account_restricted' using errcode = '42501';
  end if;
  return new;
end $$;

create trigger messages_active_check
  before insert on public.messages
  for each row execute function public.trg_require_active_sender();
create trigger connection_requests_active_check
  before insert on public.connection_requests
  for each row execute function public.trg_require_active_sender();
