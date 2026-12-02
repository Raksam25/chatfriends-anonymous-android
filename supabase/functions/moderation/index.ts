import type { SupabaseClient } from "npm:@supabase/supabase-js@2";
import { adminClient, authenticate, corsHeaders, json, rateLimit, UUID_RE } from "../_shared/auth.ts";
import { EVIDENCE_BUCKET } from "../_shared/evidence.ts";

/**
 * Moderator API. Every call: valid JWT -> listed in public.moderators -> action.
 * The database functions (migration 0010) re-check the role and enforce all rules; this function
 * only authenticates, validates input, and keeps Supabase Auth in step with the account status
 * (a suspended/banned user must not be able to sign in or refresh a token).
 *
 *   POST { action: "queue", status?: "pending|open|reviewing|actioned|dismissed", limit?, after? }
 *   POST { action: "report",   reportId }
 *   POST { action: "claim",    reportId }
 *   POST { action: "resolve",  reportId, decision: "dismiss|suspend|ban", note, days? }
 *   POST { action: "reinstate", userId, note }                 (admin)
 *   POST { action: "evidence", reportId }                      (audited)
 *   POST { action: "sync_auth", userId }                       (admin; re-applies the auth ban after a 502)
 */

const BAN_FOREVER = "876000h"; // ~100 years; Supabase Auth takes Go durations or "none"

/** Makes Supabase Auth reflect public.users.account_status. Throws on failure. */
async function syncAuthBan(admin: SupabaseClient, userId: string): Promise<string> {
  const { data, error } = await admin
    .from("users")
    .select("account_status,suspended_until")
    .eq("id", userId)
    .maybeSingle();
  if (error) throw error;
  if (!data || data.account_status === "deleted") return "skipped";

  let ban: string;
  if (data.account_status === "banned") {
    ban = BAN_FOREVER;
  } else if (data.account_status === "suspended" && data.suspended_until) {
    const minutes = Math.ceil((new Date(data.suspended_until).getTime() - Date.now()) / 60000);
    ban = minutes > 0 ? `${minutes}m` : "none";
  } else {
    ban = "none";
  }
  const { error: aErr } = await admin.auth.admin.updateUserById(userId, { ban_duration: ban });
  if (aErr) throw aErr;
  return ban;
}

/** Maps the SQLSTATEs raised by the moderation functions to HTTP responses. */
function dbError(e: { code?: string; message?: string }): Response | null {
  const msg = e.message ?? "error";
  switch (e.code) {
    case "42501": return json({ error: "forbidden" }, 403);
    case "P0002": return json({ error: msg }, 404);
    case "P0001": return json({ error: msg }, 409);
    case "22023": return json({ error: msg }, 400);
    default: return null;
  }
}

const isUuid = (v: unknown): v is string => typeof v === "string" && UUID_RE.test(v);
const isNote = (v: unknown): v is string => typeof v === "string" && v.trim().length >= 3 && v.length <= 2000;

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    if (!(await rateLimit(admin, me, "moderation", 600, 3600))) return json({ error: "rate_limited" }, 429);

    const { data: role, error: rErr } = await admin.rpc("moderator_role", { p_user: me });
    if (rErr) throw rErr;
    if (!role) return json({ error: "forbidden" }, 403); // same answer for every non-moderator

    const body = await req.json().catch(() => null) ?? {};
    const rpc = async (fn: string, args: Record<string, unknown>) => {
      const { data, error } = await admin.rpc(fn, args);
      if (error) throw error;
      return data;
    };

    switch (body.action) {
      case "queue": {
        const status = body.status ?? "pending";
        const limit = Number.isInteger(body.limit) ? body.limit : 50;
        const after = typeof body.after === "string" && !Number.isNaN(Date.parse(body.after)) ? body.after : null;
        return json({ reports: await rpc("moderation_queue", { p_moderator: me, p_status: status, p_limit: limit, p_after: after }) });
      }
      case "report": {
        if (!isUuid(body.reportId)) return json({ error: "invalid_report" }, 400);
        return json(await rpc("moderation_report", { p_moderator: me, p_report: body.reportId }));
      }
      case "claim": {
        if (!isUuid(body.reportId)) return json({ error: "invalid_report" }, 400);
        return json(await rpc("claim_report", { p_moderator: me, p_report: body.reportId }));
      }
      case "resolve": {
        if (!isUuid(body.reportId)) return json({ error: "invalid_report" }, 400);
        if (!["dismiss", "suspend", "ban"].includes(body.decision)) return json({ error: "invalid_action" }, 400);
        if (!isNote(body.note)) return json({ error: "note_required" }, 400);
        const days = body.decision === "suspend" ? body.days : null;
        if (body.decision === "suspend" && !Number.isInteger(days)) return json({ error: "invalid_days" }, 400);

        const result = await rpc("resolve_report", {
          p_moderator: me, p_report: body.reportId, p_action: body.decision, p_note: body.note, p_days: days,
        });
        if (body.decision === "dismiss") return json({ ok: true, result });
        // Always (re)apply: the decision is recorded, so a retry after a failure here fixes Auth.
        try {
          await syncAuthBan(admin, result.target);
        } catch (e) {
          console.error("auth ban sync failed", e);
          return json({ error: "auth_sync_failed", decisionRecorded: true, result }, 502);
        }
        return json({ ok: true, result });
      }
      case "reinstate": {
        if (!isUuid(body.userId)) return json({ error: "invalid_user" }, 400);
        if (!isNote(body.note)) return json({ error: "note_required" }, 400);
        const result = await rpc("reinstate_user", { p_moderator: me, p_user: body.userId, p_note: body.note });
        try {
          await syncAuthBan(admin, body.userId);
        } catch (e) {
          console.error("auth unban sync failed", e);
          return json({ error: "auth_sync_failed", decisionRecorded: true, result }, 502);
        }
        return json({ ok: true, result });
      }
      case "sync_auth": {
        if (role !== "admin") return json({ error: "forbidden" }, 403);
        if (!isUuid(body.userId)) return json({ error: "invalid_user" }, 400);
        return json({ ok: true, ban: await syncAuthBan(admin, body.userId) });
      }
      case "evidence": {
        if (!isUuid(body.reportId)) return json({ error: "invalid_report" }, 400);
        const reference: string = await rpc("moderation_evidence", { p_moderator: me, p_report: body.reportId });
        const prefix = `${EVIDENCE_BUCKET}/`;
        if (!reference.startsWith(prefix)) throw new Error("unexpected evidence reference");
        const { data, error } = await admin.storage.from(EVIDENCE_BUCKET).download(reference.slice(prefix.length));
        if (error || !data) throw error ?? new Error("evidence missing");
        return json({ evidence: JSON.parse(await data.text()) });
      }
      default:
        return json({ error: "unknown_action" }, 400);
    }
  } catch (e) {
    const mapped = dbError(e as { code?: string; message?: string });
    if (mapped) return mapped;
    console.error("moderation failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
