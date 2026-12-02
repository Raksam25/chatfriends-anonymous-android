import type { SupabaseClient } from "npm:@supabase/supabase-js@2";
import { adminClient, authenticate, corsHeaders, json, rateLimit } from "../_shared/auth.ts";

// Score weights (sum = 1).
const W = { interests: 0.3, intent: 0.3, language: 0.2, prefs: 0.2 };
const QUEUE_TTL_MS = 5 * 60 * 1000;
const MAX_CANDIDATES = 200;

interface Bundle {
  id: string;
  status: string;
  age: number;
  gender: string | null;
  visibility: string | null;
  // deno-lint-ignore no-explicit-any
  prefs: any | null;
  intents: string[];
  interests: string[];
  availability: string | null;
  joinedAt?: string;
}

function ageOf(dob: string): number {
  const d = new Date(dob);
  const n = new Date();
  let a = n.getUTCFullYear() - d.getUTCFullYear();
  const m = n.getUTCMonth() - d.getUTCMonth();
  if (m < 0 || (m === 0 && n.getUTCDate() < d.getUTCDate())) a--;
  return a;
}

const intersect = (a: string[], b: string[]) => a.filter((x) => b.includes(x));

function groupBy<T>(rows: T[] | null, key: (r: T) => string, val: (r: T) => string) {
  const m = new Map<string, string[]>();
  for (const r of rows ?? []) {
    const k = key(r);
    if (!m.has(k)) m.set(k, []);
    m.get(k)!.push(val(r));
  }
  return m;
}

async function loadBundles(admin: SupabaseClient, ids: string[]): Promise<Map<string, Bundle>> {
  const [users, profiles, prefs, intents, interests, presence] = await Promise.all([
    admin.from("users").select("id,date_of_birth,account_status,verified").in("id", ids),
    admin.from("profiles").select("user_id,gender,profile_visibility").in("user_id", ids),
    admin.from("discovery_preferences").select("*").in("user_id", ids),
    admin.from("user_intents").select("user_id,intent_type").eq("is_active", true).in("user_id", ids),
    admin.from("user_interests").select("user_id,interest_id").in("user_id", ids),
    admin.from("presence").select("user_id,availability_status").in("user_id", ids),
  ]);
  for (const r of [users, profiles, prefs, intents, interests, presence]) {
    if (r.error) throw r.error;
  }

  const profileBy = new Map((profiles.data ?? []).map((p) => [p.user_id, p]));
  const prefsBy = new Map((prefs.data ?? []).map((p) => [p.user_id, p]));
  const presenceBy = new Map((presence.data ?? []).map((p) => [p.user_id, p]));
  const intentsBy = groupBy(intents.data, (r) => r.user_id, (r) => r.intent_type);
  const interestsBy = groupBy(interests.data, (r) => r.user_id, (r) => r.interest_id);

  const out = new Map<string, Bundle>();
  for (const u of users.data ?? []) {
    const profile = profileBy.get(u.id);
    if (!profile) continue; // incomplete account
    let userIntents = intentsBy.get(u.id) ?? [];
    if (!u.verified) userIntents = userIntents.filter((i) => i !== "DATING");
    out.set(u.id, {
      id: u.id,
      status: u.account_status,
      age: ageOf(u.date_of_birth),
      gender: profile.gender,
      visibility: profile.profile_visibility,
      prefs: prefsBy.get(u.id) ?? null,
      intents: userIntents,
      interests: interestsBy.get(u.id) ?? [],
      availability: presenceBy.get(u.id)?.availability_status ?? null,
    });
  }
  return out;
}

const available = (b: Bundle) => b.availability === null || b.availability === "available";

function acceptsGender(owner: Bundle, other: Bundle): boolean {
  const g: string[] = owner.prefs?.preferred_genders ?? [];
  return g.length === 0 || (other.gender !== null && g.includes(other.gender));
}

function acceptsAge(owner: Bundle, other: Bundle): boolean {
  const min = owner.prefs?.preferred_age_min ?? 18;
  const max = owner.prefs?.preferred_age_max ?? 120;
  return other.age >= min && other.age <= max;
}

/** Hard eligibility. Blocks are filtered by the caller before this runs. */
function eligible(me: Bundle, c: Bundle): boolean {
  if (c.status !== "active" || c.age < 18 || me.age < 18) return false;
  if (c.visibility === "hidden") return false;
  if (!available(c) || !available(me)) return false;
  if (c.prefs?.online_discovery_enabled === false || me.prefs?.online_discovery_enabled === false) return false;
  if (!acceptsAge(me, c) || !acceptsAge(c, me)) return false;
  if (!acceptsGender(me, c) || !acceptsGender(c, me)) return false;
  const la: string[] = me.prefs?.preferred_languages ?? [];
  const lb: string[] = c.prefs?.preferred_languages ?? [];
  if (la.length > 0 && lb.length > 0 && intersect(la, lb).length === 0) return false;
  return true;
}

function score(me: Bundle, c: Bundle): number {
  // Shared interests: Jaccard similarity.
  const iu = new Set([...me.interests, ...c.interests]).size;
  const interests = iu === 0 ? 0 : intersect(me.interests, c.interests).length / iu;

  // Intention compatibility: overlap relative to the smaller set; neutral if either is empty.
  const intent = me.intents.length === 0 || c.intents.length === 0
    ? 0.5
    : intersect(me.intents, c.intents).length / Math.min(me.intents.length, c.intents.length);

  // Language: overlap relative to the smaller set; neutral if either side has no preference.
  const la: string[] = me.prefs?.preferred_languages ?? [];
  const lb: string[] = c.prefs?.preferred_languages ?? [];
  const language = la.length === 0 || lb.length === 0
    ? 0.5
    : intersect(la, lb).length / Math.min(la.length, lb.length);

  // Discovery-preference compatibility: same mode (50%) + age proximity (50%, 0 at 20+ years apart).
  const modeMatch = !me.prefs?.discovery_mode || !c.prefs?.discovery_mode ||
      me.prefs.discovery_mode === c.prefs.discovery_mode
    ? 1
    : 0;
  const ageProx = Math.max(0, 1 - Math.abs(me.age - c.age) / 20);
  const prefs = 0.5 * modeMatch + 0.5 * ageProx;

  return W.interests * interests + W.intent * intent + W.language * language + W.prefs * prefs;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    // The client polls every ~3 s while searching (~20 calls/min); 40/min leaves headroom for
    // retries but stops scripted hammering of the matcher.
    if (!(await rateLimit(admin, me, "random_match", 40, 60))) {
      return json({ error: "rate_limited" }, 429);
    }

    const mine = (await loadBundles(admin, [me])).get(me);
    if (!mine) return json({ error: "profile_incomplete" }, 400);
    if (mine.status !== "active" || mine.age < 18) return json({ error: "not_eligible" }, 403);
    if (!available(mine)) return json({ error: "unavailable" }, 409);

    // Join (or refresh) the queue; joined_at is kept so waiting time is preserved.
    const { error: qErr } = await admin.from("match_queue").upsert(
      { user_id: me, expires_at: new Date(Date.now() + QUEUE_TTL_MS).toISOString() },
      { onConflict: "user_id" },
    );
    if (qErr) throw qErr;

    const { data: queued, error: cErr } = await admin
      .from("match_queue")
      .select("user_id,joined_at")
      .neq("user_id", me)
      .gt("expires_at", new Date().toISOString())
      .order("joined_at", { ascending: true })
      .limit(MAX_CANDIDATES);
    if (cErr) throw cErr;

    // Blocks in either direction are a hard exclusion.
    const { data: blocks, error: bErr } = await admin
      .from("blocks")
      .select("blocker_id,blocked_id")
      .or(`blocker_id.eq.${me},blocked_id.eq.${me}`);
    if (bErr) throw bErr;
    const blockedSet = new Set((blocks ?? []).map((b) => (b.blocker_id === me ? b.blocked_id : b.blocker_id)));

    const candidateIds = (queued ?? []).map((q) => q.user_id).filter((id) => !blockedSet.has(id));
    if (candidateIds.length === 0) return json({ chatId: null, status: "waiting" }, 202);

    const joinedAt = new Map((queued ?? []).map((q) => [q.user_id, q.joined_at as string]));
    const bundles = await loadBundles(admin, candidateIds);

    const ranked = [...bundles.values()]
      .filter((c) => eligible(mine, c))
      .map((c) => ({ c, s: score(mine, c) }))
      .sort((a, b) => b.s - a.s || (joinedAt.get(a.c.id)! < joinedAt.get(b.c.id)! ? -1 : 1));

    for (const { c } of ranked) {
      // Claim the candidate atomically: only one matcher can delete their queue row.
      const { data: claimed, error: dErr } = await admin
        .from("match_queue").delete().eq("user_id", c.id).select("user_id");
      if (dErr) throw dErr;
      if (!claimed || claimed.length === 0) continue; // someone else got them

      const { data: chatId, error: rpcErr } = await admin.rpc("create_temporary_chat", {
        p_caller: me,
        p_target: c.id,
        p_discovery_type: "random",
      });
      if (rpcErr || !chatId) {
        console.error("create_temporary_chat failed", rpcErr);
        // put the candidate back with their original queue position
        await admin.from("match_queue").upsert({
          user_id: c.id,
          joined_at: joinedAt.get(c.id),
          expires_at: new Date(Date.now() + QUEUE_TTL_MS).toISOString(),
        }, { onConflict: "user_id" });
        // Over the new-chat budget: every remaining candidate would fail the same way.
        if (rpcErr?.code === "PT429") return json({ error: "rate_limited" }, 429);
        continue;
      }

      await admin.from("match_queue").delete().eq("user_id", me);
      return json({ chatId });
    }

    return json({ chatId: null, status: "waiting" }, 202);
  } catch (e) {
    console.error("random-match failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
