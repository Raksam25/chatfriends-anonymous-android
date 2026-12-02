import { adminClient, authenticate, corsHeaders, json, UUID_RE } from "../_shared/auth.ts";

// The ONLY path that reveals profiles. All writes happen atomically inside
// public.accept_connection_tx (one Postgres transaction); this function authenticates the
// caller and maps errors. Calling it twice is safe (idempotent).
const ERROR_STATUS: Record<string, number> = {
  request_not_found: 404,
  forbidden: 403,
  blocked: 403,
  dating_requires_verification: 403,
  request_not_pending: 409,
  chat_participants_mismatch: 409,
};

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    const body = await req.json().catch(() => null);
    const requestId = body?.requestId;
    if (typeof requestId !== "string" || !UUID_RE.test(requestId)) {
      return json({ error: "invalid_request_id" }, 400);
    }

    const { data, error } = await admin.rpc("accept_connection_tx", {
      p_request_id: requestId,
      p_caller: me,
    });
    if (error) {
      const code = Object.keys(ERROR_STATUS).find((k) => error.message?.includes(k));
      if (code) return json({ error: code }, ERROR_STATUS[code]);
      throw error;
    }

    return json({
      ok: true,
      connectionId: data.connection_id,
      chatId: data.chat_id,
      alreadyAccepted: data.already_accepted,
    });
  } catch (e) {
    console.error("accept-connection failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
