import type { SupabaseClient } from "npm:@supabase/supabase-js@2";

export const EVIDENCE_BUCKET = "report-evidence"; // private bucket, service-role access only
export const EVIDENCE_MESSAGE_LIMIT = 50;

export interface EvidenceInput {
  reportId: string;
  chatId: string;
  reporterId: string;
  reportedUserId: string;
  /** chat_participants rows for the chat (user_id + the alias each person was shown). */
  parts: { user_id: string; temporary_alias: string }[];
}

/**
 * Snapshots the most recent messages of a chat into private storage and returns the
 * `bucket/path` reference to store on the report. Throws on any failure: callers decide whether
 * a missing snapshot is tolerable (submit-report) or must abort (delete-account).
 */
export async function captureEvidence(admin: SupabaseClient, input: EvidenceInput): Promise<string> {
  const { data: msgs, error: mErr } = await admin
    .from("messages")
    .select("id,sender_id,message_type,content,created_at,message_status")
    .eq("chat_id", input.chatId)
    .order("created_at", { ascending: false })
    .limit(EVIDENCE_MESSAGE_LIMIT);
  if (mErr) throw mErr;

  const alias = new Map(input.parts.map((p) => [p.user_id, p.temporary_alias]));
  const snapshot = {
    reportId: input.reportId,
    chatId: input.chatId,
    reporterId: input.reporterId,
    reportedUserId: input.reportedUserId,
    capturedAt: new Date().toISOString(),
    messageCount: msgs?.length ?? 0,
    messages: (msgs ?? []).reverse().map((m) => ({ ...m, sender_alias: alias.get(m.sender_id) })),
  };

  const path = `${input.reportId}.json`;
  const { error: uErr } = await admin.storage.from(EVIDENCE_BUCKET).upload(
    path,
    new Blob([JSON.stringify(snapshot)], { type: "application/json" }),
    { contentType: "application/json", upsert: false },
  );
  if (uErr) throw uErr;
  return `${EVIDENCE_BUCKET}/${path}`;
}
