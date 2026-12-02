import type { SupabaseClient } from "npm:@supabase/supabase-js@2";
import { adminClient, authenticate, corsHeaders, json, passwordMatches, rateLimit } from "../_shared/auth.ts";
import { captureEvidence } from "../_shared/evidence.ts";

const PAGE = 100;
const MAX_PAGES = 50; // 5,000 objects per folder: far beyond anything the app produces

/** Removes every object directly under `folder` in `bucket`. Throws on any storage error. */
async function removeFolder(admin: SupabaseClient, bucket: string, folder: string): Promise<void> {
  for (let i = 0; i < MAX_PAGES; i++) {
    // Always page from the start: what we list is removed, so the next call sees the remainder.
    const { data, error } = await admin.storage.from(bucket).list(folder, { limit: PAGE });
    if (error) throw error;
    const files = (data ?? []).filter((o) => o.id !== null); // skip pseudo-folders
    if (files.length === 0) return;
    const { error: rErr } = await admin.storage.from(bucket).remove(files.map((o) => `${folder}/${o.name}`));
    if (rErr) throw rErr;
  }
  throw new Error(`too many objects under ${bucket}/${folder}`);
}

/**
 * Permanently deletes the caller's account.
 *
 * The caller must re-enter their password (body: { confirm: true, password }).
 *
 * Order is deliberate, and every step fails closed (HTTP 500, nothing further runs) so the user
 * can simply retry; each step is safe to repeat:
 *   1. Snapshot evidence for unresolved reports against this user. Their chats are about to be
 *      deleted, and without this, deleting the account would also erase the case against them.
 *   2. Remove their files from storage. The avatars bucket is PUBLIC, so the photo URL would
 *      otherwise keep working after the account is gone.
 *   3. delete_account_data(): freezes the account, deletes their chat rooms and ephemeral rows.
 *   4. Delete the auth user last; the database cascade removes profile, preferences, connections.
 */
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    if (!(await rateLimit(admin, me, "delete_account", 5, 3600))) {
      return json({ error: "rate_limited" }, 429);
    }

    // Guards against an accidental or malformed call; the app shows its own confirmation dialog.
    const body = await req.json().catch(() => null);
    if (body?.confirm !== true) return json({ error: "confirmation_required" }, 400);

    // Re-authenticate: a stolen or left-unlocked session must not be enough to destroy the account.
    // Wrong guesses count against the 5/hour limit above, so this cannot be brute-forced.
    const password = body?.password;
    if (typeof password !== "string" || password.length < 1 || password.length > 1000) {
      return json({ error: "password_required" }, 400);
    }
    if (!(await passwordMatches(admin, me, password))) return json({ error: "invalid_password" }, 403);

    // 1. Preserve evidence for reports still awaiting review.
    const { data: pending, error: rErr } = await admin
      .from("reports")
      .select("id,reporter_id,chat_id")
      .eq("reported_user_id", me)
      .in("status", ["open", "reviewing"])
      .not("chat_id", "is", null)
      .is("evidence_reference", null);
    if (rErr) throw rErr;

    for (const r of pending ?? []) {
      const { data: parts, error: pErr } = await admin
        .from("chat_participants")
        .select("user_id,temporary_alias")
        .eq("chat_id", r.chat_id);
      if (pErr) throw pErr;

      const reference = await captureEvidence(admin, {
        reportId: r.id,
        chatId: r.chat_id,
        reporterId: r.reporter_id,
        reportedUserId: me,
        parts: parts ?? [],
      });
      const { error: uErr } = await admin.from("reports").update({ evidence_reference: reference }).eq("id", r.id);
      if (uErr) throw uErr;
    }

    // 2. Storage: chat media for every chat they are in, then their avatar folder.
    const { data: mine, error: cErr } = await admin
      .from("chat_participants")
      .select("chat_id")
      .eq("user_id", me);
    if (cErr) throw cErr;
    for (const { chat_id } of mine ?? []) await removeFolder(admin, "chat-media", chat_id);
    await removeFolder(admin, "avatars", me);

    // 3. Database wipe (freezes the account, removes chats).
    const { error: dErr } = await admin.rpc("delete_account_data", { p_user: me });
    if (dErr) throw dErr;

    // 4. The auth user goes last.
    const { error: aErr } = await admin.auth.admin.deleteUser(me);
    if (aErr) throw aErr;

    return json({ ok: true });
  } catch (e) {
    console.error("delete-account failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
