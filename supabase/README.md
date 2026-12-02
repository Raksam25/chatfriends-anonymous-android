# ChatFriends Supabase backend

Postgres + PostGIS schema, RLS, SECURITY DEFINER RPCs and Deno Edge Functions.

## 1. Create the project
Create a project at https://supabase.com/dashboard, then link it:

```
supabase login
supabase link --project-ref <your-project-ref>
```

## 2. Enable PostGIS
`0001_init.sql` runs `create extension if not exists postgis;` and `pgcrypto`. You can also enable
them in Dashboard > Database > Extensions. If PostGIS lands in the `extensions` schema, the RPCs
already include it in their `search_path`.

## 3. Run the migrations (in order)
```
supabase db push
```
Or paste into the SQL editor **in order**: `0001_init.sql`, `0002_rls.sql`, `0003_rpc.sql`,
`0004_client_contract.sql`, `0005_review_fixes.sql`, `0006_review_fixes_2.sql`,
`0007_review_fixes_3.sql`. All seven are required — `0004` adds the
`list_chats` / `list_connections` / interests RPCs the client calls, and `0005` adds the
`auth.users → public.users` trigger (without it every new account fails), the `end_chat` /
`remove_connection` / `set_active_intents` RPCs, and the `messages` realtime publication.

Interests are created on demand by the `set_user_interests` RPC, so no manual seeding is needed;
optionally pre-seed the `interests` table for suggestion lists.

## 4. Storage buckets
Dashboard > Storage, create:
- `avatars` (store the discovery-safe/blurred variant at the path referenced by `profiles.photo_url`,
  since that URL is returned to strangers in discovery)
- `chat-media` (private)
- `report-evidence` (private, no client policies; used by `submit-report`)

Add storage policies so users can only write under their own `<user_id>/` prefix.

## 5. Deploy the Edge Functions
```
supabase functions deploy random-match
supabase functions deploy random-match-stop
supabase functions deploy accept-connection
supabase functions deploy submit-report
```
`supabase/functions/_shared` is bundled automatically.

## 6. Secrets
`SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are injected automatically on hosted Supabase. For
local `supabase functions serve`, put them in `supabase/functions/.env` (git-ignored). Any extra
secrets: `supabase secrets set NAME=value`.

**The service-role key bypasses RLS. Never put it in the Android app, its resources, or
BuildConfig.** The app uses only the project URL and the anon key, plus the user's JWT.

## Security notes
- Transport is TLS; data at rest is encrypted by Supabase. Chats are deliberately NOT end-to-end
  encrypted so the server can moderate and attach evidence to reports.
- Other users' `profiles`/`presence` rows are never selectable. The app discovers people only via
  the RPCs `nearby_users`, `destination_users` and `start_conversation`.
- Profiles are revealed only by the `accept-connection` function (service role).
- Known limitation: a client that spoofs positions while polling `nearby_users` can still narrow a
  stranger's location to roughly the stored ~1.2 km cell. Migration 0008 limits this (positions are
  snapped to a grid, bands are coarse, results are not ordered by exact distance, and the RPCs are
  rate limited) but cannot eliminate it; position spoofing is not detectable server-side.

## Migration 0008 — Phase 1 privacy & safety

**Deploy order matters:** apply `0008_phase1_privacy_safety.sql` *before* deploying the updated
`random-match` / `submit-report` functions. They call `rate_limit_hit`, and the limiter fails
closed (HTTP 500) if that function does not exist yet.

What it changes (all covered by tests run against a throwaway PostGIS database):

- **Presence is server-controlled.** Clients can no longer insert/update `presence` position or
  expiry; `update_presence()` snaps every fix to the centre of a ~1.2 km geohash cell, and existing
  rows are snapped by the migration. The finest distance band is now "within 1 km".
- **No photos in discovery.** `nearby_users` / `destination_users` still return a `photo_url`
  column (so the client contract is unchanged) but it is always `NULL`. The real photo is only
  visible after a mutual connection.
- **Chats respect visibility.** `start_conversation` rejects hidden profiles, discovery-off users,
  invisible/unavailable users and out-of-range targets with one generic `not_discoverable` error.
  Clients may no longer request `random` chats; only the service-role matcher can.
- **Blocking cuts off history and realtime.** `on_block_created` marks both participants
  `removed`, so the `messages` / `chat_rooms` SELECT policies (and realtime) deny both sides.
  Messages are kept server-side, so `submit-report` evidence is unaffected.
- **Rate limits** (`rate_limit_hit`, SQLSTATE `PT429` → HTTP 429): `update_presence` 120/h,
  `nearby_users` 240/h, `destination_users` 120/h, `start_conversation` 120/h, new chats 40/h,
  messages 60/min, connection requests 30/h, `random-match` 40/min, `submit-report` 10/h.
- **`list_blocked_users()`** powers the in-app Blocked users screen.
- **`purge_expired_ephemeral()`** deletes stale presence / queue / rate-limit rows. It is scheduled
  every 15 minutes automatically **only if `pg_cron` is enabled** (Dashboard → Database →
  Extensions). Otherwise call it from a scheduled Edge Function with the service role.

## Migration 0009 — account deletion and safety follow-ups

**Deploy order:** apply `0009` first, create the private `report-evidence` bucket if it does not
exist, then deploy the `delete-account` function (and the updated `submit-report`, which now shares
its evidence code via `_shared/evidence.ts`).

- **Reports survive deletion.** `reports.reporter_id` / `reported_user_id` are no longer foreign
  keys, so deleting an account no longer erases the reports filed against it (or by it). The ids
  become pseudonymous. Retaining them is a deliberate moderation/legal-obligation decision: state it
  in your privacy policy.
- **`delete-account` Edge Function** (service role; requires `{"confirm": true}`; 5 calls/hour):
  1. snapshots evidence for unresolved reports against the user (aborts if it cannot, so the case
     is never lost), 2. deletes their files (the `avatars` bucket is public, so the photo URL would
     otherwise keep working), 3. `delete_account_data()` freezes the account (`deleted`) and deletes
     every chat room they were in, 4. deletes the auth user, which cascades profile, preferences,
     connections and blocks. Every step fails closed and is safe to retry.
- **Chats are deleted for both people.** The schema cannot keep one party's messages without their
  participant row, so the other person's copy of the conversation goes too. Evidence for reported
  conversations is kept in `report-evidence`.
- **Blocking is not observable.** `is_blocked()` is no longer executable by clients, a blocked
  user's connection request fails exactly like an ordinary RLS failure, and `start_conversation`
  returns the same `not_discoverable` error for a block as for any other reason.
- **Recipients cannot delete messages.** The receipt policy now only allows `delivered` / `read`.

**Play Console:** account deletion must also be reachable *outside* the app. Publish a web page with
the deletion steps (or a request form) and enter its URL in Play Console → App content → Data
safety → "Delete account URL". The page is `web/delete-account.html` (see `docs/RELEASE.md`).

Follow-ups from this migration are done: deletion now re-authenticates (see the end of this file) and
`start-age-verification` exists (migration 0011).

## Migration 0010 — report moderation

**Deploy order:** apply `0010`, deploy the `moderation` Edge Function, then add moderators.

- **Moderators** are ordinary accounts listed in `public.moderators` (`moderator` or `admin`). The table
  is service-role only. Add one in the SQL editor:
  `insert into public.moderators (user_id, role) values ('<auth.users id>', 'admin');`
  Give people their own account; never share one.
- **Roles.** Moderators dismiss reports and suspend up to 30 days. Only admins ban, suspend longer,
  reinstate, take over another moderator's claim, or run `sync_auth`. Nobody can act on a moderator.
- **Workflow.** `open` → `reviewing` (claimed) → `actioned` | `dismissed`. A decision needs a written
  note. Retrying the same decision is safe; a different one on a resolved report is refused (409).
- **Audit.** `moderation_actions` is append-only (a trigger blocks update/delete, even for the service
  role) and also records every time a moderator opens a chat-evidence snapshot.
- **Enforcement.** A suspended/banned account is hidden from discovery, loses its presence and queue
  entry, and cannot send messages or connection requests even with a token that is still valid
  (`account_restricted`). The function also sets the Supabase Auth ban (blocks sign-in and token
  refresh). If that step fails you get HTTP 502 `auth_sync_failed`; the decision *is* recorded, so repeat
  the call (or an admin calls `{"action":"sync_auth","userId":...}`).
- **Expiry.** `lift_expired_suspensions()` runs inside `purge_expired_ephemeral()` (every 15 minutes
  with pg_cron). The Auth ban expires on its own at the same time.
- **Reporters can no longer read moderator columns** (resolution note, evidence path, assignee).
- **API:** `supabase/functions/moderation` (actions listed in its header comment).
- **Console:** open `tools/moderation.html` from disk (it is deliberately *not* in `web/`, which is
  published). Enter project URL, anon key, and a moderator's email/password.

Not covered: telling the *reporter* the outcome, warnings shown to users, appeals, and automatic
escalation. A "warn" action was left out on purpose: without an in-app inbox the user would never see it.

## Migration 0011 — age verification (vendor-neutral scaffold)

The Dating intent needs `users.verified = true`. Nothing could set it before; now only a
signature-checked provider verdict can. **No vendor is integrated yet**, so Dating is hidden in the app
(`DATING_ENABLED=false`) and `start-age-verification` answers `501 verification_unavailable`.

**Flow:** app → `start-age-verification` (JWT) → provider session → user finishes in the browser →
provider POSTs a signed verdict to `age-verification-webhook` (no JWT; the signature is the
authentication) → `complete_age_verification` sets `users.verified` and `profiles.verified_status`.

- **Stored:** provider name, the provider's session reference, status and timestamps. **Never** ID
  documents, images or birth data. Rows are deleted with the account.
- **Rules:** one live attempt per user (a second tap resumes it); attempts expire after 24 h but a late
  "verified" is still honoured; 5 attempts/day; a verdict that contradicts a final one is refused (409);
  repeats are idempotent (providers retry); a rejected user may try again.
- **Deploy:** apply `0011`, deploy both functions. Webhook URL:
  `https://<project>.supabase.co/functions/v1/age-verification-webhook`.
- **Adding a vendor:** implement `AgeVerificationProvider` in `functions/_shared/age_provider.ts`
  (`start` creates the vendor session and returns its id + URL; `parseWebhook` verifies the vendor's own
  signature scheme and returns `{providerRef, result}`), register it in `providers`, set secrets
  `AGE_VERIFICATION_PROVIDER=<name>` plus the vendor's keys, then set `DATING_ENABLED=true` in the app build.
  Check the vendor's data-processing terms, regions, and what it retains before choosing.
- **Local testing:** the `mock` provider needs `AGE_VERIFICATION_PROVIDER=mock`,
  `AGE_VERIFICATION_ALLOW_MOCK=true` and `AGE_VERIFICATION_WEBHOOK_SECRET` (16+ chars). Never set
  these in production: the mock accepts any holder of the secret. A verdict is
  `POST {"ref":"<providerRef>","result":"verified"}` with headers `x-timestamp` (unix seconds) and
  `x-signature` = hex HMAC-SHA256 of `"<timestamp>.<body>"`.
- **Tests:** `supabase/tests/phase4_age_verification.sql` and `deno test functions/_shared/age_provider_test.ts`
  (signature, tampering, replay window, malformed input).
- **Not covered:** the baseline 18+ gate for *everyone* is still the self-declared date of birth (the
  server rejects under-18 dates). Verification currently gates Dating only. If a vendor reports an
  under-18 result, the attempt is `rejected`; deciding whether that should also restrict the account is
  a policy call left to you.

## Account deletion now re-authenticates

`delete-account` requires `{ "confirm": true, "password": "..." }` and checks the password against
Supabase Auth (throwaway anon client, session discarded) before touching any data: wrong password is
403 `invalid_password`, a missing one 400 `password_required`. Wrong guesses count against the existing
5/hour limit. Any other auth failure (outage, banned or unconfirmed account) returns 500 and deletes
nothing. The app's delete dialog asks for the password. Accounts created through a social login (none
exist today) would need a different re-auth step.

## Migration 0012 — clients send text only

`messages_text_only_from_clients` rejects any non-`text` message inserted by the `authenticated`/`anon`
roles (42501 `media_not_supported`). Before this, a member could forge a `system` message or send an
`image` message whose content pointed at another chat's storage path. Backend code (service role,
SECURITY DEFINER functions) is unaffected. Remove the trigger only when media sending is implemented
with storage policies and moderation. Test: `supabase/tests/phase5_text_only_messages.sql`.
