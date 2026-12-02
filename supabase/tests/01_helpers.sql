-- Shared assertion helpers (schema t). Loaded into every test database before the test file.
create schema t;
grant usage on schema t to authenticated, service_role;

create function t.ok(p_name text, p_cond boolean) returns void language plpgsql as $$
begin
  if coalesce(p_cond, false) then raise notice 'PASS  %', p_name;
  else raise exception 'FAIL  %', p_name; end if;
end $$;

-- Runs p_sql as the *current* role and requires it to raise exactly p_state.
create function t.expect_err(p_name text, p_sql text, p_state text) returns void language plpgsql as $$
declare v_state text := null; v_msg text;
begin
  begin execute p_sql;
  exception when others then v_state := sqlstate; v_msg := sqlerrm; end;
  if v_state is null then raise exception 'FAIL  % (expected %, got no error)', p_name, p_state; end if;
  if v_state <> p_state then raise exception 'FAIL  % (expected %, got % / %)', p_name, p_state, v_state, v_msg; end if;
  raise notice 'PASS  %', p_name;
end $$;

create function t.as_user(u uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', u::text, false);
  reset role; set role authenticated;
end $$;
create function t.as_service() returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', '', false);
  reset role; set role service_role;
end $$;
create function t.as_admin() returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claim.sub', '', false);
  reset role;
end $$;
grant execute on all functions in schema t to authenticated, service_role;
