-- 0007_review_fixes_3.sql
-- Fix: case-insensitive interest dedup and unique constraint.

-- Replace the plain unique constraint with a case-insensitive one so
-- "hiking" and "Hiking" resolve to the same interest row.
alter table public.interests drop constraint if exists interests_name_key;
create unique index if not exists interests_name_ci_key on public.interests (lower(name));

-- Rewrite set_user_interests to lower-case-normalise input before insert.
create or replace function public.set_user_interests(p_names text[])
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me    uuid := auth.uid();
  v_clean text[];
begin
  perform public._assert_active_adult(v_me);

  -- normalise: trim, lower-case, drop blanks, enforce length, dedupe
  select coalesce(array_agg(distinct n), '{}'::text[])
    into v_clean
  from (
    select lower(btrim(x)) as n
    from unnest(coalesce(p_names, '{}'::text[])) as x
  ) s
  where char_length(n) between 1 and 60;

  if cardinality(v_clean) > 50 then
    raise exception 'too many interests (max 50)' using errcode = '22023';
  end if;

  if cardinality(v_clean) > 0 then
    insert into public.interests (name)
    select n from unnest(v_clean) as n
    on conflict (lower(name)) do nothing;
  end if;

  delete from public.user_interests where user_id = v_me;

  if cardinality(v_clean) > 0 then
    insert into public.user_interests (user_id, interest_id)
    select v_me, i.id
    from public.interests i
    where lower(i.name) = any (v_clean)
    on conflict do nothing;
  end if;
end;
$$;

revoke all on function public.set_user_interests(text[]) from anon, public;
grant execute on function public.set_user_interests(text[]) to authenticated;
