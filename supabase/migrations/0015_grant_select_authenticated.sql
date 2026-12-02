-- RLS policies filter rows, but the base table-level SELECT grant to `authenticated` was never
-- issued for most client-facing tables (only column-level INSERT/UPDATE grants exist on some).
-- Postgres also requires SELECT for the implicit read in `INSERT ... ON CONFLICT DO UPDATE`
-- (used by client upserts), which is why e.g. `profiles` upserts failed with
-- "permission denied for table profiles" (42501) even though the insert/update column grants
-- and RLS policies were correct.
--
-- `match_queue` is intentionally excluded: service-role only by design (see 0002).
-- `moderators`, `rate_limits`, `age_verifications`, `moderation_actions` are intentionally
-- excluded too: service-role / internal only, no client policy exists for them.
-- `reports` is intentionally excluded: 0010 deliberately restricts reporters to a column subset
-- (hiding moderator-only columns like resolution_note/assigned_to), and a table-wide grant here
-- would silently re-expose them.
grant select on public.users                 to authenticated;
grant select on public.profiles              to authenticated;
grant select on public.user_intents          to authenticated;
grant select on public.interests             to authenticated;
grant select on public.user_interests        to authenticated;
grant select on public.discovery_preferences to authenticated;
grant select on public.presence              to authenticated;
grant select on public.discovery_sessions    to authenticated;
grant select on public.chat_rooms            to authenticated;
grant select on public.chat_participants     to authenticated;
grant select on public.connection_requests   to authenticated;
grant select on public.connections           to authenticated;
grant select on public.blocks                to authenticated;
grant select on public.device_endpoints      to authenticated;
grant select on public.travel_plans          to authenticated;
