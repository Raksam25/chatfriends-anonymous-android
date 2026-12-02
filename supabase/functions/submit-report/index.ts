import { adminClient, authenticate, corsHeaders, json, rateLimit, UUID_RE } from "../_shared/auth.ts";
import { captureEvidence } from "../_shared/evidence.ts";

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    // Stops mass false-reporting and evidence-storage flooding (attachRecentMessages writes files).
    if (!(await rateLimit(admin, me, "submit_report", 10, 3600))) {
      return json({ error: "rate_limited" }, 429);
    }

    const body = await req.json().catch(() => null);
    const { reportedUserId, chatId, reason, description, attachRecentMessages } = body ?? {};

    if (typeof reportedUserId !== "string" || !UUID_RE.test(reportedUserId) || reportedUserId === me) {
      return json({ error: "invalid_reported_user" }, 400);
    }
    if (chatId != null && (typeof chatId !== "string" || !UUID_RE.test(chatId))) {
      return json({ error: "invalid_chat_id" }, 400);
    }
    if (typeof reason !== "string" || reason.trim().length < 1 || reason.length > 100) {
      return json({ error: "invalid_reason" }, 400);
    }
    if (description != null && (typeof description !== "string" || description.length > 2000)) {
      return json({ error: "invalid_description" }, 400);
    }

    const reportId = crypto.randomUUID();
    let evidenceReference: string | null = null;
    let evidenceAttached = false;

    if (chatId) {
      // Reporter and reported user must both belong to the chat being cited.
      const { data: parts, error: pErr } = await admin
        .from("chat_participants")
        .select("user_id,temporary_alias")
        .eq("chat_id", chatId);
      if (pErr) throw pErr;
      const ids = new Set((parts ?? []).map((p) => p.user_id));
      if (!ids.has(me) || !ids.has(reportedUserId)) return json({ error: "chat_mismatch" }, 403);

      if (attachRecentMessages === true) {
        try {
          evidenceReference = await captureEvidence(admin, {
            reportId,
            chatId,
            reporterId: me,
            reportedUserId,
            parts: parts ?? [],
          });
          evidenceAttached = true;
        } catch (e) {
          // Never lose the report because evidence capture failed.
          console.error("evidence capture failed", e);
        }
      }
    }

    const { error: iErr } = await admin.from("reports").insert({
      id: reportId,
      reporter_id: me,
      reported_user_id: reportedUserId,
      chat_id: chatId ?? null,
      reason: reason.trim(),
      description: description ?? null,
      evidence_reference: evidenceReference,
    });
    if (iErr) throw iErr;

    return json({ ok: true, reportId, evidenceAttached });
  } catch (e) {
    console.error("submit-report failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
